---
id: excel-io
title: 数据 Excel 导入导出
files:
  - frontend/src/domains/fill/composables/useWorkspaceExport.test.ts
  - backend/src/main/java/com/pipeline/report/shared/value/ImmutableData.java
  - backend/src/main/java/com/pipeline/report/engine/grid/DetailFilter.java
  - backend/src/main/java/com/pipeline/report/engine/grid/ReportCsv.java
  - backend/src/main/java/com/pipeline/report/engine/grid/BlockDisplayPolicy.java
  - backend/src/main/java/com/pipeline/report/engine/grid/DynamicHeaderExportResolver.java
  - backend/src/test/java/com/pipeline/report/engine/grid/DynamicHeaderExportResolverTest.java
  - backend/src/test/java/com/pipeline/report/DynamicHeaderExportTest.java
  - backend/src/test/java/com/pipeline/report/WholeTableTitleMergeTest.java
  - backend/src/main/java/com/pipeline/report/kernel/snapshot/PageSnapshotStore.java
  - backend/src/main/java/com/pipeline/report/module/excel/application/CommitImportUseCase.java
  - backend/src/main/java/com/pipeline/report/module/excel/application/ExportWorkbookUseCase.java
  - backend/src/main/java/com/pipeline/report/module/excel/application/StageImportUseCase.java
  - backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelBlockRules.java
  - backend/src/main/java/com/pipeline/report/module/excel/domain/ExcelRowFingerprint.java
  - backend/src/main/java/com/pipeline/report/module/excel/domain/ImportDiffPlanner.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/BlockNormalExporter.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelCellWriter.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelReadProjection.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/ExcelWorkbookParser.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/ExportSheet.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/MaterialSheetRenderer.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/PresentationExcelExporter.java
  - backend/src/main/java/com/pipeline/report/module/excel/infra/StandardExcelExporter.java
  - backend/src/main/java/com/pipeline/report/module/excel/web/ExcelController.java
  - backend/src/test/java/com/pipeline/report/ExcelTwoPhaseSeamTest.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillDataFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java
  - backend/src/main/java/com/pipeline/report/kernel/period/PeriodResolver.java
  - backend/src/main/java/com/pipeline/report/kernel/execution/ExecutionLedgerService.java
  - frontend/src/domains/fill/views/MaterialWorkspaceView.vue
  - frontend/src/shared/report-grid/blockDisplayPolicy.ts
  - frontend/src/shared/report-grid/csvExport.ts
  - frontend/src/shared/report-grid/csvExport.test.ts
  - frontend/src/shared/report-grid/headerTree.ts
  - backend/src/test/java/com/pipeline/report/Cr026UnitDisplayAndExportImportTest.java
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailBlockControlAndSingleExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailUpdateOnlyImportTest.java
  - backend/src/test/java/com/pipeline/report/Cr006ExcelImportGuardTest.java
  - backend/src/test/java/com/pipeline/report/Cr012ExportRowNoTest.java
  - backend/src/test/java/com/pipeline/report/Cr021ReportTest.java
  - backend/src/test/java/com/pipeline/report/TitlePrintAreaTest.java
  - backend/src/test/java/com/pipeline/report/Cr023PresentationLayoutTest.java
rules: [AT19, AT20, AT27, AT33, AT69, AT70, AT71, AT72, AT73, AT84, AT86, AT91, E01, E02, E03, E04, E05, E06, E07, F07, AT99, AT102, AT103, AT104, AT105, AT106, AT107, AT108, AT109, AT110]
---

# 数据 Excel 导入导出

`ExcelController#commitImport` 按预检执行号提交。`ExcelController#exportMerged` 合并多份资料的展示文件，区别于一份资料选择多个单位。

## 两段式回导与导出（T15）

回导与单位汇总共用 `FillInstanceFacade` 锁序。回导只更新实际变更的业务行，不调用汇总专用的完整性写入方法。

