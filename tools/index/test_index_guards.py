#!/usr/bin/env python3
"""架构与索引门禁单元测试（覆盖 SQL/前端解析、表归属、DDL 同步与一致性、死配置及严格模式）。"""
from __future__ import annotations

import hashlib
import importlib.util
import io
import json
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOLS_INDEX = ROOT / "tools/index"
TOOLS_DB = ROOT / "tools/db"
sys.path.insert(0, str(TOOLS_INDEX))

import indexlib as L  # noqa: E402
import check_index as C  # noqa: E402
import gen_index as G  # noqa: E402


def _load_sync_ddl():
    script = TOOLS_DB / "sync_ddl.py"
    if not script.exists():
        raise ImportError(f"missing {script}")
    spec = importlib.util.spec_from_file_location("sync_ddl", script)
    mod = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    spec.loader.exec_module(mod)
    return mod


class SqlAndFrontendParserTests(unittest.TestCase):
    def test_parse_sql_inline_pk_drop_index_and_partial_unique_where(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            (d / "V1__init.sql").write_text(
                """
                CREATE TABLE OOS_PC_RPT_CUSTOM_TYPE (
                    TYPE_GID BIGINT PRIMARY KEY,
                    TYPE_CODE VARCHAR(64) NOT NULL UNIQUE
                );
                CREATE TABLE OOS_PC_ACCOUNT_ENTITY_REL (
                    ACC_ENT_REL_GID NUMERIC(19),
                    REL_UNIT_GID NUMERIC(19),
                    BLOCK_KEY VARCHAR(64),
                    PERIOD_KEY VARCHAR(16),
                    RECORD_KEY VARCHAR(128),
                    CONSTRAINT PK_ACC_ENT PRIMARY KEY (ACC_ENT_REL_GID)
                );
                CREATE UNIQUE INDEX UK_ACC_ENT_RECORD
                    ON OOS_PC_ACCOUNT_ENTITY_REL (REL_UNIT_GID, BLOCK_KEY, RECORD_KEY)
                    WHERE REL_UNIT_GID IS NOT NULL;
                """,
                encoding="utf-8",
            )
            (d / "V2__drop_and_recreate.sql").write_text(
                """
                DROP INDEX IF EXISTS UK_ACC_ENT_RECORD;
                CREATE UNIQUE INDEX IF NOT EXISTS UK_ACC_ENT_RECORD
                    ON OOS_PC_ACCOUNT_ENTITY_REL (REL_UNIT_GID, BLOCK_KEY, PERIOD_KEY, RECORD_KEY)
                    WHERE REL_UNIT_GID IS NOT NULL;
                """,
                encoding="utf-8",
            )

            tables = L.parse_sql_dir(d)
            self.assertEqual(tables["OOS_PC_RPT_CUSTOM_TYPE"].pk, "TYPE_GID")
            acc_indexes = tables["OOS_PC_ACCOUNT_ENTITY_REL"].indexes
            self.assertEqual(len(acc_indexes), 1, f"旧索引应被 DROP 移除，实际: {acc_indexes}")
            self.assertIn("PERIOD_KEY,RECORD_KEY", acc_indexes[0])
            self.assertIn("WHERE REL_UNIT_GID IS NOT NULL", acc_indexes[0])

    def test_parse_front_file_supports_nested_generic_domain_api(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            f = Path(td) / "api.ts"
            f.write_text(
                """
                import { http } from '@/shared/http/http'

                export function fetchMaterials(taskGid: string) {
                  return http.get<ApiResponse<PageResult<MaterialRow>>>(`/materials?taskGid=${taskGid}`)
                }

                export async function saveBlock(relUnitGid: string, blockKey: string, body: Record<string, unknown>) {
                  const url = `/materials/${relUnitGid}/blocks/${blockKey}`
                  return http.post<ApiResponse<Record<string, unknown>>>(url, body)
                }
                """,
                encoding="utf-8",
            )
            ff = L.parse_front_file(f)
            norms = {(c.http, c.norm, c.enclosing) for c in ff.api_calls}
            self.assertIn(("GET", "/materials", "fetchMaterials"), norms)
            self.assertIn(("POST", "/materials/{}/blocks/{}", "saveBlock"), norms)


class SyncDdlTests(unittest.TestCase):
    def test_sync_mirrors_preserves_auth_script_and_blocks_tampering(self) -> None:
        sync_ddl = _load_sync_ddl()
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            src_dir = root / "backend/src/main/resources/db/gaussdb"
            dst_dir = root / "database/gaussdb"
            ddl_dir = root / "database/ddl"
            h2_dir = root / "backend/src/main/resources/db/h2"
            for p in (src_dir, dst_dir, ddl_dir, h2_dir):
                p.mkdir(parents=True, exist_ok=True)

            v1_bytes = b"CREATE TABLE T1 (ID BIGINT PRIMARY KEY);\n"
            (src_dir / "V1__init.sql").write_bytes(v1_bytes)
            (h2_dir / "V1__init.sql").write_bytes(v1_bytes)
            (dst_dir / "00_init_opengauss_auth.sh").write_text("#!/bin/sh\necho keep\n", encoding="utf-8")
            (dst_dir / "V99__stale_extra.sql").write_text("-- stale\n", encoding="utf-8")

            fps = {
                "backend/src/main/resources/db/gaussdb/V1__init.sql": hashlib.sha256(v1_bytes).hexdigest(),
                "backend/src/main/resources/db/h2/V1__init.sql": hashlib.sha256(v1_bytes).hexdigest(),
            }

            # 同步前 --check 应发现缺失 V1 和多余 V99
            errs_before = sync_ddl.sync_gaussdb_ddl(root, check_only=True, fingerprints=fps)
            self.assertTrue(errs_before, "同步前应报告镜像不一致")

            # 执行镜像同步：复制 V1，移除多余 V99，必须保留 00_init_opengauss_auth.sh
            errs_sync = sync_ddl.sync_gaussdb_ddl(root, check_only=False, fingerprints=fps)
            self.assertEqual(errs_sync, [])
            self.assertTrue((dst_dir / "00_init_opengauss_auth.sh").exists())
            self.assertFalse((dst_dir / "V99__stale_extra.sql").exists())
            self.assertEqual((dst_dir / "V1__init.sql").read_bytes(), v1_bytes)

            # 同步后 --check 应返回无错误
            self.assertEqual(sync_ddl.sync_gaussdb_ddl(root, check_only=True, fingerprints=fps), [])

            # 篡改历史 V1 脚本字节应触发 SHA-256 指纹拦截，且 check_only=False 时严禁修改目标目录
            (src_dir / "V1__init.sql").write_bytes(v1_bytes + b"-- tampered\n")
            (dst_dir / "V1__init.sql").write_bytes(v1_bytes)
            tamper_errs = sync_ddl.sync_gaussdb_ddl(root, check_only=True, fingerprints=fps)
            self.assertTrue(
                any("SHA-256" in e or "指纹" in e or "篡改" in e for e in tamper_errs),
                f"篡改 V1 应触发指纹报错，实际: {tamper_errs}",
            )
            tamper_sync_errs = sync_ddl.sync_gaussdb_ddl(root, check_only=False, fingerprints=fps)
            self.assertTrue(tamper_sync_errs, "指纹失败时 sync 模式必须立即失败")
            self.assertEqual(
                (dst_dir / "V1__init.sql").read_bytes(),
                v1_bytes,
                "指纹校验失败前严禁覆盖或修改目标目录文件",
            )


class TableOwnershipGuardTests(unittest.TestCase):
    def _base_ownership(self) -> dict:
        return {
            "tables": {
                "OOS_PC_RPT_TEMPLATE": {
                    "ownerModule": "module.template",
                    "ownerRepository": "com.pipeline.report.module.template.infra.TemplateRepository",
                    "allowedWriteClasses": [
                        "com.pipeline.report.module.template.infra.TemplateRepository",
                        "com.pipeline.report.module.template.TemplateService",
                    ],
                },
                "OOS_PC_SOURCE_IND_REL_UNIT": {
                    "ownerModule": "module.fill",
                    "ownerRepository": "com.pipeline.report.module.fill.infra.MaterialInstanceRepository",
                    "allowedWriteClasses": [
                        "com.pipeline.report.module.fill.infra.MaterialInstanceRepository",
                    ],
                },
                "OOS_PC_RPT_CHANGE_LOG": {
                    "ownerModule": "kernel.audit",
                    "ownerRepository": "com.pipeline.report.kernel.audit.AuditLogRepository",
                    "allowedWriteClasses": [
                        "com.pipeline.report.kernel.audit.AuditLogRepository",
                        "com.pipeline.report.module.job.AuditLogService",
                    ],
                    "appendOnly": True,
                },
                "OOS_PC_RPT_APPROVAL_ACTION": {
                    "ownerModule": "module.approval",
                    "ownerRepository": "com.pipeline.report.module.approval.infra.ApprovalActionRepository",
                    "allowedWriteClasses": [
                        "com.pipeline.report.module.approval.infra.ApprovalActionRepository",
                        "com.pipeline.report.module.approval.ApprovalService",
                    ],
                    "appendOnly": True,
                },
                "SYS_MOCK_ORG": {
                    "ownerModule": "adapter.mock",
                    "ownerRepository": None,
                    "allowedWriteClasses": [],
                },
            },
            "dynamicEntityCatalog": {
                "catalogFile": "backend/src/main/resources/entity-catalogs.json",
                "ownerModule": "module.fill",
                "ownerRepository": "com.pipeline.report.module.fill.infra.EntityDataRepository",
                "allowedWriteClasses": [
                    "com.pipeline.report.module.fill.infra.EntityDataRepository",
                    "com.pipeline.report.module.fill.MaterialFillService",
                ],
            },
            "frozenWriteExceptions": [],
            "frozenAppendOnlyExceptions": [],
            "frozenSysMockRefExceptions": [],
            "frozenDynamicDmlExceptions": [],
        }

    def test_blocks_illegal_cross_table_write_audit_delete_and_sys_mock(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            java_dir = root / "backend/src/main/java/com/pipeline/report"
            (java_dir / "module/calc").mkdir(parents=True)
            (java_dir / "module/task").mkdir(parents=True)
            (java_dir / "module/fill/infra").mkdir(parents=True)
            (root / "backend/src/main/resources").mkdir(parents=True)

            (root / "backend/src/main/resources/entity-catalogs.json").write_text(
                json.dumps({"version": 1, "catalogs": [{"table": "OOS_PC_DYNAMIC_ENTITY"}]}),
                encoding="utf-8",
            )

            # 1) 非法跨表写 (UPDATE/MERGE/TRUNCATE) + 非法删除/更新审计表 + 非法写动态实体表 + 非法动态表名写
            (java_dir / "module/calc/BadCalcService.java").write_text(
                """
                package com.pipeline.report.module.calc;
                public class BadCalcService {
                    void bad(String tbl) {
                        jdbc.update("UPDATE OOS_PC_RPT_TEMPLATE SET TMPL_NAME = 'x'");
                        jdbc.update("MERGE INTO OOS_PC_RPT_TEMPLATE USING DUAL ON (1=1)");
                        jdbc.update("TRUNCATE TABLE OOS_PC_RPT_TEMPLATE");
                        jdbc.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE LOG_GID = 1");
                        jdbc.update("UPDATE OOS_PC_RPT_CHANGE_LOG SET ACTION_TYPE = 'X'");
                        jdbc.update("DELETE FROM OOS_PC_RPT_APPROVAL_ACTION WHERE ACTION_GID = 1");
                        jdbc.update("INSERT INTO OOS_PC_DYNAMIC_ENTITY (ID) VALUES (1)");
                        jdbc.update("DELETE FROM " + tbl + " WHERE ID = 1");
                    }
                }
                """,
                encoding="utf-8",
            )
            # 2) 非 adapter.mock 类非法引用 SYS_MOCK_ORG
            (java_dir / "module/task/BadTaskService.java").write_text(
                """
                package com.pipeline.report.module.task;
                public class BadTaskService {
                    void bad() {
                        jdbc.queryForList("SELECT * FROM SYS_MOCK_ORG");
                    }
                }
                """,
                encoding="utf-8",
            )
            # 3) 合法 Owner 写动态实体表，不应误报
            (java_dir / "module/fill/infra/EntityDataRepository.java").write_text(
                """
                package com.pipeline.report.module.fill.infra;
                public class EntityDataRepository {
                    void ok() {
                        jdbc.update("INSERT INTO OOS_PC_DYNAMIC_ENTITY (ID) VALUES (1)");
                    }
                }
                """,
                encoding="utf-8",
            )

            rep = C.Report()
            C.check_table_ownership(
                rep,
                java_root=root / "backend/src/main/java",
                ownership=self._base_ownership(),
                repo_root=root,
            )
            joined = "\n".join(rep.errors)
            self.assertEqual(len(rep.errors), 9, f"应命中 9 条违规，实际:\n{joined}")
            self.assertIn("OOS_PC_RPT_TEMPLATE", joined)
            self.assertIn("MERGE", joined)
            self.assertIn("TRUNCATE", joined)
            self.assertIn("OOS_PC_RPT_CHANGE_LOG", joined)
            self.assertIn("OOS_PC_RPT_APPROVAL_ACTION", joined)
            self.assertIn("OOS_PC_DYNAMIC_ENTITY", joined)
            self.assertIn("SYS_MOCK_ORG", joined)
            self.assertIn("动态表名", joined)
            self.assertNotIn("EntityDataRepository.java", joined)

    def test_blocks_same_short_name_repo_in_wrong_package_and_sys_mock_dml(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            java_dir = root / "backend/src/main/java/com/pipeline/report"
            (java_dir / "module/calc").mkdir(parents=True)
            (java_dir / "adapter/mock").mkdir(parents=True)
            (java_dir / "module/fill/infra").mkdir(parents=True)
            (root / "backend/src/main/resources").mkdir(parents=True)

            # 跨包同名仓储：短名虽为 MaterialInstanceRepository，但包名错误，必须拦截
            (java_dir / "module/calc/MaterialInstanceRepository.java").write_text(
                """
                package com.pipeline.report.module.calc;
                public class MaterialInstanceRepository {
                    void spoof() {
                        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET DATA_REV = 1");
                    }
                }
                """,
                encoding="utf-8",
            )
            # SYS_MOCK_ORG 严禁任何 Java 类执行 DML 写（哪怕在 adapter.mock）
            (java_dir / "adapter/mock/MockOrgAdapter.java").write_text(
                """
                package com.pipeline.report.adapter.mock;
                public class MockOrgAdapter {
                    void readOk() {
                        jdbc.queryForList("SELECT * FROM SYS_MOCK_ORG");
                    }
                    void illegalWrite() {
                        jdbc.update("INSERT INTO SYS_MOCK_ORG (COMP_ID) VALUES ('X')");
                    }
                }
                """,
                encoding="utf-8",
            )
            # 合法 FQCN Owner
            (java_dir / "module/fill/infra/MaterialInstanceRepository.java").write_text(
                """
                package com.pipeline.report.module.fill.infra;
                public class MaterialInstanceRepository {
                    void ok() {
                        jdbc.update("UPDATE OOS_PC_SOURCE_IND_REL_UNIT SET DATA_REV = 2");
                    }
                }
                """,
                encoding="utf-8",
            )

            rep = C.Report()
            C.check_table_ownership(
                rep,
                java_root=root / "backend/src/main/java",
                ownership=self._base_ownership(),
                repo_root=root,
            )
            joined = "\n".join(rep.errors)
            self.assertEqual(len(rep.errors), 2, f"应命中跨包同名越权与 SYS_MOCK_ORG 写入共 2 条，实际:\n{joined}")
            self.assertIn("module/calc/MaterialInstanceRepository.java", joined)
            self.assertIn("SYS_MOCK_ORG", joined)
            self.assertNotIn("module/fill/infra/MaterialInstanceRepository.java", joined)

    def test_frozen_exception_enforces_exact_method_and_max_count(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            java_dir = root / "backend/src/main/java/com/pipeline/report/module/template"
            java_dir.mkdir(parents=True)
            (root / "backend/src/main/resources").mkdir(parents=True)

            (java_dir / "TemplateRebuildService.java").write_text(
                """
                package com.pipeline.report.module.template;
                public class TemplateRebuildService {
                    void deleteMaterialsAndTemplates() {
                        jdbc.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE REL_UNIT_GID = 1");
                        jdbc.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE OBJECT_KEY = 'A'");
                    }
                    void extraUnfrozenMethod() {
                        jdbc.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG WHERE LOG_GID = 9");
                    }
                }
                """,
                encoding="utf-8",
            )
            ownership = self._base_ownership()
            ownership["frozenAppendOnlyExceptions"] = [
                {
                    "class": "com.pipeline.report.module.template.TemplateRebuildService",
                    "method": "deleteMaterialsAndTemplates",
                    "table": "OOS_PC_RPT_CHANGE_LOG",
                    "op": "DELETE",
                    "maxCount": 1,
                    "clearWave": "Wave 1",
                }
            ]

            rep = C.Report()
            C.check_table_ownership(
                rep,
                java_root=root / "backend/src/main/java",
                ownership=ownership,
                repo_root=root,
            )
            joined = "\n".join(rep.errors)
            # 1) deleteMaterialsAndTemplates 超出 maxCount=1（实际 2）必须报错
            # 2) extraUnfrozenMethod 未在冻结方法中必须报错
            self.assertIn("deleteMaterialsAndTemplates", joined)
            self.assertIn("extraUnfrozenMethod", joined)

    def test_aliased_dml_lowercase_concat_sys_mock_and_static_multiline_sql(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            java_dir = root / "backend/src/main/java/com/pipeline/report"
            (java_dir / "module/calc").mkdir(parents=True)
            (java_dir / "module/template/infra").mkdir(parents=True)
            (root / "backend/src/main/resources").mkdir(parents=True)

            # 带别名 UPDATE/DELETE + 小写与跨行拼接 SYS_MOCK_ORG
            (java_dir / "module/calc/SneakyService.java").write_text(
                """
                package com.pipeline.report.module.calc;
                public class SneakyService {
                    void sneaky() {
                        jdbc.update("UPDATE OOS_PC_RPT_CHANGE_LOG cl SET cl.ACTION_TYPE = 'X'");
                        jdbc.update("UPDATE OOS_PC_RPT_TEMPLATE AS t SET t.TMPL_NAME = 'Y'");
                        jdbc.update("DELETE FROM OOS_PC_RPT_CHANGE_LOG c WHERE c.CHANGE_GID = 1");
                        jdbc.queryForList("select * from sys_mock_org");
                        jdbc.queryForList("SELECT * FROM SYS_MOCK_" +
                            "ORG WHERE COMP_ID = 'A'");
                    }
                }
                """,
                encoding="utf-8",
            )
            # 合法 Owner 的多行静态 SQL 拼接，不应误报为动态表名写
            (java_dir / "module/template/infra/TemplateRepository.java").write_text(
                """
                package com.pipeline.report.module.template.infra;
                public class TemplateRepository {
                    void updateOk() {
                        jdbc.update(
                            "UPDATE " +
                            "OOS_PC_RPT_TEMPLATE SET TMPL_NAME = ? WHERE TMPL_GID = ?"
                        );
                    }
                }
                """,
                encoding="utf-8",
            )

            rep = C.Report()
            C.check_table_ownership(
                rep,
                java_root=root / "backend/src/main/java",
                ownership=self._base_ownership(),
                repo_root=root,
            )
            joined = "\n".join(rep.errors)
            self.assertEqual(len(rep.errors), 5, f"应精准命中 5 条违规且合法静态拼接零误报，实际:\n{joined}")
            self.assertNotIn("TemplateRepository.java", joined)
            self.assertEqual(joined.count("OOS_PC_RPT_CHANGE_LOG"), 2)
            self.assertEqual(joined.count("OOS_PC_RPT_TEMPLATE"), 1)
            self.assertEqual(joined.count("SYS_MOCK_ORG"), 2)


class DdlConsistencyAndConfigHygieneTests(unittest.TestCase):
    def test_ddl_consistency_checks_v16_structure_against_h2(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            gdir = root / "backend/src/main/resources/db/gaussdb"
            deploy_dir = root / "database/gaussdb"
            ddl_dir = root / "database/ddl"
            h2_dir = root / "backend/src/main/resources/db/h2"
            for p in (gdir, deploy_dir, ddl_dir, h2_dir):
                p.mkdir(parents=True)

            v1 = b"CREATE TABLE T_BASE (ID BIGINT PRIMARY KEY, BODY JSONB);\n"
            v1_h2 = b"CREATE TABLE T_BASE (ID BIGINT PRIMARY KEY, BODY CLOB);\n"
            (gdir / "V1__base.sql").write_bytes(v1)
            (deploy_dir / "V1__base.sql").write_bytes(v1)
            (h2_dir / "V1__base.sql").write_bytes(v1_h2)

            # V16 在 database/ddl 存在，H2 也必须结构一致（漏列应报错，不再盲跳过 V16）
            (ddl_dir / "V16__entity.sql").write_text(
                "CREATE TABLE OOS_PC_AUDIT_ADJ_CERTS (GID BIGINT PRIMARY KEY, COL_A VARCHAR(20), COL_B VARCHAR(20));\n",
                encoding="utf-8",
            )
            (h2_dir / "V16__entity.sql").write_text(
                "CREATE TABLE OOS_PC_AUDIT_ADJ_CERTS (GID BIGINT PRIMARY KEY, COL_A VARCHAR(20));\n",
                encoding="utf-8",
            )

            rep = C.Report()
            C.check_ddl_consistency(
                rep,
                repo_root=root,
                exceptions={
                    "dbaDeliveredScripts": ["V16__entity.sql"],
                    "allowedColumnTypePairs": [["JSONB", "CLOB"]],
                    "allowedIndexDiffs": {},
                    "immutableMigrationSha256": {},
                },
            )
            joined = "\n".join(rep.errors)
            self.assertIn("OOS_PC_AUDIT_ADJ_CERTS", joined)
            self.assertIn("COL_B", joined)

    def test_config_hygiene_detects_unreferenced_report_key(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            res_dir = root / "backend/src/main/resources"
            java_dir = root / "backend/src/main/java/com/pipeline/report"
            res_dir.mkdir(parents=True)
            java_dir.mkdir(parents=True)

            (res_dir / "application.yml").write_text(
                """
                report.query.csv-max-rows: 50000
                report.dotted-unused: 123
                report:
                  used-key: true
                  env-key: abc
                  logged-only-key: xyz
                  whitelisted-dead-key: 5000
                  secret-unused-key: foo
                """,
                encoding="utf-8",
            )
            (java_dir / "DemoConfig.java").write_text(
                """
                package com.pipeline.report;
                public class DemoConfig {
                    @Value("${report.used-key:false}")
                    private boolean usedKey;

                    @Value("${report.query.csv-max-rows:50000}")
                    private int csvMaxRows;

                    void init(Environment env) {
                        env.getProperty("report.env-key");
                        log.info("report.logged-only-key should NOT count as Spring binding");
                    }
                }
                """,
                encoding="utf-8",
            )

            rep = C.Report()
            C.check_config_and_api_hygiene(
                rep,
                repo_root=root,
                exceptions={
                    "deadConfigKeys": {
                        "report.whitelisted-dead-key": {"clearWave": "Wave 1", "reason": "frozen"}
                    }
                },
            )
            joined = "\n".join(rep.errors)
            self.assertIn("report.secret-unused-key", joined)
            self.assertIn("report.dotted-unused", joined)
            self.assertIn("report.logged-only-key", joined)
            self.assertNotIn("report.used-key", joined)
            self.assertNotIn("report.query.csv-max-rows", joined)
            self.assertNotIn("report.env-key", joined)
            self.assertNotIn("report.whitelisted-dead-key", joined)


class CliStrictAndDiffCheckTests(unittest.TestCase):
    def test_gen_index_check_prints_diff_and_returns_nonzero_when_stale(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            gen_dir = Path(td)
            (gen_dir / "features.md").write_text("old line\n", encoding="utf-8")
            buf = io.StringIO()
            with redirect_stdout(buf):
                rc = G.write_or_check({"features.md": "new line\n"}, gen_dir, check=True)
            self.assertNotEqual(rc, 0)
            out = buf.getvalue()
            self.assertIn("-old line", out)
            self.assertIn("+new line", out)

            buf2 = io.StringIO()
            (gen_dir / "features.md").write_text("new line\n", encoding="utf-8")
            with redirect_stdout(buf2):
                rc2 = G.write_or_check({"features.md": "new line\n"}, gen_dir, check=True)
            self.assertEqual(rc2, 0)

    def test_check_index_strict_returns_nonzero_on_warnings(self) -> None:
        rep = C.Report()
        rep.warn("测试警告", "示例项")
        self.assertEqual(C.exit_code_for(rep, strict=False), 0)
        self.assertNotEqual(C.exit_code_for(rep, strict=True), 0)


class EdgeCaseHardeningTests(unittest.TestCase):
    def test_schema_prefix_truncate_second_toplevel_class_empty_fp_and_yaml_edge_cases(self) -> None:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            java_dir = root / "backend/src/main/java/com/pipeline/report/module/template"
            java_dir.mkdir(parents=True)
            (java_dir / "TemplateService.java").write_text(
                "package com.pipeline.report.module.template;\n"
                "public class TemplateService {\n"
                "  void badTruncate() { jdbc.execute(\"TRUNCATE TABLE OOS_PC_RPT_TEMPLATE\"); }\n"
                "  void badSchemaDelete() { jdbc.update(\"DELETE FROM public.OOS_PC_RPT_CHANGE_LOG c WHERE c.ID=1\"); }\n"
                "}\n"
                "class SneakyHelper {\n"
                "  void sneakyWrite() { jdbc.update(\"UPDATE OOS_PC_RPT_TEMPLATE SET A=1\"); }\n"
                "}\n",
                encoding="utf-8",
            )
            ownership = {
                "tables": {
                    "OOS_PC_RPT_TEMPLATE": {
                        "ownerModule": "module.template",
                        "ownerRepository": "com.pipeline.report.module.template.TemplateService",
                        "allowedWriteClasses": ["com.pipeline.report.module.template.TemplateService"],
                    },
                    "OOS_PC_RPT_CHANGE_LOG": {
                        "ownerModule": "kernel.audit",
                        "ownerRepository": "com.pipeline.report.kernel.audit.AuditLogRepository",
                        "allowedWriteClasses": ["com.pipeline.report.kernel.audit.AuditLogRepository"],
                        "appendOnly": True,
                    },
                }
            }
            rep = C.Report()
            C.check_table_ownership(rep, java_root=root / "backend/src/main/java", ownership=ownership, repo_root=root)
            joined = "\n".join(rep.errors)
            self.assertIn("TRUNCATE", joined)
            self.assertIn("OOS_PC_RPT_CHANGE_LOG", joined)
            self.assertIn("SneakyHelper", joined)

            # 空指纹清单必须拒绝执行同步，绝不覆盖目标目录
            src_g = root / "backend/src/main/resources/db/gaussdb"
            dst_g = root / "database/gaussdb"
            src_g.mkdir(parents=True)
            dst_g.mkdir(parents=True)
            (src_g / "V1__init.sql").write_text("NEW", encoding="utf-8")
            (dst_g / "V1__init.sql").write_text("OLD", encoding="utf-8")
            errs = L.sync_gaussdb_ddl(root=root, check_only=False, fingerprints={})
            self.assertTrue(errs)
            self.assertEqual((dst_g / "V1__init.sql").read_text(encoding="utf-8"), "OLD")

            # 带引号点分 YAML 键、带行尾注释父键、System.getProperty、@ConfigurationProperties 日志字符串
            res_dir = root / "backend/src/main/resources"
            res_dir.mkdir(parents=True, exist_ok=True)
            (res_dir / "application.yml").write_text(
                "report: # parent comment\n"
                '  "quoted.unused-key": 1\n'
                "  sys-prop-only: 2\n"
                "  logged-in-props: 3\n"
                "  real-bound: 4\n",
                encoding="utf-8",
            )
            (java_dir / "Props.java").write_text(
                "package com.pipeline.report.module.template;\n"
                '@ConfigurationProperties(prefix = "report")\n'
                "public class Props {\n"
                "  private int realBound;\n"
                '  void init() { System.getProperty("report.sys-prop-only"); log.info("report.logged-in-props loggedInProps"); }\n'
                "}\n",
                encoding="utf-8",
            )
            rep2 = C.Report()
            C.check_config_and_api_hygiene(rep2, repo_root=root, exceptions={"deadConfigKeys": {}})
            joined2 = "\n".join(rep2.errors)
            self.assertIn("report.quoted.unused-key", joined2)
            self.assertIn("report.sys-prop-only", joined2)
            self.assertIn("report.logged-in-props", joined2)
            self.assertNotIn("report.real-bound", joined2)


if __name__ == "__main__":
    unittest.main()
