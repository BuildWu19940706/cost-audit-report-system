# 15: 拆解 `module.excel` 为两段式无长事务架构（保留 `precision() > 15` 保护与多块递进修订）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`14`  
**执行 Provider**：`codex` / `gpt-6.3-astra`（`reasoningEffort: high`）  
**交叉 Review**：`antigravity` / `gemini-4-neon`  
**Status**：ready-for-agent

## What to build
1. **拆解 1,932 行 `ExcelService`（含 660 行 `previewImport` 与 292 行 `renderMaterialSheet`）**：
   - `infra/{StandardExcelExporter,PresentationExcelExporter}`：流式 `SXSSFWorkbook` 写出，**原样保留 `bd.precision() > 15` 自动转 `toPlainString()` 文本无损导出保护**与 `engine.grid.DynamicHeaderExportResolver`；
   - `infra/ExcelWorkbookParser`（**无事务**）：校验魔数、20MB 上限、POI ZipBomb 阈值，解析身份元数据 Sheet 与各业务块行矩阵；
   - `domain/ImportDiffPlanner`（纯函数零框架依赖）：计算 `UPDATE_ONLY / SYNC_KEYS / REPLACE_PERIOD / APPEND` 四模式 diff；
   - `application/{StageImportUseCase,CommitImportUseCase,ExportWorkbookUseCase}`：预检仅末尾写 `EXECUTION + EXEC_STAGE` 时开启 `TransactionTemplate` 短事务（经 `ExecutionLedgerService`）；提交先过 `WriteGuard` 鉴权再判幂等回放，按 `REL_UNIT_GID` 升序加锁（经 `FillInstanceFacade`）、校验 `STAGE_HASH`、维护事务内递进 `inTxDataRev` 逐块调 `FillDataFacade` 原子落库。
2. 升级 `web/ExcelController` 入参为强类型 Record DTO，删除旧 `ExcelService.java` 与 `DynamicHeaderExportResolver.java` 桥接，更新 `excel-io` 卡片与 `table_ownership.json`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.4 节、第 3.4 节、第 4.3 节、第 5.1 节（ARCH-08）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/excel/**`
- `backend/src/test/java/com/pipeline/report/ExcelTwoPhaseSeamTest.java`（新增）
- `docs/index/features/excel-io.md`
- `tools/index/table_ownership.json`（移除 `excel` 豁免）

## 测试接缝（Seam）与验收标准
- [ ] `ExcelTwoPhaseSeamTest` 先红后绿：验证 **`ARCH-08`（`ExcelWorkbookParser` 解析期 `TransactionSynchronizationManager.isActualTransactionActive() == false`）**、16+ 位大数字无损导出为文本单元格（G5）、多块同事务递进修订不被自身误拒。
- [ ] 命令组 A 全绿（与 `T16`/`T17`/`T21` 零文件交集）。

## 独立回滚点
独立模块 commit，二进制导出与标准回导契约 100% 兼容。