- `StageImportUseCase#previewImport` 先校验模板、单位与期间。`ExcelWorkbookParser#parse` 挂起调用方事务，在解压前检查活动事务，按块读取行矩阵。数字和公式数值缓存从原始 XML 数值构造十进制数。
- `ImportDiffPlanner#plan` 根据快照和文件行计算四种明细模式的增改删。多单位覆盖更新先比对可编辑列指纹，仅复核实际改动的单位和记录。完成规划和摘要后才开启短事务，经 `ExecutionLedgerService` 原子写入执行记录和每批 500 行的暂存明细。
- `CommitImportUseCase#commitImport` 通过 `FillInstanceFacade` 按实例编号升序锁定主单位和涉改单位，菜单及管辖鉴权通过后才允许幂等回放。锁后复核可写性、绑定与数据修订、暂存行校验和及 STAGE_HASH。每个单位独立维护 inTxDataRev，下一块使用 `FillDataFacade` 上一块实际返回的修订号。写数、审计与台账提交共用事务。
- `ExportWorkbookUseCase` 通过模板、填报和查询门面取数，标准版与展示版共享流式版式。目录名、单位实例映射、变更键和执行上下文由只读投影补齐。原 Java 服务与动态表头入口保留至 T20，控制器直接调用用例。

## 入口与规则

旧动态表头入口委托给 `engine.grid.DynamicHeaderExportResolver#resolve`，保留原分组键，隐藏空槽时保留正文实填 0 的列。

- `ExcelController#exportExcel` 接收工作台导出请求。`ExportWorkbookUseCase#exportMaterial` 对启用单位多选的目标块合并全量命中行，未指定块时合并所有启用块。其余块取主单位数据。
- 表头和列顺序沿用模板。不可回导的多单位合并工作簿的隐藏表 `__META__` 标记 `multiOrgExport=true` 及 `reimportable=false`；单单位标准版继续使用原元数据格式。
- 整表多块导出（STANDARD 整表、PRESENTATION 整表、合并导出各 Sheet）的第 0 行总标题只按**第一个数据块的渲染列数**合并居中，首块 ≤1 列不合并（CR-021）。总标题不得按跨块最大列数合并，否则次块列多时标题居中到需横向滚动才可见的位置；各块子标题单位与填报说明仍按本块列数合并。
- `ExcelController#previewImport` 拒绝仅含 `__META__` 的合并文件与普通导出文件。多单位、单明细块、非空白标准导出且导入策略未禁用时，使用 `__RPT_META__` 的 `multiOrgUpdateOnly` 标记，仅允许指定目标块以 `UPDATE_ONLY` 按隐藏身份和指纹回导已有行。`useMaterialWorkspace.ts#handleExportBlockNormal` 按三类范围统一导出本块普通 Excel 与 CSV。

动态表头由 `DynamicHeaderExportResolver` 解析。`DynamicHeaderExportTest` 检查合并顺序及查询资料排除。实体明细字段须从生效目录核对，明细导出序号不能当隐藏记录身份。

## 测试

- ExcelTwoPhaseSeamTest 覆盖事务挂起和恢复、四模式差异、两个块的递进修订，以及超过 15 位有效数字按文本无损导出和回导。

- MultiOrgBlockViewAndExportTest 读取实际工作簿，对照列头、选中块行、其余块、隐藏元数据及回导预检。
- WholeTableTitleMergeTest 对照首块 2 列 / 次块 6 列时三种整表导出的总标题合并区（均为 `0..1`）、次块表头与填报说明宽度，以及首块单列不合并的边界。
- Cr023PresentationLayoutTest 对照替换表头合并导出与多资料 `exportMergedPresentation` 的有界列宽和打印区，验证长内容宽度、首块单列单位、序号列与合并标题不撑宽。

工作台顶部按主单位导出整表。在块工具栏导出时，传入 `singleBlock=true` 和 `blockKey`，只渲染该块。单单位标准文件的 `__RPT_META__` 标记 `singleBlockExport=true`、目标块及可回导状态；多单位文件按上述条件区分。

块工具栏预检携带 `targetBlockKey`，检查当前模板配置、文件来源标记及块范围。旧接口省略该参数时逐块检查导入开关。提交前复核权限与预检范围，下列四种明细回导模式均独立于手动新增开关。DetailBlockControlAndSingleExportTest 检查工作簿及预检、提交后的数据。

