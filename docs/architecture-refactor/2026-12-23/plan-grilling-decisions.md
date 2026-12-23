# 终版架构优化与代码重构 · 压力测试裁决与执行约定（Phase 1 Grilling Decisions）

- **裁决日期**：2026-12-24
- **代码基线**：`main @ 75a21cf`
- **本地集成分支**：`refactor/arch-2026-12-23`
- **基准文档**：[final-refactor-plan.md](final-refactor-plan.md)、[review-comparison.md](review-comparison.md)
- **状态**：已获项目负责人逐项确认（全部同意），作为 Phase 2 拆票与 Phase 3/4 实施验收的最高补充约束。

---

## 1. 环境与基线核验实况（只读自查结论）

| 核验项 | 实测结论 | 执行约定 |
|---|---|---|
| Git 基线与钩子 | `main` 位于 `75a21cf`；`.githooks/pre-commit` 已存在 | 在 `refactor/arch-2026-12-23` 启用 `git config core.hooksPath .githooks`；仅提交 `docs/architecture-refactor/2026-12-23/` 作为 worktree 共享基线；保留未跟踪文件 `docs/项目技术栈与业务模块说明.md` 原封不动。 |
| 双 AI 协作状态 | `dualai mode` 返回 `DISABLED` | 按本任务编排协议由总控调度 T3 Code 三方 Provider（Codex / Antigravity / CodeBuddy）执行与异构互审。 |
| 工具链路径 | Java `17.0.21`、Node `v23.11.0`、npm `10.9.2`、Python `3.9.6`；Maven `3.9.9` 位于 `/usr/local/apache-maven-3.9.9/bin/mvn` | 非交互式 Shell 默认 `PATH` 不含 Maven；所有验收命令与子 Agent Prompt 显式设置 `export PATH="/usr/local/apache-maven-3.9.9/bin:$PATH"`。 |
| 存量测试与索引基线 | 后端 39 个集成/验收测试类；`check_index.py -v` 为 0 错误、5 条卡片过期警告 | Wave 0 清零 5 条过期卡片警告并达成 `check_index.py --strict` 0 错误 0 警告。 |
| Docker / openGauss | Docker CLI `29.8.2`（OrbStack），当前守护进程未启动；宿主机无 `psql` | Wave 1 收官前拉起 OrbStack；命令组 B 在独立隔离卷（`15432/18080`）运行，使用 `docker compose exec -T opengauss su - omm -c "gsql ..."` 替代宿主机 `psql` 执行 `V16/V18` 与迁移校验。 |

---

## 2. 架构压测裁决清单（Q1 ～ Q7）

### Q1 — 集成分支基线与 worktree 共享策略
- 基于 `main @ 75a21cf` 建立本地集成分支 `refactor/arch-2026-12-23`，启用 `.githooks`。
- 将 `docs/architecture-refactor/2026-12-23/`（含终版蓝图、双方案评审、本裁决文档与获批后的 `tickets/`）作为基线文档提交至集成分支，确保所有 `isolation:"worktree"` 子 Agent 直接可读。
- 未经明确指令，严禁向远端 `git push` 或合并回 `main`。

### Q2 — Wave 0 开发/测试期依赖变更授权（遵循 `AGENTS.md` 硬规则）
- **后端 [pom.xml](../../../backend/pom.xml)**：仅新增 `com.tngtech.archunit:archunit-junit5:1.3.0`（`<scope>test</scope>`）。
- **前端 [package.json](../../../frontend/package.json)**：仅在 `devDependencies` 新增 `vue-tsc`、`eslint`、`@eslint/js`、`typescript-eslint`、`eslint-plugin-vue` 并同步 `package-lock.json`。
- **绝对红线**：严禁引入任何生产运行时新框架或中间件（MyBatis-Plus/JPA/Redis/MQ/XXL-JOB 等）。

### Q3 — openGauss Docker 隔离验收环境与命令组 B 修正
- [docker-compose.yml](../../../docker-compose.yml) 后端 `SPRING_PROFILES_ACTIVE` 调整为 `gaussdb,demo`。
- 命令组 B 采用容器内置 `gsql` 替代宿主机 `psql`：
  ```bash
  docker compose exec -T opengauss su - omm -c "gsql -v ON_ERROR_STOP=1 -d report_system -U report_user -W 'Report@2026GaussDB'" < database/ddl/V16__audit_adj_certs_entity_table.sql
  docker compose exec -T opengauss su - omm -c "gsql -v ON_ERROR_STOP=1 -d report_system -U report_user -W 'Report@2026GaussDB'" < database/ddl/V18__fix_adj_certs_comments.sql
  ```
- 校验 `OOS_PC_RPT_SCHEMA_HISTORY` 迁移总数与 `CHECKSUM IS NOT NULL` 一致、实体目录 `/entity-catalogs/sync-status` 4 项全 `SYNCED`，且重启后端容器后迁移严格幂等。

