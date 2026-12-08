---
id: fill-workspace
title: 填报工作台
files:
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - backend/src/main/java/com/pipeline/report/common/JsonUtils.java
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
rules: [F01, F04, F06, AT68]
---

# 填报工作台

## 入口与规则

- 在 `/materials/:relUnitGid` 打开主单位资料。单选块切换整个实例，多选块按块保存查看单位，首次进入全选可管辖实例。
- `MaterialWorkspaceView.vue#onWorkspaceOrgMultiChange` 先处理未保存修改。仅本级恢复单单位数据，单选下级跳转该实例，多选按页加载合并行。
- 多选锁定本块写操作。整表办理始终使用标题所示主单位。页签顺序由绑定决定，工作台仅提供切换入口。

## API 与测试

- `MaterialController#getMaterial` 返回主单位、同资料可选实例和模板定义。
- `MaterialController#getMultiOrgData` 接收单位、块、期间、筛选及分页参数。`MaterialFillService#loadMultiOrgFilteredRows` 校验管辖范围，用字段的 EQ、LIKE、RANGE 策略过滤各单位行后再分页。
- MultiOrgBlockViewAndExportTest 验证跨单位分页、来源及越权拒绝。

## 变更历史

- [CR-001 按块选择单位与移除页签移动](../../changes/CR-001-block-multi-org-ux.md)
