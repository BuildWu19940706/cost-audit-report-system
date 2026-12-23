# 23: 拆解 2,180 行 `MaterialWorkspaceView.vue` 并迁移 `domains/{fill,job}`（`WorkspaceKey` 防串页 + 分份批取期间 + 异步轮询，G1/G3/G7）

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Domain Vertical Refactor  
**Blocked by**：`22`, `17`  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra` + `better-interface` 审查  
**Status**：ready-for-agent

## What to build
1. **建立 `frontend/src/domains/job/`**：
   - 类型化 `api.ts`、`types.ts`、`composables/useJobPoller.ts`（轮询异步作业进度，终态 `COMPLETED` 后仅在 `WorkspaceKey` 未变时触发回调刷新，组件卸载自动清理定时器）与 `views/AuditLogView.vue`。
2. **建立 `frontend/src/domains/fill/` 并拆解 `MaterialWorkspaceView.vue`（2,180 行 → 主壳 ≤ 300 行）**：
   - `api.ts` + `types.ts`（全部通过 `shared/http` 与强类型 DTO）；
   - 4 个核心 Composables：
     - `useWorkspaceContext.ts`（实现 `WorkspaceKey = 实例+版本+块+期间+单位集` 请求代次校验，丢弃晚到旧响应防止慢请求串页覆盖新草稿）；
     - `useBlockDraft.ts`（唯一持有未保存 `CellPatch` 集、新增临时行与删除键集，对接 `ReportGrid` 的 `cell-patch`/`bulk-patch` 并注册至 `context.store` 离开脏拦截）；
     - `useWorkspaceExport.ts`（延续 P0-01 跨期校验与二进制下载错误还原）；
     - `useFetchExecution.ts`（对接 `useJobPoller` 处理 5000+ 行异步取数进度）；
   - 将 6 个弹窗 + 1 个抽屉拆为 `v-if` 按需挂载的自治子组件（取数、汇总、标准回导、导出、审批/重开、无业务声明、校验问题抽屉）；
   - 迁移 `DataCompileView.vue` 至 `domains/fill/views/`，在批量取数弹窗中为按周期分份资料展示期间选择器并必传 `periodKey` 对接 `T17` 契约。
3. 旧 `views/fill/{MaterialWorkspaceView,DataCompileView}.vue` 与 `views/audit/AuditLogView.vue` 改为薄入口或通过路由直接指向 `domains/{fill,job}/views/`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 2.3 节、第 3.4 节、第 4.4 节、第 5.4 节（G1、G3、G7）

## 授权修改文件白名单
- `frontend/src/domains/fill/**`（新增）
- `frontend/src/domains/job/**`（新增）
- `frontend/src/views/fill/{MaterialWorkspaceView,DataCompileView}.vue`（瘦身为薄重导出入口）
- `frontend/src/views/audit/AuditLogView.vue`（瘦身为薄重导出入口）

## 测试接缝（Seam）与验收标准
- [ ] **G7 慢请求防串页单测先红后绿**：模拟切换到新期间后旧期间慢响应晚到，验证被 `WorkspaceKey` 代次丢弃不污染当前草稿；验证多单位保存乐观锁冲突时保留草稿。
- [ ] **G1 跨期 CSV 导出与 G3 `useJobPoller` 单测**通过。
- [ ] `MaterialWorkspaceView.vue` 主壳 ≤ 300 行，零 `any`，命令组 C 全绿（与 `T20`/`T24` 零文件交集）。

## 独立回滚点
仅涉及 `fill`/`job` 前端域，独立可回滚。