### Q4 — 修正蓝图第 2.2 节模块依赖方向（消除 `approval / fill / query` 环路冲突）
经源码核验，`MaterialFillService` 对 `ApprovalService` 的全部调用均位于迁往 `module.query` 的只读查询方法中；而 `ApprovalService#submit` 与 `ReopenMaterialUseCase` 必须在短事务持锁下访问 `FillInstanceFacade` 与 `FillDataFacade#hasAnyBusinessData`。据此修正模块依赖矩阵并写入 `ARCH-03/ARCH-04`：
- **`module.fill`**：仅允许依赖 `module.template.facade`（以及 `kernel` / `engine` / `adapter.port` / `shared`），**严禁依赖 `module.approval`**；
- **`module.approval`**：允许单向依赖 **`module.fill.facade`**（以及 `kernel` / `adapter.port` / `shared`），严禁依赖 `task` / `calc` / `aggregate` / `fetch` / `excel` / `query`；
- **`module.query`**：允许依赖 **`module.template.facade`、`module.approval.facade`、`module.fetch.facade`** 及登记受控的只读 SQL 投影（严禁任何 DML）。

### Q5 — 深化 `FillInstanceFacade` 锁序接缝与根治 `markDependentParentsStale` 死锁
- **深模块接缝（通过 Deletion Test）**：`FillInstanceFacade` 必须提供统一锁序执行模板（如 `withLockedInstances(Collection<Long> targetIds, LockPolicy, LockedCallback)`），内部封装“去重并按 `REL_UNIT_GID` 严格升序 `SELECT ... FOR UPDATE` → 重读最新节点/冻结/绑定修订/数据修订 → 锁后二次 `WritePolicy` 复核”，避免 6 个调用方各自手写易遗漏的锁后重验步骤。
- **父子死锁根治（AT64）**：写操作在进入短事务加锁前预查直接依赖本实例的上级 `parentRelUnitGids`（经 `ExecutionLedgerService` 只读查询），将 `targetIds ∪ parentRelUnitGids` 合并按 `REL_UNIT_GID` 升序一次性加行锁，并在同一短事务内完成子实例写数与上级 `dependencyStale` 标脏；对极低概率并发新建聚合引用场景，辅以 `AFTER_COMMIT` 幂等兜底标脏。

### Q6 — `AsyncTaskDispatcher` 进度事务隔离与宕机恢复契约修正
- **进度独立事务**：`ProgressReporter.report(processedRows, totalRows, stageMsg)` 的数据库更新必须执行在独立 `Propagation.REQUIRES_NEW` 短事务中（按每 500 行或间隔 ≥ 1s 节流），确保前端轮询实时可见且不受外层业务事务回滚影响。
- **持久化 `execGid` 对账**：创建异步作业时强制把关联 `execGid` 写入 `OOS_PC_RPT_ASYNC_JOB.PAYLOAD_JSON` 约定键；`AsyncTaskHandler` 暴露 `Optional<Long> resolveExecutionGid(Map<String, Object> payloadJson)`（不依赖重启后已丢失的内存命令泛型对象 `C`），由 `AsyncJobRecoveryRunner` 在启动期查 `OOS_PC_RPT_EXECUTION.EXEC_STATE` 对账：`COMMITTED → COMPLETED(100%)`，其余 → `FAILED`。

### Q7 — 未决业务项（`Q07 / Q15 / Q17`）护栏与精简 ADR 落盘
- **未决口径冻结**：
  - `Q07`：保持现行 `BigDecimal` 精确计算与空值/比例规则，前端改用纯字符串格式化不改变舍入语义；
  - `Q15`：仅修复分份批量取数漏传 `periodKey` 与打通既有 `report.async-threshold-rows: 5000`，不改动既有批量部分成功/逐项回执业务语义；
  - `Q17`：仅禁止物理删除审计日志，不擅自新增定时清理；P0-02 查询全量 CSV 导出引入可配置上限 `report.query.csv-max-rows`（默认 `50000`，超限返回 `VALIDATION_ERROR` 明确提示缩小筛选范围）。
- **精简 ADR 落盘（Wave 0 `T02` 交付）**：在 `docs/adr/` 新增 3 份高价值架构决策记录，与既有 `0001-entity-catalog.md` 衔接：
  - `docs/adr/0002-module-boundaries-and-table-ownership.md`（六层分包、37+2 表唯一单写归属、修正后的 `approval → fill.facade` & `query → approval.facade` DAG）；
  - `docs/adr/0003-mvcc-lock-ordering-and-two-phase-tx.md`（统一升序行锁、锁后二次复核、两段式短事务与 `REQUIRES_NEW` 进度/台账对账）；
  - `docs/adr/0004-orthogonal-profiles-and-ops-isolation.md`（`gaussdb` vs `gaussdb,demo` 正交 Profile、`SYS_MOCK_*` 零泄漏与 `@Profile("ops")` 运维隔离）。
