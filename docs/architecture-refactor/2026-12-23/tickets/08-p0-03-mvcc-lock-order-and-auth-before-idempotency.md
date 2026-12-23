# 08: 落地深模块 `FillInstanceFacade` 锁序接缝、锁后二次复核（P0-03）与幂等回放前置鉴权（P1-04）（G2/G3）

**所属波次**：Wave 1（技术底座、正交隔离与并发锁序收口）  
**拆分模式**：Tracer-Bullet + Core Concurrency Contract  
**Blocked by**：`06`, `07`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（**`reasoningEffort: xhigh`**）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **深化 `FillInstanceFacade` 锁序执行接缝（落实 Q5 裁决）**：
   - 在 `module/fill/facade/` 新建 `FillInstanceFacade` 与 `InstanceLockPolicy`，提供统一的锁序执行入口（如 `executeUnderInstanceLocks(Collection<Long> targetRelUnitGids, boolean includeDependentParents, InstanceLockPolicy policy, LockedInstancesAction<R> action)`）：
     - 预查直接依赖目标实例的上级 `parentRelUnitGids`（经 `ExecutionLedgerService`）；
     - 将 `target ∪ parents` 去重并按 `REL_UNIT_GID` **严格升序**执行 `SELECT ... FROM OOS_PC_SOURCE_IND_REL_UNIT WHERE REL_UNIT_GID IN (...) ORDER BY REL_UNIT_GID FOR UPDATE`；
     - 在持锁状态下重读最新 `InstanceSnapshot` 并强制执行 `WritePolicy` 二次复核（节点、冻结、绑定修订、数据修订），杜绝并发提报/冻结未改 `DATA_REV` 导致的写穿透（P0-03），并彻底根治父子反向加锁死锁（AT64）。
2. **整表提报事务内持锁复核 `hasData`**：
   - 删除 `MaterialController` 在事务外计算 `hasAnyBusinessData` 的做法；`ApprovalService#submit` / `review` / `withdraw` 与 `MaterialFillService` 全部数据写/冻结/无业务/重开入口统一接入 `FillInstanceFacade` 锁序协议，提报在持锁短事务内复核 `hasAnyBusinessData` 与强校验修订。
3. **封堵 P1-04（幂等回放早于权限守卫）**：
   - 修复 `FetchExecutionService#commitFetch`（`L509`）与 `ExcelService#commitImport`（`L1591`）：**必须先校验当前登录用户菜单权限与目标实例管辖单位范围**，通过后才允许查询并返回 `COMMITTED` 幂等回放结果。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P0-03、P1-04）、第 3.3 节、第 5.4 节（G2、G3）
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q5）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/fill/facade/**`（新增）
- `backend/src/main/java/com/pipeline/report/module/fill/application/FillInstanceLockCoordinator.java`（新增）
- `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java`
- `backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java`
- `backend/src/main/java/com/pipeline/report/module/approval/ApprovalService.java`
- `backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java`（仅鉴权前置与锁序衔接）
- `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java`（仅鉴权前置与锁序衔接）
- `backend/src/test/java/com/pipeline/report/ConcurrencyLockOrderG2Test.java`（新增）
- `backend/src/test/java/com/pipeline/report/IdempotencyAuthG3Test.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **G2 并发屏障反例先红后绿**：使用 `CyclicBarrier` 构造多线程真实并发交错：①“保存通过初检 → 提报或单表冻结提交 → 保存继续落库”；②“删除最后一行数据 ↔ 整表提报”；③“父单位汇总 ↔ 子单位改数标脏（验证无死锁）”。断言绝无写穿透、失败方准确收 `409 NODE_READONLY / FROZEN` 且无脏审计残留。
- [ ] **G3 越权回放反例先红后绿**：用户 A 提交 `execGid` 后，无管辖权用户 B 重放同一 `execGid`（取数与回导两条路径）均被 `403 FORBIDDEN` 拦截。
- [ ] 本票合流后执行 **Wave 1 里程碑门禁：命令组 A + 命令组 B（openGauss Docker 隔离冒烟，确认 V16/V18、4 项目录 `SYNCED`、`CHECKSUM` 非空与重启幂等）**。

## 独立回滚点
独立并发契约 commit，合流后标志 Wave 1 全波收官。
