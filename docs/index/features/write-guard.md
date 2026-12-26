---
id: write-guard
title: 写入守卫与权限
files:
  - backend/src/main/java/com/pipeline/report/bootstrap/WebMvcAndSecurityConfig.java
  - backend/src/main/java/com/pipeline/report/bootstrap/JacksonAndAsyncConfig.java
  - backend/src/main/java/com/pipeline/report/shared/identity/UserContext.java
  - backend/src/main/java/com/pipeline/report/shared/identity/CurrentUser.java
  - backend/src/main/java/com/pipeline/report/shared/identity/ViewContext.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java
  - backend/src/main/java/com/pipeline/report/adapter/port/MenuAuthPort.java
  - backend/src/main/java/com/pipeline/report/adapter/port/OrgPort.java
  - frontend/src/shared/http/http.ts
  - frontend/src/shared/api/bootstrapApi.ts
  - frontend/src/main.ts
  - frontend/src/App.vue
  - frontend/src/router/index.ts
  - frontend/src/stores/auth.store.ts
  - frontend/src/stores/context.store.ts
  - frontend/src/stores/meta.store.ts
  - backend/src/test/java/com/pipeline/report/WriteGuardHttpSeamTest.java
  - backend/src/main/java/com/pipeline/report/shared/error/ErrorCode.java
  - backend/src/main/java/com/pipeline/report/shared/error/GlobalExceptionHandler.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/WritePolicy.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/ChangeOrigin.java
  - backend/src/test/java/com/pipeline/report/ProfileAndOpsIsolationG8Test.java
rules: [F09, G01, G02, G04, A07, A12, AT11, AT18, AT66, AT80, AT102, AT106, AT108, AT109, AT111]
---

# 写入守卫与权限

## 职责与入口

`main.ts` 注入当前身份，由 `shared/http/http.ts` 发送 `X-User`，服务端结合 `UserContext` 和菜单、组织适配器判断办理条件。组织树端点见任务范围卡。

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/auth/me` | `MetaQueryController#me` |
| GET | `/api/v1/meta/enums` | `MetaQueryController#listEnums` |
| GET | `/api/v1/meta/system-fields` | `MetaQueryController#listSystemFields` |
| GET | `/api/v1/resources` | `MetaQueryController#listResources` |

## 规则、落点与易错点
- 用户、所辖单位和组织树由 `useAuthStore` 提供，任务与数据版本来自 `useContextStore`，枚举及设计器元数据由 `useMetaStore` 缓存。三个 Store 均通过 `shared/api/bootstrapApi.ts` 读取基础数据。服务端仍独立复核管辖范围。

- `WriteGuardService#loadFreshSnapshot` 联查 `OOS_PC_SOURCE_IND_REL_UNIT`、绑定与数据版本扩展。`requireReadable` 检查管辖，不能替代写入判断。
- `requireWritable` 检查菜单、查询类型、单位与任务范围，按操作选择是否校验代填，再检查冻结和可写节点（`DRAFT`、`MGMT_FILL`、`LEGAL_FILL`）。审核流转另核对其允许节点。
- 传入的 `expectedBindingRev` 或 `expectedDataRev` 过期分别报 `BINDING_CHANGED`、`REV_CONFLICT`。行级修订在数据保存路径复核。遇冲突重新取数核对差异，避免覆盖他人修改。

- **虚拟穿透全程只读（AT111）**：前端 `main.ts` 通过 `http.ts#registerViewContextProvider` 在 `drilldown=1` 路由自动透传 `X-Drilldown-Mode: 1` 与 `X-Drilldown-Parent-Comp-Id`；后端 `WebMvcAndSecurityConfig` 解析并写入 `ViewContext`（`afterCompletion` 自动清理），`WritePolicy#verifyWritable` 与 `WritePolicy#requireTaskAndBindingActive` 在穿透态拒绝所有写入、审批、冻结、回导及状态变更操作，工作台详情返回 `drilldownReadOnly=true` 与 `writable=false`。

## 测试与关联卡片

`WriteGuardHttpSeamTest#allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard` 核验范围、菜单和冻结。另测关闭代填后本级与下级的差异。

相关流程见 [task-scope](task-scope.md)、[approval](approval.md)、[fill-workspace](fill-workspace.md)。调用方见 [API 索引](../generated/api.md)。

## CR-026 走查回归

`WebMvcAndSecurityConfig` 在成功打开穿透详情后按会话、用户和单位记住只读状态。后续缺少穿透标志仍只读。普通台账或详情显式携带 `openWorkspace=true` 并成功返回后解除，再按原有权限校验。详见 [ADR-0005](../../adr/0005-workspace-drilldown-session.md)。

`WriteGuardService#requireWorkspaceReadable` 同时核对账号管辖、任务下发和锁定状态、资料有效范围以及会话穿透父单位。读取资格与写入资格分开判断，冻结、审批只读或禁止代填的来源在范围内仍可查看。已移出范围的单位不能继续使用旧快照。穿透中刷新详情不接受请求清空或扩大既有父单位范围。

## 变更历史

- [CR-026 报表单位展示、联合分页及导入导出优化](../../changes/CR-026-报表单位展示、联合分页及导入导出优化.md)　已开发自测完成，待独立验收。新增 `ViewContext` 强制虚拟穿透全程只读，校验查询单位、页快照与块级回导权限，拒绝旧整表预检提交。

[CR-005](../../changes/CR-005-allow-proxy-fill.md)、[CR-006](../../changes/CR-006-full-review-fixes.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
