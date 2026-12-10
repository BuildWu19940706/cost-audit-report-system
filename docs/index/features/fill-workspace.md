---
id: fill-workspace
title: 填报工作台
files:
  - frontend/src/views/fill/MaterialWorkspaceView.vue
  - frontend/src/views/fill/DataCompileView.vue
  - frontend/src/components/DynamicReportTable.vue
  - frontend/src/components/HeaderColumnNode.vue
  - frontend/src/utils/headerTree.ts
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java
  - backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java
  - backend/src/main/java/com/pipeline/report/common/JsonUtils.java
  - backend/src/main/java/com/pipeline/report/common/WriteGuardService.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskController.java
  - frontend/src/views/task/BindingSettingView.vue
  - backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/CalcAndValidateSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr006DataIntegrityTest.java
  - backend/src/test/java/com/pipeline/report/Cr006ScopeArchivalTest.java
  - backend/src/test/java/com/pipeline/report/WriteGuardHttpSeamTest.java
rules: [F01, F04, F05, F06, C11, AT09, AT68, AT70, AT71, AT72, AT73, AT80]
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
- `BLOCK_STATE_JSON` 更新（含下级改数标记 `dependencyStale`）前统一使用 `SELECT ... FOR UPDATE` 行锁防并发覆盖；`MaterialFillService#bumpInstanceRevisionAndNotifyParents` 升级修订前先加锁重读，避免请求开始时的快照覆盖汇总写入的 `completeness`。
- 明细/实体行（`DTL_JSON`、`ENTITY`）的删除与存在性判定统一按 `REL_UNIT_GID + BLOCK_KEY + PERIOD_KEY + RECORD_KEY` 限定本期（F04），跨期间主键不得删除或覆盖本期数据。
- 公式人工覆盖权限（C11）仅在本次确实新产生或改写 `MANUAL_OVERRIDE` 值时校验 `OVERRIDE_FORMULA`；原样回传历史覆盖状态不再要求普通填报人具备该菜单。
- 冻结/解冻与已办结重开（A12 / AT66 / G01）在 `requireReadable` 之后追加 `WriteGuardService#requireTaskAndBindingActive`，任务归档、范围锁定或换版迁移中的资料不得变更状态。
- 多单位协同编辑同样受冻结与审批节点只读约束（A07/F05）：主单位不可写时前后端均不放开单元格编辑。

## 上级代填下级开关（AT80）

- 在「报送数据设置」按“任务 + 目录资料”绑定配置开关 `allowProxyFill`（默认允许）。关闭后仅禁止上级对下级实例的**数据填写类**写入：手工保存、Excel 导入、接口取数、无业务声明、复核沿用复制汇总；提报、撤回、单表冻结/重开、公式重算、汇总到本级均放行。
- 服务端统一拦截：`WriteGuardService#requireWritable` 新增 `guardProxyFill` 维度，仅数据填写类入口传 `true`；在任务/绑定有效性校验之后判定，命中 `!allowProxyFill && 目标单位 ≠ 操作人本单位` 抛 `PROXY_FILL_FORBIDDEN`。绑定缺失时 `ALLOW_PROXY_FILL` 视为允许，与绑定列表读取口径一致。
- 前端 `MaterialWorkspaceView` 在下级且被禁时置灰数据填写类按钮并提示，保留汇总与公式计算；多单位协同模式（同时查看本单位与下级）下通过 `DynamicReportTable.vue#canEditRow` 行级判定，下级单位行只读、本单位行仍可编辑。切换开关不递增 `BINDING_REV`，换版沿用原值。
- 易错点：Excel 多单位覆盖更新回导的逐单位守卫失败时，禁代填（`PROXY_FILL_FORBIDDEN`）不能用“数据已被修改”措辞包装，否则会把权限拦截误报成修订冲突。

## 无相关业务与写入互斥（CR-006 4.4）

- `setBusinessState` 只拦"已有数据却声明无业务"；反方向由 `MaterialFillService#saveBlockData` 在落库收口统一拦截：`NO_BUSINESS` 且本次含非空值时抛 `FORBIDDEN`，覆盖人工保存、取数、计算、汇总与 Excel 回导。
- 零行保存、计算结果无变化（计算仅在确有变更时才调用保存）与只读查询放行；前端 `MaterialWorkspaceView.vue` 用 `noBusinessDeclared` 置灰输入区、保存、取数、计算、汇总与导入入口，仅作 UX。
- 易错点：拦截不能只放在人工保存入口，否则其余四条写入路径仍会造出"状态无业务、实际有数"的矛盾数据。

## 单元格写保护与空行兜底（CR-006 4.5 / 4.15）

- `MaterialFillService#enforceCellWriteProtection` 增加 `manualSave` 参数：`DIMENSION`、`DTL_JSON`、`ENTITY` 三分支统一调用；人工保存时忽略客户端回传的 `CALCULATED`/`CALC`/`FETCHED`/`AGGREGATED` 状态，只读或固定文本格被改非空且偏离默认值抛 `READONLY_CELL`，命中 `collectCalcTargets`（`*:fieldCode` 或具体记录）且未配置 `allowManualOverride`/`formulaOverridable` 时抛 `FORBIDDEN`，`ITEM_CODE`/`ITEM_NAME` 角色列豁免。
- 公式目标格是否允许人工覆盖以模板单元格配置为准，客户端回传 `MANUAL_OVERRIDE` 不能绕过 `allowManualOverride`；放行时仍需 `OVERRIDE_FORMULA` 菜单并强制写入 `MANUAL_OVERRIDE` 状态。
- 值是否变化按规范文本比较（数值统一 canonical 字符串）：实体块旧值取自物理列（`BigDecimal` 等），与前端回传的 JSON 数值/字符串类型不同也不得误判为篡改。
- 取数、计算、汇总、Excel 回导走 `saveGeneratedBlockData`（`manualSave=false`），继续按系统状态放行，不受该保护影响。
- `loadBlockRows` 为每行加显式 `saved` 标记，区分模板合成行与已落库行；`saveBlockData` 维度分支在既有行不存在且值全空时跳过写入，不递增 `DATA_REV`、不写审计。

## 移除编报单位（CR-006 4.7）

- 移除只把 `OOS_PC_RPT_MATERIAL_SCOPE.IS_ACTIVE` 置 0，实例与数据留存；读取侧改为经 `OOS_PC_RPT_TASK_BINDING`（实例表无 `BINDING_GID`）关联 `MATERIAL_SCOPE` 并只取 `IS_ACTIVE=1`，被移除单位不再出现在编制列表。
- `TaskBindingService#updateMaterialScopesInternal` 在停用前做移除前置校验：被移除单位任一实例当前轮次不在 `DRAFT`/`COMPLETED` 时整次拒绝，提示"请先撤回或退回该单位资料后再移出编报范围"，避免审批中的资料轮次卡死。
- 重新加入范围会复位 `IS_ACTIVE=1` 并递增 `SCOPE_REV`，历史数据原样回归；`Cr006ScopeArchivalTest` 覆盖移除不可见、审批中拒绝、重新加入可写三条路径。

## 变更历史

- [CR-006 全量走查确认项与组织、审批口径收口](../../changes/CR-006-full-review-fixes.md)：无业务写入互斥、明细/实体单元格写保护、维度空行兜底、移除编报单位软归档

- [CR-005 任务绑定级“是否允许上级代填下级”开关](../../changes/CR-005-allow-proxy-fill.md)

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 按块选择单位与移除页签移动](../../changes/CR-001-block-multi-org-ux.md)
