---
id: template-designer
title: 模板设计器
files:
  - frontend/src/views/template/TemplateDesignerDialog.vue
rules: [M03, AT68]
---

# 模板设计器

## 配置入口

在模板设计器的“填报页单位控制与查询操作配置”中，逐块设置 `queryConfig.allowMultiOrgSelect`。开启后，填报页默认选中可管辖的本级及下级实例；选中多家只读合并，选中一家按实例权限编辑。详见[填报工作台](fill-workspace.md)。

## 变更历史

- [CR-001 明确单位多选的生效范围与默认值](../../changes/CR-001-block-multi-org-ux.md)
