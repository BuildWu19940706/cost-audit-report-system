# CR-003：明细块三态 Excel 导入策略（支持隐藏主键覆盖更新已有行）与空白导入模板

- **编号**：CR-003
- **日期**：2026-12-08
- **状态**：已实施
- **涉及规则**：AT72（新增）
- **涉及模块**：模板设计器（`template-designer`）、填报工作台（`fill-workspace`）、Excel 导入导出（`excel-io`）

## 1. 变更背景

明细数据块存在「不支持导入新增，但需支持覆盖更新已有行」的业务场景（例如接口取数生成固定明细记录后，填报人导出离线补充备注或调整可编辑列再回导）。要求导出文件不明文展示数据库主键列，但在 Excel 内排序、筛选或删行后回导不发生行号错位。

## 2. 变更内容

1. **明细块 Excel 导入 3 态策略（`queryConfig.excelImportPolicy`）**：
   - `FULL`（默认）：允许完整导入，支持「下载空白导入模板」及 `UPDATE_ONLY` / `SYNC_KEYS` / `REPLACE_PERIOD` / `APPEND` 四种回导模式；
   - `UPDATE_ONLY`：仅允许覆盖更新已有行（禁止新增、不删库中未出现行、仅覆盖更新模板可编辑列并保留只读/公式列与未导出列原值），隐藏空白模板入口；
   - `DISABLED`：禁止导入，隐藏回导与空白模板入口。
   - 向下兼容历史模板 `allowExcelImport`（`false` 映射 `DISABLED`，其余映射 `FULL`），并与 `allowManualAdd` 保持独立。
2. **明细块标准 Excel 末尾隐藏主键列与行级指纹**：
   - 仅**单块标准导出**（`singleBlock=true`）明细块时，在数据行末尾附加 1 列 Excel 隐藏列（`hiddenKeyColIdx`），表头行不写入，用户不可见：
     - 单单位导出写入 `recordKey`；
     - 多单位 `UPDATE_ONLY` 导出写入 `relUnitGid::recordKey::32位SHA-256指纹`（可编辑列规范化指纹），支持多单位回导预检零全表查库（未改动行直接跳过，仅对改动行校验所属单位管辖权与 `requireWritable` 及 `BatchQuery` 存在性，提交时逐家复核乐观锁原子更新）。
   - `FULL` 策略在多单位查看态下禁用回导并给出明确引导文案。
3. **导出排版分工（整表归档 vs 单块交互）**：
   - **整表导出（`singleBlock=false`）**：不附加隐藏主键列与指纹；文档总标题按最大列宽合并并居中，块底部填报说明按块列宽合并并自动换行。
   - **单块标准导出与空白导入模板（`singleBlock=true`）**：去掉顶部总标题、块子标题及底部填报说明，首行即为表头，方便筛选、排序和表尾续填。
4. **空白导入模板与单单位全量 CSV**：
   - `POST /api/v1/materials/{relUnitGid}/export` 新增 `blankTemplate` 参数，仅对 `FULL` 策略的明细块支持导出仅含表头与元数据的空白导入模板；
   - 补齐单单位明细块在 `exportAll !== false` 时的全量翻页 CSV 导出。