## 回导收口（CR-006 4.10）

- `detailImportMode` **必填**（`UPDATE_ONLY` / `SYNC_KEYS` / `REPLACE_PERIOD` / `APPEND`）；后端接口不再默认 `REPLACE_PERIOD`，缺失抛 `VALIDATION_ERROR "必须显式指定回导模式"`。
- 期间按 CR-010 解析，文件期间与当前期间不符时拒绝。
- 身份元数据中的 `tmplVersionGid` 解析失败抛 `VALIDATION_ERROR "身份元数据缺少或非法模板版本号"`，不再冒 500。
- `ExcelBlockRules#editableFieldCodes` 兼容读取 `CALC` 规则嵌套 `target.fieldKey`/`target.fieldCode` 与历史顶层字段，确保 `UPDATE_ONLY`/`REPLACE_PERIOD`/`APPEND`/`SYNC_KEYS` 四种明细回导模式及多单位行指纹统一识别公式目标列与只读列。
- `REPLACE_PERIOD`/`APPEND`/`SYNC_KEYS` 均过滤不可写列并在预检 `ignoredFields` 明示；`SYNC_KEYS` 匹配已有行更新仅写可编辑列，新增行额外保留业务主键列 `keyFields`；`REPLACE_PERIOD` 另在 `clearedFields` 列出文件缺失列。
- `ExcelCellWriter#writeTypedCell` 与 `ExcelRowFingerprint#normalizeForHash` 对 `FIXED_TEXT`（含标准/展示双模式及空值默认文本）与非数值文本均安全回退为字符串写出/哈希，不因 `NUMBER` 列占位符（如 `—`）抛 `NumberFormatException`（见 `DetailUpdateOnlyImportTest#allDetailImportModesProtectCalcAndReadonlyColumnsFromTampering` / `dimensionFixedTextInNumberColumnExportsWithoutCrashInBothModes`）。
- 前端回导弹窗列出上述两类列，"确认回导写入"时在 `REPLACE_PERIOD` 且存在 `clearedFields` 的情况下要求二次确认。
- 易错点：不可写列的处理是"过滤 + 预检明示"，不是整份拒绝——批量回导不能因一格失败回滚。

## 安全与防护约定

- `WebMvcAndSecurityConfig#configurePoiSecurity` 收紧 Apache POI `ZipSecureFile` 解压阈值防 Zip Bomb；`ExcelWorkbookParser#parse` 强制校验 20MB 大小上限与 `.xlsx` ZIP 魔数，元数据表使用 `DataFormatter` 安全读取。
- 展示版导出与查询导出对以 `= + - @ \t \r` 开头的文本单元格执行前置单引号转义防 Excel 公式注入（CWE-1236），标准可回导导出保持原值无损。
- 多层表头分隔符统一为 `/`（CR-006）：`HeaderAssembler#parseHeaderPath` 不再把 `>`、`|` 当作层级分隔符，与前端 `shared/report-grid/headerTree.ts` 一致；否则同一 `headerPath="A>B"` 在页面是单层、导出却是两层合并表头。

## 期间双校验（CR-010）

- 回导期间由 `PeriodResolver` 解析：导出写入当前期间元数据；回导要求文件期间等于当前工作台期间，不一致拒绝；整期资料只有末年，分份资料必须显式传 `periodKey`。
- 回导 `EXECUTION` 写入 `PERIOD_KEY`，提交按该期间落库；旧文件中的 `TASK_PERIOD` 仅按末年别名兼容。

## 本块筛选与导出（AT91）

- `useWorkspaceExport.ts#exportBlockCsv` 全量明细按已生效条件逐页读取。单单位固定 `filtersJson` 和 G1 实例、块、期间、数据修订快照，多单位复核各单位修订。`exportAll=false` 直接导出已加载页。未查询的草稿不参与过滤。
- 本块标准 Excel 单单位仍导出全量，不传 `filtersJson`。多单位沿用已生效条件。Excel 回导提交成功后工作台清空筛选回到第 1 页。

## 导出序号列（CR-012 / AT86）

