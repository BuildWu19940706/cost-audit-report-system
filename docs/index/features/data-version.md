---
id: data-version
title: 监审数据版本管理与取数方案绑定
files:
  - frontend/src/domains/task/api.ts
  - frontend/src/domains/task/index.ts
  - frontend/src/domains/task/types.ts
  - frontend/src/domains/task/views/DataVersionView.vue
  - backend/src/main/java/com/pipeline/report/module/task/application/DataVersionUseCase.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/DataVersionRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/facade/TaskFacade.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskDtos.java
  - backend/src/test/java/com/pipeline/report/TaskRebindAndCopySeamTest.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskController.java
  - frontend/src/views/task/DataVersionView.vue
rules: [V01, V02, V03, AT79, AT16, AT18]
---

# 监审数据版本管理与取数方案绑定

T25 前端迁移。数据版本视图通过 taskApi 复制、冻结和绑定取数方案，通过 fetchApi 读取方案列表。

`TaskController#freezeVersion` 和 `TaskController#unfreezeVersion` 均调用 `DataVersionUseCase#setVersionFreeze`。单表操作见[审批卡](approval.md)。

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

- 版本复制先锁任务，再按实例号升序锁定来源。通过 `FillInstanceFacade` 初始化实例，`ApprovalFacade` 新建独立草稿轮次，`FillDataFacade` 深拷贝行。版本、审批、行、执行台账与审计同事务提交，失败可用原请求号重试。
- `DataVersionUseCase#bindFetchProfile`：校验方案存在且启用后，调用 `FetchProfileUseCase#assertProfileCompatibleWithDataVersion` 校验方案路由规则在本数据版本各资料采用版本中存在（缺失抛 `FETCH_PROFILE_INCOMPATIBLE` 并列出资料与版本），再更新 `OOS_PC_RPT_VERSION_EXT.FETCH_PROFILE_GID` 并记录审计日志。
- `DataVersionUseCase#copyDataVersion`：支持复制版本时直接指定目标取数方案；复制前校验来源版本存在且属于当前任务，复制时清除 `_copiedAggregationReviewed*` 标记（AT16 新版本须重新核对复制汇总）。实体明细深拷贝遍历实体目录声明的全部物理表（含 `IS_ENABLED=0` 的历史目录），不再硬编码三张表。

## 测试
- `FetchProfileRoutingTest#bindingBlocksWhenMaterialVersionLacksRoutedRule`
- `BindingAndVersionSeamTest`
- `Cr016CatalogDataDrivenFillTest#fourthEntityTableFlowsThroughSaveCopyAndBusinessDataProbe`

## 变更历史
- [CR-016 实体明细目录配置化同步与数据驱动接入](../../changes/CR-016-实体目录配置化同步.md)：版本复制的实体表清单改由目录驱动
- [CR-009 取数方案改为按取数规则路由](../../changes/CR-009-fetch-rule-routing.md)：绑定方案前增加目标版本规则兼容预检
- [CR-004](../../changes/CR-004-agg-rule-drilldown-fetch-profile.md)：支持数据版本绑定与切换取数方案

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->
