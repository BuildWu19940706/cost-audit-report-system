# 02: 扩展 `tools/index/` 表归属/SQL 解析/死配置门禁 + `sync_ddl.py` + 5 过期卡片清零 + ADR-0002~0004

**所属波次**：Wave 0（门禁基线与高危交付止血）  
**拆分模式**：Tracer-Bullet 垂直切片  
**Blocked by**：None（立即可并行）  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **DDL 自动镜像脚本**：新增 `tools/db/sync_ddl.py`，将 `backend/src/main/resources/db/gaussdb/V*.sql` 单向镜像至 `database/gaussdb/`，支持 `--check` 校验字节 100% 相等（忽略 `00_init_opengauss_auth.sh`）并校验既有 `V1~V18` 脚本 SHA-256 指纹不被篡改。
2. **表唯一归属门禁**：新增 `tools/index/table_ownership.json`，登记蓝图 3.1 节全部 37+2 张表的唯一 Owner 模块/仓储及当前存量跨表写冻结例外清单（按 Wave 1/2/3 标注计划清零波次）。在 `check_index.py` 增加 `check_table_ownership(rep)`：
   - 任何未登记在冻结例外或非 Owner 类对表的 `INSERT/UPDATE/DELETE/MERGE/TRUNCATE` 直接报 `ERROR`；
   - 任何对 `OOS_PC_RPT_CHANGE_LOG` 或 `OOS_PC_RPT_APPROVAL_ACTION` 的非冻结 `DELETE/UPDATE` 直接报 `ERROR`（当前仅 `TemplateRebuildService` 标为 Wave 1 冻结项）；
   - 任何非 `adapter.mock` 类新增 `SYS_MOCK_*` 引用直接报 `ERROR`（当前仅 `TaskAndVersionService` 与 `TaskBindingService` 标为 Wave 1 冻结项）。
3. **修复 `indexlib.py` SQL/前端解析盲区 & 三方 DDL 结构校验 & 死配置检查**：
   - 修复 `parse_sql_dir` 识别列级内联 `PRIMARY KEY`（修正 `OOS_PC_RPT_CUSTOM_TYPE` 主键识别）、`DROP INDEX`（消除 `db.md` 新旧同名索引并存）及部分唯一索引 `WHERE` 谓词；
   - 新增 `check_ddl_consistency(rep)`：`db/gaussdb` 与 `database/gaussdb` 字节一致；`db/gaussdb + database/ddl(V16,V18)` 合并结构（表、列、主键、唯一索引）与 `db/h2` 显式白名单对齐（不再盲跳 V16/V18）；
   - 新增 `check_config_and_api_hygiene(rep)`：检查 `application*.yml` 中 `report.*` 配置键均在主 Java 代码中有绑定引用（对当前未清理的 `report.db-dialect`、`report.async-threshold-rows` 暂放 Wave 1 冻结白名单）；支持 `parse_front_file` 识别域 `api.ts` 泛型请求；
   - 增强 `gen_index.py` 支持 `--check`（无差异返回 0，否则非 0），增强 `check_index.py` 支持 `--strict`（警告也返回非 0）。
4. **清零存量 5 张过期功能卡片警告 + 落盘 ADR-0002~0004**：
   - 核对并更新 `aggregate`、`job-audit`、`query-material`、`template-bundle`、`template-excel-import` 5 张功能卡片，使 `check_index.py --strict` 达到 **0 错误、0 警告**；
   - 新增 `docs/adr/0002-module-boundaries-and-table-ownership.md`、`docs/adr/0003-mvcc-lock-ordering-and-two-phase-tx.md`、`docs/adr/0004-orthogonal-profiles-and-ops-isolation.md`（纳入 Q4/Q5/Q6/Q7 裁决）。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.1 节、第 5.3 节、第 6.1 节、第 7.1 节
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q4/Q5/Q6/Q7）

## 授权修改文件白名单
- `tools/db/sync_ddl.py`（新增）
- `tools/index/table_ownership.json`（新增）
- `tools/index/indexlib.py`
- `tools/index/check_index.py`
- `tools/index/gen_index.py`
- `tools/index/check_exceptions.json`
- `tools/index/test_index_guards.py`（新增 Python unittest）
- `docs/index/features/{aggregate,job-audit,query-material,template-bundle,template-excel-import}.md`
- `docs/index/generated/**`（仅通过 `gen_index.py` 自动生成）
- `docs/adr/0002-module-boundaries-and-table-ownership.md`（新增）
- `docs/adr/0003-mvcc-lock-ordering-and-two-phase-tx.md`（新增）
- `docs/adr/0004-orthogonal-profiles-and-ops-isolation.md`（新增）

## 测试接缝（Seam）与验收标准
- [ ] `python3 -m unittest discover -s tools/index -p 'test_*.py'` 先红后绿（覆盖内联主键、`DROP INDEX`、非法表写拦截、未引用配置检测、DDL 篡改检测）。
- [ ] `python3 tools/db/sync_ddl.py --check` 返回 0。
- [ ] `python3 tools/index/gen_index.py && python3 tools/index/gen_index.py --check` 返回 0，且 `docs/index/generated/db.md` 正确标注 `OOS_PC_RPT_CUSTOM_TYPE` 主键且不再重复列出已 `DROP` 的 `UK_ACC_ENT_RECORD`。
- [ ] `python3 tools/index/check_index.py --strict` 返回 **0 错误、0 警告**。

## 独立回滚点
纯工具脚本、索引元数据与 ADR 文档提交，零业务源码变更。
