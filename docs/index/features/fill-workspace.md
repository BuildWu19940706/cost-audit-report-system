---
id: fill-workspace
title: 填报工作台
files:
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - backend/src/main/java/com/pipeline/report/common/JsonUtils.java
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/CalcAndValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/WriteGuardHttpSeamTest.java
rules: [F01, F04, F05, F06, C11, AT09, AT68, AT70, AT71, AT72, AT73]
---

# 填报工作台

## 入口与规则

- 在 `/materials/:relUnitGid` 打开主单位资料。单选块切换整个实例，多选块按块保存查看单位，首次进入全选可管辖实例。
- `MaterialWorkspaceView.vue#onWorkspaceOrgMultiChange` 先处理未保存修改。仅本级恢复单单位数据，单选下级跳转该实例，多选按页加载合并行。
- 多选锁定本块写操作。整表办理始终使用标题所示主单位。数据块顺序由绑定决定，工作台仅提供切换入口。

## API 与测试

- `MaterialController#getMaterial` 返回主单位、同资料可选实例和模板定义。
- `MaterialController#getMultiOrgData` 接收单位、块、期间、筛选及分页参数。`MaterialFillService#loadMultiOrgFilteredRows` 校验管辖范围，用字段的 EQ、LIKE、RANGE 策略过滤各单位行后再分页。
- MultiOrgBlockViewAndExportTest 验证跨单位分页、来源及越权拒绝。

顶部下拉框显示块名及行数，切块前确认是否放弃未保存修改。顶部办理整表校验、导出、状态及审批。块工具栏集中单位选择、保存、计算、取数、汇总、本块文件及行操作。

关闭手动新增时，手动保存只允许更新或删除当前实例、本块、本期的已有记录，含新增行的整批请求被拒绝。JSON 和 ENTITY 均执行此检查；取数、汇总、计算及允许的 Excel 导入沿用各自的写入规则。DetailManualAddControlTest 覆盖两种存储。

## 人工覆写失效联动与并发安全（C11 / AT09）

- 维度表保存时，`MaterialFillService#invalidateStaleManualOverrides` 与 `invalidateCrossRowManualOverrides` 监测规范值发生变化的输入字段，按同行链式传递依赖与跨行合计依赖自动清除受影响公式目标格过期的 `MANUAL_OVERRIDE` 状态（兼容 `FIELD_REF`/`BIN_OP`/`FUNC`/`EXPR_TEXT` 与 `AGG_RANGE`），使后续重算覆盖过期人工值；改无关字段保持覆盖值不变。
- `MaterialController` 对查询与填报分页参数执行上限保护（查询 `pageSize <= 500`、填报与多单位查看 `pageSize <= 10000`），并禁用对外 `includeAllRows`。
- `BLOCK_STATE_JSON` 更新（含下级改数标记 `dependencyStale`）前统一使用 `SELECT ... FOR UPDATE` 行锁防并发覆盖。

## 变更历史

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 按块选择单位与移除页签移动](../../changes/CR-001-block-multi-org-ux.md)
