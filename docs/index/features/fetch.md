---
id: fetch
title: 接口取数与多版本取数方案路由
files:
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileService.java
  - backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileController.java
  - frontend/src/views/fetch/FetchProfileView.vue
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/test/java/com/pipeline/report/Cr006DataIntegrityTest.java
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
- `FetchProfileService#listTemplateBlockCandidates`：返回模板生效版本（已发布优先、无发布取最新草稿）下**全部数据块**；未配置取数规则的块以 `routable=false`、`planCount=0` 返回，若规则只在草稿版本则带 `draftPlanCount`/`draftVersionNo`，前端置灰并提示"需先发布"。禁止静默过滤，否则新建取数方案下拉只剩"无数据"且无任何原因提示。
- `FetchExecutionService#previewFetch`：命中版本绑定方案时强制锁定 `resourceCode`，拦截任何越权覆盖请求（`FORBIDDEN`）。
- `FetchExecutionService#previewFetch` 的 `periodMode=ROW_PERIOD` 必须由调用方显式传入期间，缺失直接 `VALIDATION_ERROR`，禁止回退到硬编码期间写错分区。
- 取数提交写入的 `valueStates=FETCHED` 仅在值实际变化时生效：同值取数保留原 `MANUAL`/`MANUAL_OVERRIDE` 状态且不递增 `DATA_REV`，避免误动作废取数资格（A10 / T07）。

## 数据表
- `OOS_PC_RPT_FETCH_PROFILE`、`OOS_PC_RPT_FETCH_PROFILE_ITEM`、`OOS_PC_RPT_VERSION_EXT.FETCH_PROFILE_GID`

## 主键规范化与清理动作边界（CR-006）

- `FetchExecutionService#normalizeKeyPart` 为两侧主键共用：`Number`/`BigDecimal` 转 canonical 字符串（`1001.0` → `1001`），字符串只做 `trim` 不解析数值（保护 `01001` 前导零编码），因此 `01001` 与 `1001` 仍视为不同主键。
- `applyMappings` 对主键字段的写入值同样规范化（数值来源写 canonical 字符串），`FIELD_UPDATE` 命中目标不存在主键时的报错附带来源键原始值与目标现有键前 3 个样例。
- `CLEAR_FIELDS_WRITE` 只对 `loadBlockRows` 标记 `saved=true` 的已落库行产生 `CLEAR_FIELDS`；模板合成行（未落库）不参与清理计数，避免造出空记录。

## 测试
- `FetchProfileRoutingTest#versionBoundFetchProfileLocksResourceCodeAndBlocksManualOverride`
- `FetchProfileRoutingTest#blockWithoutFetchRulesStaysListedButNotRoutable`（无规则块仍出现在方案候选列表并标注不可路由）
- `FetchExecutionSeamTest`
- `Cr006DataIntegrityTest`（数值/前导零主键、`CLEAR_FIELDS` 跳过合成行）

## 变更历史
- 2026-12-11 缺陷修复：取数方案候选块列表不再静默过滤未配置取数规则的块，返回 `routable`/`planCount`/`draftPlanCount` 并由前端置灰提示，修复"新建取数方案时模板与数据块下拉显示无数据"。
- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：取数主键规范化、`CLEAR_FIELDS` 跳过未落库行

- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：新增取数方案路由与版本级强制锁定接口