- 块级开关 `reportInfo.exportOptions.showRowNo`（模板设计器「报表信息与操作配置」，默认关闭）。
- `MaterialSheetRenderer#renderMaterialSheet` 仅在 `presentation=true` 且 `tableType=DETAIL` 时，在动态表头解析之后、列数计算之前向 `exportFields` 头部插入合成列 `__ROW_NO__`（表头“序号”、`role=ROW_NO`）；表头按无 `headerPath` 列在全部表头行纵向合并。
- 编号由 `exportMaterial` / `exportMergedPresentation` 传入的同一计数器累加：同一工作簿内跨块连续，合并导出跨多 sheet 连续。
- 标准 Excel（可回导）不插入序号列，隐藏主键列索引与 `__RPT_META__` 不变；普通 CSV 由服务端按网格的序号开关输出，见下方 CR-026。
- 易错点：序号列必须在 `DynamicHeaderExportResolver` 之后插入，否则会被 `HIDE_EMPTY_COLUMNS` 当作空列剔除；计数器必须定义在 sheet 循环之外，否则每张表从 1 重开。

## 整表标准导出版式（CR-022）

整表标准、展示及多资料各 Sheet 的总标题仅按首块实际渲染列数合并（首块为空也计入，含序号列但不计额外单位列；首块单列不合并、标题留 A1），与打印区/列宽口径不同：后者仍按最宽物理列至最后业务行。TitlePrintAreaTest 校验首块单列空、后块宽时首行不合并、标题非空且打印区仍从 A1 覆盖宽块。

工作台「导出整表标准 Excel」按系统模板默认结构在同一 Sheet 向下动态生成，无底板、无预设坐标。整表标准、替换表头合并导出（PRESENTATION）与多资料 `exportMergedPresentation` 共用同一整表版式（CR-023）：仅标准版保留原始默认表头与名称行；三者均保留总标题，空明细仍保留子标题、多级表头与填报说明，不造数据。单列块在业务列右侧单独右对齐显示计量单位，子标题不与单位重叠；多级表头自动换行居中；合并组头按跨列分摊宽度，不把长标题压在首列；跨块同一物理列按最终渲染列（动态替换、隐藏、加序号后）取有界最大列宽，中文全角计 2、跨块同列取最大 +4、限 10-60，按 Sheet 独立收敛；总标题、合并子标题与填报说明不撑大单列，序号列仅序号时保持紧凑为 10、他块同列有业务数据时取最大；长说明换行并设行高；打印区到末个业务行与最宽物理列，A4 页边距、超过 10 列横向、适配一页宽且高度自动。样式复用，保持流式写入，不回读已刷出的行或全量重扫。标准回导元数据、展示不可回导、序号跨块跨 Sheet 连续、公式转义与权限口径均不变；单块、查询与空白模板版式不变。回导为整表元数据记录块起始行，限定扫描边界，避免前块无说明且分隔空行设行高时误读下块标题和多级表头；旧文件、空表与末块明细追加行为保留。

## CR-026 普通导出、整表分离与本块回导收口（AT99 / AT103～AT110）

