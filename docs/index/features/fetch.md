---
id: fetch
title: 接口取数与多版本取数方案路由
files:
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileService.java
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileController.java
  - frontend/src/views/fetch/FetchProfileView.vue
  - frontend/src/views/fill/MaterialWorkspaceView.vue
rules: [AT79, AT48, AT54]
---

# 接口取数与多版本取数方案路由

## 职责
管理预置接口取数执行（拉取→暂存→预检→原子提交）以及三层解耦的多版本取数方案路由（模板多候选接口共享字段映射 → 取数方案按 `TMPL_GID + BLOCK_KEY` 指定接口 → 数据版本绑定并在运行时强制锁定）。

## 入口
- 前端路由：`/fetch-profiles` → `FetchProfileView.vue`
- 工作台取数：`MaterialWorkspaceView.vue#openFetchDialog`、`runFetchPreview`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/fetch-profiles` | `FetchProfileController#listProfiles` |
| GET | `/api/v1/fetch-profiles/template-blocks` | `FetchProfileController#listTemplateBlockCandidates` |
| GET | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#getProfile` |
| POST | `/api/v1/fetch-profiles` | `FetchProfileController#createProfile` |
| PUT | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#updateProfile` |
| DELETE | `/api/v1/fetch-profiles/{profileGid}` | `FetchProfileController#deleteProfile` |
| POST | `/api/v1/materials/{relUnitGid}/fetch/preview` | `MaterialController#previewFetch` |

## 后端核心符号
- `FetchProfileService#resolveLockedRoute`：按 `(dataVersionGid, tmplGid, blockKey)` 解析强制锁定接口与附加参数。
- `FetchExecutionService#previewFetch`：命中版本绑定方案时强制锁定 `resourceCode`，拦截任何越权覆盖请求（`FORBIDDEN`）。

## 数据表
- `OOS_PC_RPT_FETCH_PROFILE`、`OOS_PC_RPT_FETCH_PROFILE_ITEM`、`OOS_PC_RPT_VERSION_EXT.FETCH_PROFILE_GID`

## 测试
- `FetchProfileRoutingTest#versionBoundFetchProfileLocksResourceCodeAndBlocksManualOverride`
- `FetchExecutionSeamTest`

## 变更历史
- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：新增取数方案路由与版本级强制锁定接口
