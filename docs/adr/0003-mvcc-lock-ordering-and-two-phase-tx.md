# ADR-0003: MVCC 统一升序行锁、两段式短事务与独立进度对账

- **状态**：已采纳（2026-12-24，Wave 0 基线定稿）
- **决策依据**：[终版架构优化与代码重构实施蓝图](../architecture-refactor/2026-12-23/final-refactor-plan.md) 第 3.3、3.4 节；[压力测试裁决 Q5/Q6/Q7](../architecture-refactor/2026-12-23/plan-grilling-decisions.md)

## 背景

现状存在两类高危事务与并发缺陷：
1. **P0-03 并发写穿透**：手填保存先通过事务外 `WriteGuard` 初检，若并发提报或单表冻结先提交（不递增 `DATA_REV`），滞后保存按 `DATA_REV` 匹配仍可写库，导致已提交审批或已冻结报表被静默改写；同时 `MaterialController` 在事务外预计算 `hasData`，与删最后一行并发交错时可能产生空表提报。
2. **P1-02 / P1-03 长事务与异步割裂**：POI 解析（最大 20MB）与跨期全表公式计算滞留在 `@Transactional` 内；异步作业进度写死 `10% -> 100%` 且受外层事务可见性影响，服务重启后无底层执行台账对账恢复。

## 决策

1. **全局死锁免疫锁序与锁后二次复核**
   - 凡涉及多表竞争的写事务，严格按以下顺序访问行锁：
     1) 任务范围 / 绑定只读或共享校验；
     2) `OOS_PC_SOURCE_IND_REL_UNIT`（多实例严格按 `REL_UNIT_GID` 升序 `SELECT ... FOR UPDATE`）；
     3) 当前 `OOS_PC_RPT_APPROVAL_ROUND`；
     4) `OOS_PC_RPT_EXECUTION`；
     5) 按 `(BLOCK_KEY, PERIOD_KEY, RECORD_KEY)` 排序的业务数据行。
   - **锁后强制复核**：任何数据写入与整表提报在拿到实例 `FOR UPDATE` 行锁后，必须重读最新 `PROCESS_NODE`、`IS_FROZEN / VER_FROZEN / FREEZE_OVERRIDE`、`TMPL_VERSION_GID / BINDING_REV`、`DATA_REV`（提报时还须持锁调用 `FillDataFacade#hasAnyBusinessData`）并再次执行 `WritePolicy#verifyWritable`，杜绝 MVCC 写穿透。
   - **幂等回放前置鉴权（P1-04）**：`commitFetch / commitImport / submit / review / withdraw` 必须先校验菜单与管辖单位权限，再处理 `idempotent: true` 回放。

2. **`FillInstanceFacade` 深模块锁序接缝与父子死锁根治（Q5 裁决）**
   - `FillInstanceFacade` 提供统一执行模板 `withLockedInstances(Collection<Long> targetIds, LockPolicy, LockedCallback)`，内部封装去重、按 `REL_UNIT_GID` 升序加行锁、重读实例快照与锁后 `WritePolicy` 二次复核，避免调用方手写漏检。
   - 针对 AT64 上级“待更新（`dependencyStale`）”标脏：写操作在进入短事务加锁前预查直接依赖本实例的上级 `parentRelUnitGids`（经 `ExecutionLedgerService` 只读查询），将 `targetIds ∪ parentRelUnitGids` 合并按 `REL_UNIT_GID` 升序一次性加行锁，并在同一短事务内完成子实例写数与上级标脏；极低概率并发新建聚合引用由 `AFTER_COMMIT` 幂等兜底标脏。

3. **两段式短事务边界（四条铁律）**
   - 外部接口分页拉取（`ExternalFetchPort`）、POI 工作簿解析/渲染、全表公式 AST 求值与跨期 DAG 规划均置于事务外（由 `ARCH-08` 断言 `isActualTransactionActive() == false`）。
   - 短事务通过 `TransactionTemplate` 显式控制（禁止同类 `this.xxx()` 自调用依赖 `@Transactional` / `@Async`），落库采用每批 500 行 `batchUpdate` 并同事务追加 `OOS_PC_RPT_CHANGE_LOG`。
   - 汇总写入与本表联动公式重算必须保持在同一短事务内原子提交或回滚；模板发布进入短事务后须 `FOR UPDATE` 锁版本行并重验 `DRAFT_REV` 与依赖版本未漂移。

4. **异步作业进度独立事务与持久化 `execGid` 对账（Q6 / Q7 裁决）**
   - `AsyncTaskDispatcher` 绑定 `report.async-threshold-rows`（默认 `5000`），超过阈值持久化 `PENDING` 作业并在外层事务 `afterCommit` 后投递有界线程池；分份资料批量取数必传 `periodKey` 并逐项接入该调度器，遵循 `Q15` 护栏**不改动既有批量部分成功/逐项回执业务语义**，同时遵循 `Q07` 护栏**不改动既有 `BigDecimal` 精确计算与空值/比例舍入语义**。
   - `ProgressReporter.report(processedRows, totalRows, stageMsg)` 必须在独立 `Propagation.REQUIRES_NEW` 短事务中执行（按每 500 行或间隔 ≥ 1s 节流），保证前端轮询实时可见且不受外层业务回滚掩盖。
   - 创建异步作业时强制将关联 `execGid` 写入 `OOS_PC_RPT_ASYNC_JOB.PAYLOAD_JSON` 约定键；`AsyncTaskHandler` 暴露 `Optional<Long> resolveExecutionGid(Map<String, Object> payloadJson)`（不依赖重启后丢失的内存命令对象），由 `AsyncJobRecoveryRunner` 在启动期查 `OOS_PC_RPT_EXECUTION.EXEC_STATE` 对账：`COMMITTED → COMPLETED(100%)`，其余 → `FAILED`。

## 验证与代价

- **必测反例**：`G2`（`CyclicBarrier` 并发交错保存/提报/冻结与删末行提报）、`G3`（越权幂等回放、5000/5001 阈值与重启孤儿作业对账）、`G4`（汇总与联动重算原子回滚）。
- **代价**：需要为每个核心写用例显式分离“事务外预检/计算快照”与“短事务锁后复核提交”两阶段代码结构。
