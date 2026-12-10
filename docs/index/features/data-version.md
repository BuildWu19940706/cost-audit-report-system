---
id: data-version
title: 监审数据版本管理与取数方案绑定
files:
  - backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskController.java
  - frontend/src/views/task/DataVersionView.vue
rules: [AT79, AT16, AT18]
---

# 监审数据版本管理与取数方案绑定

## 职责
管理监审任务下的数据版本台账、版本复制、整版本冻结/解冻，以及为数据版本绑定/切换取数方案（`FETCH_PROFILE_GID`）。

## 入口
- 前端路由：`/versions` → `DataVersionView.vue`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/tasks/{taskGid}/data-versions` | `TaskController#listDataVersions` |
| POST | `/api/v1/tasks/{taskGid}/data-versions/copy` | `TaskController#copyDataVersion` |
| PATCH | `/api/v1/data-versions/{dataVersionGid}/fetch-profile` | `TaskController#bindFetchProfile` |

## 后端核心符号
- `TaskAndVersionService#bindFetchProfile`：校验方案存在且启用后更新 `OOS_PC_RPT_VERSION_EXT.FETCH_PROFILE_GID` 并记录审计日志。
- `TaskAndVersionService#copyDataVersion`：支持复制版本时直接指定目标取数方案；复制前校验来源版本存在且属于当前任务，复制时清除 `_copiedAggregationReviewed*` 标记（AT16 新版本须重新核对复制汇总）。

## 测试
- `FetchProfileRoutingTest`
- `BindingAndVersionSeamTest`

## 变更历史
- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：支持数据版本绑定与切换取数方案
