---
id: write-guard
title: 写入守卫与权限
files:
  - backend/src/main/java/com/pipeline/report/bootstrap/WebMvcAndSecurityConfig.java
  - backend/src/main/java/com/pipeline/report/bootstrap/JacksonAndAsyncConfig.java
  - backend/src/main/java/com/pipeline/report/common/UserContext.java
  - backend/src/main/java/com/pipeline/report/common/CurrentUser.java
  - backend/src/main/java/com/pipeline/report/common/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/module/query/web/MetaQueryController.java
  - backend/src/main/java/com/pipeline/report/adapter/MenuAuthAdapter.java
  - backend/src/main/java/com/pipeline/report/adapter/OrgAdapter.java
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
  - backend/src/main/java/com/pipeline/report/shared/identity/UserContext.java
  - backend/src/main/java/com/pipeline/report/adapter/port/MenuAuthPort.java
  - backend/src/main/java/com/pipeline/report/adapter/port/OrgPort.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/WritePolicy.java
  - backend/src/main/java/com/pipeline/report/kernel/guard/ChangeOrigin.java
  - backend/src/test/java/com/pipeline/report/ProfileAndOpsIsolationG8Test.java
rules: [F09, G01, G02, G04, A07, A12, AT11, AT18, AT66, AT80]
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

- `WriteGuardService#loadContext` 联查 `OOS_PC_SOURCE_IND_REL_UNIT`、绑定与数据版本扩展。`requireReadable` 检查管辖，不能替代写入判断。
- `requireWritable` 检查菜单、查询类型、单位与任务范围，按操作选择是否校验代填，再检查冻结和可写节点（`DRAFT`、`MGMT_FILL`、`LEGAL_FILL`）。审核流转另核对其允许节点。
- 传入的 `expectedBindingRev` 或 `expectedDataRev` 过期分别报 `BINDING_CHANGED`、`REV_CONFLICT`。行级修订在数据保存路径复核。遇冲突重新取数核对差异，避免覆盖他人修改。

## 测试与关联卡片

`WriteGuardHttpSeamTest#allWriteEndpointsUniformlyEnforceOrgScopeMenuPermissionAndFrozenGuard` 核验范围、菜单和冻结。另测关闭代填后本级与下级的差异。

相关流程见 [task-scope](task-scope.md)、[approval](approval.md)、[fill-workspace](fill-workspace.md)。调用方见 [API 索引](../generated/api.md)。

## 变更历史

[CR-005](../../changes/CR-005-allow-proxy-fill.md)、[CR-006](../../changes/CR-006-full-review-fixes.md)。

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