- **数据块普通导出**：新增 `POST /api/v1/materials/{relUnitGid}/blocks/{blockKey}/export`（`ExcelController#exportBlockNormal` → `ExportWorkbookUseCase#openBlockExport` → `BlockNormalExporter`），统一支持 `ALL` / `FILTERED` / `CURRENT_PAGE` × `EXCEL` / `CSV`（维度块仅 `ALL`）。严格遵循所见即所得（按 `visible` 输出，独立于 `exportable`，序号与填报单位列由 `BlockDisplayPolicy` 统一判定），普通 Excel 元数据强制 `exportMode=NORMAL_BLOCK`、`reimportable=false`，普通 CSV 使用 UTF-8 BOM + 单行扁平中文表头 + 无字段编码行 + 原始数值精度 + 枚举显示名 + 布尔是/否 + 防公式注入（纯负数豁免）。
- **当前页快照一致性（AT106）**：`PageSnapshotStore`（有界 2000 条、TTL 30 分钟、深拷贝不可变）在填报/查询分页时签发 `pageSnapshotId`，`CURRENT_PAGE` 导出复核用户、实例、版本、块、期间、单位范围、生效条件、排序、实际页码、页大小与访问权限；过期提示“当前页面数据已过期，请重新查询后导出。”，禁止静默重查最新数据。
- **整表只出不进与彻底取消整表回导（AT107～AT109）**：整表导出仅按主单位 + `exportable` 生成（忽略块级多选与筛选）并强制 `reimportable=false`。`StageImportUseCase#previewImport` 强制非空 `targetBlockKey` 且校验 `singleBlockExport=true` 与 `reimportable=true`，拒绝新旧整表、普通导出文件与异块文件；`CommitImportUseCase#commitImport` 拒绝缺少 `targetBlockKey` 的历史 `PREVIEWED` 预检执行，同时保留历史 `COMMITTED` 执行的授权幂等回放。
- 单选单位与主实例冲突时拒绝导出。明细复用 `DetailFilter`，按批读取、按命中行计限额。查询 Excel 通过不可变 `QueryFacade.QueryExportData` 传递数据，查询 CSV 分批写入，两类块共用 `ReportCsv`。当前页复用不可变 `PageContext` 比对快照。
- 标准回导预检在创建暂存前核对任务、实例、模板版本、期间和块，单单位还校验来源单位。穿透模式只允许普通导出，拦截整表、标准文件、预检和提交。
- 三种范围均使用工作台读取守卫，逐个检查所选来源的有效范围与穿透父单位。移除单位后拒绝复用旧快照。查询资料兼容入口 `/materials/{relUnitGid}/export` 支持通过 URL、表单或 JSON 的 `compIds` 指定单个单位。`ExcelController#exportExcelJson` 核对请求体与 URL 参数后复用 `exportExcel`，两处冲突或列表为空返回 400，省略时使用主单位。普通块 HTTP 下载在完成校验后传输文件流，查询 CSV 的临时文件随关闭清理。仅显式要求字节数组的进程内调用才读取完整文件。
- **独立标准回导入口**：块工具栏与导出中心明确分离「普通导出（全量/按当前条件/当前页）」与「下载标准回导文件 / 下载空白导入模板 / 标准 Excel 回导」。覆盖用例见 `Cr026UnitDisplayAndExportImportTest` 与 `csvExport.test.ts`。

## 验收定位

导出多块定位、排除列与隐藏列、预置表回导分别对照 AT19、20、27、33。Cr021ReportTest 读回校验多块顺延、单列单位、打印设置及空明细/分隔空行预检无新增。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。普通导出跟随网格，整表只出不进，回导限本块标准文件，当前页使用服务端快照。

- [CR-025 单单位明细服务端过滤与查询按钮](../../changes/CR-025-单单位明细服务端过滤与查询按钮.md)　明细 CSV 只使用已生效条件，本块标准 Excel 保留单、多单位各自范围。

- [CR-023 展示版列宽与打印布局](../../changes/CR-023-展示版列宽与打印布局.md)：替换表头合并导出与多资料合并导出统一整表有界列宽、A4 一页宽与打印区
- [CR-021 整表导出总标题按首块列数合并](../../changes/CR-021-整表导出总标题按首块列数合并.md)：总标题合并宽度改为第一个数据块的渲染列数，首块单列不合并
- [CR-022 模板动态导出与空表声明](../../changes/CR-022-模板动态导出与空表声明.md)：整表标准导出按模板动态生成，回导按块起始行隔离

- [CR-012 实体明细字段物理化、一次性重建与导出序号列](../../changes/CR-012-实体明细字段物理化与导出序号列.md)：正式展示版与合并导出新增可选序号列

- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：回导期间改为与当前期间双校验

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：多层表头分隔符统一为 `/`；回导模式必填、期间严格校验、REPLACE_PERIOD 过滤可编辑列并明示清空列

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 多单位筛选结果导出](../../changes/CR-001-block-multi-org-ux.md)

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T13 同步：关联共享服务 MaterialFillService 已迁出 reopenCompleted 至 ReopenMaterialUseCase，本域业务规则无变更。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
