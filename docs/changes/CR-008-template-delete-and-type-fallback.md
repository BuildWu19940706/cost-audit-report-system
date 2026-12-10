# CR-008 模板删除与报表类型可选兜底

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-10 |
| 提出人 / 拍板人 | 业务反馈（缺陷走查）/ 待拍板 |
| 状态 | 已实现 |
| 影响规则编号 | M33（新增）、AT82（新增） |
| 影响卡片 | [template-designer](../index/features/template-designer.md) |

## 背景

1. 报表模板库只能新建、复制、发布和调整草稿，历史遗留或试建的错误模板无法清理，台账持续膨胀；但已被任务采用或被其他模板引用的模板不能直接删除，否则任务绑定、取数方案与外部公式来源会失效。
2. 新建报表模板弹窗的「报表类型」下拉显示「无数据」，无法选择类型，导致无法创建草稿。原因：历史库（openGauss 已交付库）未执行 V5 迁移中的内置报表类型种子插入，`GET /api/v1/templates/types` 返回空数组；前端无兜底选项。

## 拍板口径

- 未被引用的模板支持删除：删除后连同全部草稿／已发布版本、版本下数据块、字段、固定项目、规则、取数方案、绑定字段一并清理。
- 「被引用」判定口径：① 已被任务资料绑定采用；② 被取数方案路由（`OOS_PC_RPT_FETCH_PROFILE_ITEM`）指定；③ 被其他模板规则作为 `EXTERNAL_TEMPLATE` 外部来源引用。任一命中即拒绝删除，提示具体引用方。
- 系统预置查询模板（`QRY_TRUST_REVENUE`，缺失时由 `ensureDefaultQueryTemplate` 自动补建）不参与删除，列表返回不可删原因。
- 模板列表返回 `deletable`、`fetchProfileRefCount`、`externalRefCount`，前端据此禁用删除按钮并提示原因。
- 后端在 `TemplateService#listCustomTypes` 前幂等补录 6 个内置报表类型（编码缺失才插入，不覆盖已有名称与自定义类型）。
- 前端在接口为空或异常时回退到与 V5 一致的内置类型兜底列表，保证「报表类型」始终可选；打开新建弹窗时刷新一次类型。

## 改动范围

| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 后端 | `TemplateController#deleteTemplate` → `TemplateService#deleteTemplate` | `DELETE /api/v1/templates/{tmplGid}`，引用校验（拒绝时提示具体引用方）+ 级联清理 + 审计日志 `TEMPLATE_DELETE` |
| 后端 | `TemplateService#listTemplates` | 补充 `fetchProfileRefCount`、`externalRefCount`、`deletable`、`deleteBlockedReason`（含系统预置模板保护） |
| 后端 | `TemplateService#externalTemplateRefs` | 汇总规则 `EXPRESSION_JSON.sources` 中 `EXTERNAL_TEMPLATE.sourceTmplGid` 引用，按「模板 + 规则键」去重并返回引用方描述 |
| 后端 | `TemplateService#deleteVersionContent` | 版本子表级联清理（与草稿重写共用，避免两处 DELETE 漂移） |
| 后端 | `TemplateService#ensureBuiltinCustomTypes` | 内置报表类型按 `TYPE_CODE` 幂等补录（`BUILTIN_CUSTOM_TYPES` 与 V5 种子一致） |
| 前端 | `TemplateCenterView.vue#deleteTemplate` | 模板列表行「删除」操作、二次确认、刷新列表 |
| 前端 | `TemplateCenterView.vue#loadReportTypes` | 空数组／异常回退 `FALLBACK_REPORT_TYPES`（含实体类型 `resourceGid`） |
| 测试 | `Cr008TemplateDeleteTest` | 未被引用可删除并级联、任务绑定／取数方案／外部引用拒绝并提示引用方、多版本外部引用去重、内置类型自愈 |
| 需求文档 | 规格书第 3 节 M33、追踪矩阵 M33 / AT82 | 新增模板删除口径 |

## 验证方式

- 自动化：`cd backend && mvn -o test -Dtest=Cr008TemplateDeleteTest`（7 个用例通过）。
- 接口手工：`DELETE /api/v1/templates/{tmplGid}` 对未被引用模板返回 `{deleted:true, versionCount:n}`；重复删除返回 `NOT_FOUND`；被绑定模板返回 `TMPL_REFERENCED`。
- 界面手工：模板库列表点「删除」确认后行消失；已绑定模板删除按钮为禁用态并悬浮提示原因；新建模板弹窗「报表类型」下拉可选维度表／明细表／查询表等。

## 遗留与风险

- 仅清理模板定义，不清理历史执行记录（`OOS_PC_RPT_EXECUTION`）中的快照引用；被引用模板本身已禁止删除，正常路径不会产生悬空引用。
- openGauss 存量库若已手工改过内置类型名称，自愈逻辑逐 `TYPE_CODE` 判缺失，不会覆盖已有名称与用户自定义类型。
