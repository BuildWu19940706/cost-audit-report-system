# 22: 构建纯受控动态表格引擎 `shared/report-grid/`（零 `props` 突变、`CellPatch[]` 协议，G7）

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Deep Module / Tracer-Bullet  
**Blocked by**：`21`  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra` + `better-interface` 审查  
**Status**：ready-for-agent

## What to build
1. **构建深模块受控表格引擎 `frontend/src/shared/report-grid/`（零业务 API、零 Pinia、零 `any`）**：
   - `types.ts`：`GridRow`、`GridColumn`、`CellPolicy`、`CellPatch`、`BulkPatchPayload`；
   - `headerTree.ts`：纯函数多级表头树构建、叶列提取、TSV 剪贴板矩阵解析（迁入并增强原 `utils/headerTree.ts`）；
   - `cellPolicy.ts`：纯函数按列策略合成、只读判定、调用 `formatDecimalString` 展示格式化；
   - `csvExport.ts`：纯浏览器 CSV 转义与 UTF-8 BOM 下载（与纯算法分离）；
   - `CellEditor.vue`：按字段类型（`TEXT/NUMBER/DATE/ENUM/BOOLEAN`）拆出的受控单格输入组件；
   - `HeaderColumnNode.vue`：递归多级表头与只读/编辑态外壳，**彻底禁止 `row.values[code] = val` 原地修改 `props`**；
   - `ReportGrid.vue`：容器外壳，完整保留方向键网格导航、IME 中文输入合成保护、校验错误格闪烁聚焦，单格编辑 `emit('cell-patch', CellPatch)`，TSV 矩阵粘贴跳过只读格后一次性 `emit('bulk-patch', CellPatch[])`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P1-07）、第 2.3 节、第 4.4 节、第 5.4 节（G7）

## 授权修改文件白名单
- `frontend/src/shared/report-grid/**`（新增）
- `frontend/src/shared/report-grid/{headerTree,cellPolicy,reportGridPatch}.test.ts`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **G7 冻结输入反例先红后绿**：对 `Object.freeze` 深冻结的 `rows` 输入执行单格编辑补丁与含只读列的 TSV 矩阵粘贴，断言零 `TypeError` 突变、只读格零补丁生成、`CellPatch[]` 输出精确。
- [ ] 键盘导航、IME 合成标志位与无障碍焦点逻辑经 `better-interface` 标准核验。
- [ ] 命令组 C 全绿（`vue/no-mutating-props: error` 与 `no-explicit-any: error` 零违规）。

## 独立回滚点
独立新目录构建，暂不触碰旧 `DynamicReportTable.vue`，与 `T18`/`T19` 零交集。
