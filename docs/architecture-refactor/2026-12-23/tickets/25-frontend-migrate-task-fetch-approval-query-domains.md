# 25: 迁移 `domains/{task,fetch,approval,query}`（强类型 `api.ts`/`types.ts` 与全部管理视图收口）

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Wide Refactor — Migrate  
**Blocked by**：`22`, `20`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **垂直迁移 4 个业务域至 `frontend/src/domains/`（零 `any`、严守 ESLint 边界）**：
   - `domains/task/`：`api.ts`、`types.ts`、`views/{TaskOrgView,DataVersionView,BindingSettingView}.vue`（含 19 位 GID 字符串化处理与换版预检弹窗）；
   - `domains/fetch/`：`api.ts`、`types.ts`、`utils/fetchMapping.ts`（连同 `fetchMapping.test.ts` 迁入）、`views/FetchProfileView.vue`；
   - `domains/approval/`：`api.ts`、`types.ts`、`components/ApprovalHistoryTimeline.vue`、`views/ApprovalCenterView.vue`；
   - `domains/query/`：`api.ts`、`types.ts`、`components/QueryMaterialPanel.vue`（对接 P0-02 流式 CSV 导出端点与 `shared/report-grid` 只读展示）。
2. 将 `utils/aggregatePreview.ts` 与 `aggregatePreview.test.ts` 迁入 `domains/fill/utils/`（或 `shared/utils/`）并确保全目录单测数量只增不减；旧 `views/{task,fetch,approval}/**` 与 `views/fill/QueryMaterialPanel.vue` 暂作薄重导出入口。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 2.3 节、第 5.2 节

## 授权修改文件白名单
- `frontend/src/domains/{task,fetch,approval,query}/**`（新增）
- `frontend/src/views/{task,fetch,approval}/**`（瘦身为薄重导出入口）
- `frontend/src/views/fill/QueryMaterialPanel.vue`（瘦身为薄重导出入口）
- `frontend/src/utils/{fetchMapping,aggregatePreview}*`

## 测试接缝（Seam）与验收标准
- [ ] `fetchMapping.test.ts`、`aggregatePreview.test.ts` 及新增的 4 域类型/查询 CSV 导出单测全部通过。
- [ ] 新迁移的 4 个 `domains/*` 目录下 `any` 为 0、无直调 `axios` / `shared/http/http.ts`，命令组 C 全绿。

## 独立回滚点
独立 4 域迁移 commit，不触碰工作台与设计器。
