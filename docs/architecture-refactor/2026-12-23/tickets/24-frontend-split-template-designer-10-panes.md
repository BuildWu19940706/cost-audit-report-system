# 24: 拆解 3,877 行 `TemplateDesignerDialog.vue`（10 子面板）并迁移 `domains/template`

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Domain Vertical Refactor  
**Blocked by**：`22`  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra` + `better-interface` 审查  
**Status**：ready-for-agent

## What to build
1. **建立 `frontend/src/domains/template/`（零 `any`、零跨界直调 `axios`）**：
   - `api.ts` + `types.ts`（强类型模板版本、数据块、字段、固定项目、规则、取数规则、配置包与导模契约）；
   - `composables/useTemplateDesigner.ts`（统一持有草稿快照、`draftRev`、未保存脏状态、草稿保存/校验/发布流程）。
2. **拆解 3,877 行 `TemplateDesignerDialog.vue`（→ 容器壳 ≤ 320 行 + 10 个独立子面板）**：
   - `BlockNavSidebar.vue`、`BasicMetaPane.vue`、`DimensionItemPane.vue`、`FieldSchemaPane.vue`、`HeaderTreePreviewPane.vue`（复用 `shared/report-grid` 表头预览）、`CellOverrideGridPane.vue`、`FormulaRulePane.vue`、`ValidationRulePane.vue`、`FetchPlanPane.vue`、`PublishCheckDrawer.vue`。
3. 迁移 `TemplateCenterView.vue`（1,470 行按 Excel 导模、配置包弹窗、T1 导入、版本历史合理拆子组件）与 `PublishCenterView.vue` 至 `domains/template/views/`；旧 `views/template/*.vue` 保留薄重导出入口。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.2 节、第 2.3 节、第 4.4 节

## 授权修改文件白名单
- `frontend/src/domains/template/**`（新增）
- `frontend/src/views/template/{TemplateDesignerDialog,TemplateCenterView,PublishCenterView}.vue`（瘦身为薄重导出入口）

## 测试接缝（Seam）与验收标准
- [ ] `useTemplateDesigner` 与表头/字段草稿构建单测先红后绿。
- [ ] `TemplateDesignerDialog.vue` 主壳 ≤ 320 行，10 个子面板各自独立、零 `any`、零 `props` 原地突变；经 `better-interface` 检查交互与布局。
- [ ] 命令组 C 全绿（与 `T20`/`T23` 零文件交集）。

## 独立回滚点
仅涉及 `template` 前端域，独立可回滚。
