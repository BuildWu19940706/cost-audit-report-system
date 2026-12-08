---
id: template-designer
title: 模板设计器
files:
  - frontend/src/views/template/TemplateDesignerDialog.vue
  - backend/src/main/java/com/pipeline/report/module/template/TemplateService.java
  - backend/src/test/java/com/pipeline/report/DetailManualAddControlTest.java
rules: [M03, M16, AT68, AT70, AT72]
---

# 模板设计器

## 配置入口

在模板设计器的“填报页单位控制与查询操作配置”中，逐块设置 `queryConfig.allowMultiOrgSelect`。开启后，填报页默认选中可管辖的本级及下级实例；选中多家只读合并，选中一家按实例权限编辑。详见[填报工作台](fill-workspace.md)。

明细块可独立配置“允许手动新增明细行”和“允许 Excel 导入”。新块和历史模板中缺失或为 null 的开关均按开启处理。关闭手动新增后仍可编辑、删除已有行。

## 变更历史

- [CR-003 明细块三态 Excel 导入策略与隐藏主键覆盖更新](../../changes/CR-003-detail-update-only-import.md)

- [CR-002 明细块新增与导入控制、工作台分块操作](../../changes/CR-002-detail-add-import-control.md)

- [CR-001 明确单位多选的生效范围与默认值](../../changes/CR-001-block-multi-org-ux.md)
