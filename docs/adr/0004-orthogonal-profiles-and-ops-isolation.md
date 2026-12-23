# ADR-0004: 正交环境 Profile 隔离、离线运维隔离与四目录 DDL 事实源

- **状态**：已采纳（2026-12-24，Wave 0 基线定稿）
- **决策依据**：[终版架构优化与代码重构实施蓝图](../architecture-refactor/2026-12-23/final-refactor-plan.md) 第 3.5、5.3、6.1 节；[压力测试裁决 Q3/Q7](../architecture-refactor/2026-12-23/plan-grilling-decisions.md)

## 背景

现状存在三类部署与运维安全隐患：
1. **P0-04 Mock 与生产未隔离**：`MockOrgAdapter`、`MockMenuAuthAdapter`、`MockExternalFetchAdapter` 无 `@Profile` 约束，`TaskAndVersionService` 与 `TaskBindingService` 直查 `SYS_MOCK_ORG`，切换生产 `gaussdb` 时既可能装配 Mock 身份伪造又可能因缺表崩溃。
2. **P0-05 高危重建入口在线暴露且删审计表**：`/api/v1/templates/rebuild-entity-templates` 在线暴露并物理 `DELETE` 12+ 张表（含 `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION`）。
3. **P1-06 四目录 DDL 漂移风险**：`db/gaussdb`、`database/gaussdb`、`database/ddl(V16,V18)` 与 `db/h2` 长期靠手工同步，旧版 `check_exceptions.json` 盲跳过 V16/V18 结构比对，且 `GaussDbSchemaMigrator` 缺少脚本 SHA-256 校验与同连接记账。

## 决策

1. **“数据库 × 运行用途”正交 Profile 装配**
   - `SPRING_PROFILES_ACTIVE=local`：本地开发/单测（H2 + Flyway + Mock 适配器 + 允许本地切换演示账号）。
   - `SPRING_PROFILES_ACTIVE=gaussdb,demo`：openGauss 容器演示与自动化冒烟（`docker-compose.yml` 显式配置；openGauss + `GaussDbSchemaMigrator` + Mock 适配器）。
   - `SPRING_PROFILES_ACTIVE=gaussdb`（或 `gaussdb,prod`）：生产默认。`adapter.mock` 全部组件强制标注 `@Profile({"local","demo"})`（`ARCH-06` 守护），生产环境缺失真实 `OrgPort / MenuAuthPort / ExternalFetchPort` 时启动即 Fail-Fast；同时强制断言 `report.security.allow-demo-fallback == false` 与 `report.security.expose-available-users == false`，拒绝客户端裸传 `X-User` 伪造身份。

2. **清零业务 SQL 对 `SYS_MOCK_*` 的引用**
   - 业务代码严禁任何 `SYS_MOCK_ORG / SYS_MOCK_USER / SYS_MOCK_ORG_TRANSFER` 引用，统一经 `OrgPort / MenuAuthPort` 访问；由 `tools/index/check_index.py#check_table_ownership` 静态拦截（Wave 0 仅冻结 `TaskAndVersionService` 与 `TaskBindingService` 两处存量，Wave 1 清零）。

3. **离线运维隔离（`@Profile("ops")`）与 Q7 审计/配置护栏**
   - 原 `TemplateRebuildService` 迁入 `module.ops`，全部运维组件与路由强制标注 `@Profile("ops")`，在线生产环境零注册（`G8` 断言返回 404）。
   - 即使在 `ops` 维护窗口执行模板重建，亦严禁物理 `DELETE` `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION`，改为追加 `TEMPLATE_REBUILD` 审计记录；同时遵循 `Q17` 护栏，仅禁止物理删除审计日志，在正式 CR 签署前不擅自新增定时清理归档任务。
   - `application*.yml` 中全部自定义 `report.*` 配置键（含后续接入的 `report.async-threshold-rows: 5000` 及 P0-02 查询全量 CSV 上限 `report.query.csv-max-rows`，默认 `50000` 超限返回 `VALIDATION_ERROR`）必须存在真实 Spring 绑定，由 `check_index.py#check_config_and_api_hygiene` 强制守护。

4. **四目录 DDL 单一事实源、SHA-256 不可篡改与容器 `gsql` 验收（Q3 裁决）**
   - `backend/src/main/resources/db/gaussdb/` 为常规迁移唯一手工编辑源；`database/gaussdb/` 通过 `python3 tools/db/sync_ddl.py` 单向镜像复制（保留 `00_init_opengauss_auth.sh` 不误删）；`database/ddl/` 存放 DBA 独立交付脚本（V16/V18）；`backend/src/main/resources/db/h2/` 存放本地全量对应脚本。
   - 既有 `V1~V18` 脚本 SHA-256 基线指纹固化于 [check_exceptions.json](../../tools/index/check_exceptions.json)，由 `sync_ddl.py --check` 与 `check_index.py#check_ddl_consistency` 双重校验不被回改，新增迁移从 `V19` 起续编。
   - `check_ddl_consistency` 合并 `db/gaussdb + database/ddl(V16,V18)` 与 `db/h2` 比对表、列、主键与索引结构，废弃盲跳过 V16/V18 机制，仅放行显式白名单中的已知方言差异。
   - 隔离 openGauss Docker 验收统一使用容器内置 `gsql`（`docker compose exec -T opengauss su - omm -c "gsql ..."`）执行 `V16/V18` 预置，并验证 `OOS_PC_RPT_SCHEMA_HISTORY` 的 `CHECKSUM IS NOT NULL` 与重启幂等。

## 验证与代价

- **必测反例**：`G6`（双库部分唯一索引正反例 + 迁移 Checksum 与重启幂等）、`G8`（生产 `gaussdb` 缺真实适配器启动失败 + 在线重建端点 404 + `ops` 模式不删审计表）。
- **代价**：演示容器必须显式同时激活 `gaussdb,demo` 双 Profile；任何 DDL 变更后必须运行 `sync_ddl.py` 并同步维护显式方言白名单。
