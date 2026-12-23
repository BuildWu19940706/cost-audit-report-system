# 12: 拆解 `module.fill`（`FillInstanceFacade`/`FillDataFacade`、写用例、`RowChangePlanner` 纯域与三类数据仓储）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Wide Refactor — Expand & Migrate  
**Blocked by**：`10`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **完善跨模块写契约**：在 `module/fill/facade/` 定型 `FillInstanceFacade`（统一锁序 + 修订/块状态原子合并 + 审批指针/冻结豁免更新）与 `FillDataFacade`（`saveGeneratedBlockData`、`hasAnyBusinessData`、`loadBlockRows`、`copyBlockData`、`migrateBlockData`，严禁跳过守卫的后门）。
2. **纯领域层 `module/fill/domain/`（零 Spring/JDBC）**：
   - `RowChangePlanner`：剥离空值、`0`、只读格保护、人工覆盖保留/失效判定，精确输出 `INSERT/UPDATE/DELETE/UNCHANGED` 变更计划；
   - `CellConstraintValidator`：字段类型、必填、精度与范围纯函数校验。
3. **三类存储物理隔离仓储 `module/fill/infra/`**：
   - `MaterialInstanceRepository`（唯一操作 `OOS_PC_SOURCE_IND_REL_UNIT`）；
   - `DimDataRepository`（唯一操作 `OOS_PC_RPT_DIM_DATA`）；
   - `DtlDataRepository`（唯一操作 `OOS_PC_RPT_DTL_DATA`）；
   - `EntityDataRepository`（经 `TemplateFacade` 实体目录白名单校验物理表/列名，安全执行 4 张实体表 DML 与批量复制/迁移）。
4. **应用用例与 Controller**：
   - `SaveBlockUseCase`、`SaveMultiOrgUseCase`（多单位一次性按升序加锁原子回滚）、`ApplyGeneratedBlockChanges`、`InstanceStateUseCase`（无相关业务、单表冻结/解冻、复制汇总审阅）；
   - `web/MaterialFillController`（承接写块、多单位保存、无业务、冻结/解冻、复制审阅端点；URL 100% 不变）；
   - 保持 `module.fill` **零依赖 `module.approval`**（落实 Q4，将仅被查询用的引用留待 `T14` 迁出 `MaterialFillService` 读方法）。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 3.1 节（表 #9~#14）、第 4.2 节
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q4、Q5）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/fill/**`
- `backend/src/test/java/com/pipeline/report/module/fill/RowChangePlannerUnitTest.java`（新增）
- `backend/src/test/java/com/pipeline/report/FillFacadeSeamTest.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] `RowChangePlannerUnitTest`（零 DB 毫秒单测）覆盖未变行不抬 `ROW_REV`、不抹 `MANUAL_OVERRIDE`、实填 `0` vs 空值、只读格保护。
- [ ] `FillFacadeSeamTest` + `ConcurrencyLockOrderG2Test` 全绿，`ARCH-02` 验证 `module.fill.domain` 零框架依赖。
- [ ] 命令组 A 全绿（与 `T11` 文件零交集）。

## 独立回滚点
原 `MaterialController` 未拆分端点保持路由完整，URL 零破坏。
