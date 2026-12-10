---
id: template-designer
title: 模板设计器
files:
  - frontend/src/views/template/TemplateDesignerDialog.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
  - backend/src/test/java/com/pipeline/report/TemplateValidateSeamTest.java
rules: [M03, M16, AT08, AT68, AT70, AT72]
---

# 模板设计器

## 配置入口

在模板设计器的“填报页单位控制与查询操作配置”中，逐块设置 `queryConfig.allowMultiOrgSelect`。开启后，填报页默认选中可管辖的本级及下级实例；选中多家只读合并，选中一家按实例权限编辑。详见[填报工作台](fill-workspace.md)。

明细块可独立配置“允许手动新增明细行”和“允许 Excel 导入”。新块和历史模板中缺失或为 null 的开关均按开启处理。关闭手动新增后仍可编辑、删除已有行。

## 发布前依赖校验与权限

- `TemplateService#checkDraft` 与 `getPublishOverview` 要求具备 `TEMPLATE_DESIGN` 或 `TEMPLATE_PUBLISH` 菜单权限。
- 规则依赖图校验中，目标节点 `tNode` 与来源节点 `extractRuleDeps` 均将 `itemKey` 为 `"CURRENT"` 或空白统一归一化为通配符 `"*"`，确保同块与跨块自引用/环路（AT08）检出一致。
- 单条计算规则同样进入自环检测（`CalcAndValidateService#topoOrderRulesInBlock`），目标字段作为自身来源时报 `CIRCULAR_DEPENDENCY`，不再因规则数量少被跳过。
- `TemplateService#createDraftFromPublished` 校验草稿起点版本属于本模板且状态为 `PUBLISHED`（M18 / AT24），阻止跨模板定义灌入当前模板。

## 变更历史

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 明确单位多选的生效范围与默认值](../../changes/CR-001-block-multi-org-ux.md)
