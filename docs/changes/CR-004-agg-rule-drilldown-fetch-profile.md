# CR-004 汇总规则纠偏、底层明细穿透、公式校验增强与多版本取数方案路由

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-10 |
| 提出人 / 拍板人 | 业务需求方 |
| 状态 | 已拍板（实施中） |
| 影响规则编号 | M13、M14、H04（废止物理归集）、H10、AT46（更新）；AT74～AT79（新增） |
| 影响卡片 | [template-designer](../index/features/template-designer.md)、[fill-workspace](../index/features/fill-workspace.md)、[aggregate](../index/features/aggregate.md)、[calc-validate](../index/features/calc-validate.md)、[data-version](../index/features/data-version.md)、[fetch](../index/features/fetch.md) |

## 背景
1. 维度汇总配置与规则引擎存在 `fieldKey`/`fieldCode` 错配、`SPECIFIED_ITEM` 重算误伤整列求和、校验规则暴露「单位汇总处理」、发布前缺少联动校验等缺陷。
2. 组织树已建有「XX分公司（本级/机关）」等叶子节点，明细业务数据仅在底层/实际发生单位存储，上级单位无需物理复制重复副本，只需在查询、计算与校验时实时穿透聚合下级明细。
3. 公式引擎缺乏 `IF` 等逻辑函数；校验规则缺乏不等式/范围比较与核对值来源数据预览；多监审数据版本需要支持绑定并强制锁定不同的取数接口方案。

## 拍板口径
- **明细块强制禁止 H04 物理归集落库（AT74）**：不设明细块汇总开关，禁止明细跨单位物理复制多份重复数据；工作台隐藏明细块「跨单位汇总」落库按钮，后端拦截明细块归集请求。
- **维度汇总配置与发布前联动校验（AT74）**：`aggPhase`（直接汇总来源值 / 汇总后重算）仅在维度块计算规则（`CALC`）显示，数据校验（`VALIDATE`）隐藏；启用维度汇总必须至少选 1 个参与字段（取消空列表兜底全量数值列求和）；`unitAggregation.fields` 统一存 `fieldKey` 并按 `(itemKey, fieldCode)` 精确排除 `RECALCULATE` 目标；维度汇总完成后联动重算同模板内依赖当前块的其他块 `RECALCULATE` 规则。
- **多层级穿透取数与 SQL 下推聚合（AT75）**：规则来源新增 `orgScope`（`SELF` / `SELF_AND_DESCENDANTS` / `DIRECT_CHILDREN` / `LEAF_DESCENDANTS`），其中 `DIRECT_CHILDREN` 严格按组织树物理直属下一级（不跳级穿透）；跨单位取数走方案 A（实时穿透最新数据 + 提示未审核下级家数与清单）；跨表引用在 `orgScope != SELF` 且本级无实例时直接穿透下级；大明细 `SUM`/`COUNT` 下推数据库 SQL 聚合；数据编制为上级提供本级无实例纯明细表的「虚拟穿透行」（可单选下级平滑代填）。
- **公式引擎升级（AT76）**：计算与校验受限表达式支持 `IF`（含嵌套）、比较符、逻辑运算（`AND`/`OR`/`NOT`/`&&`/`||`）、空值/数学函数（`ISNULL`/`NVL`/`ABS`/`ROUND`/`MAX`/`MIN`）及文本/枚举条件判断，模板发布前执行语法预检。
- **校验增强与规则涉及数据预览（AT77 / AT78）**：校验规则支持比较符（`=`/`!=`/`>`/`>=`/`<`/`<=`）与自定义容差 `tolerance`；整表校验不通过返回公式拆解与来源溯源上下文，工作台支持定位目标格并按来源变量分 Tab 分页预览命中的报表/下级明细数据。
- **多数据版本取数方案路由（AT79）**：模板层同一块配置多候选接口共享字段映射（含默认接口）→ 独立「取数方案」按 `TMPL_GID + BLOCK_KEY` 指定路由接口 → 监审数据版本绑定取数方案，运行时单表与批量取数**强制锁定**使用该版本方案指定的接口。

## 改动范围
| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 数据库 | `V9__fetch_profile_and_rule_enhancements.sql`（三处镜像） | 新增 `OOS_PC_RPT_FETCH_PROFILE`、`OOS_PC_RPT_FETCH_PROFILE_ITEM`，`OOS_PC_RPT_VERSION_EXT` 新增 `FETCH_PROFILE_GID` |
| 后端 | `UnitAggregationService`、`TemplateService`、`TemplateExcelImportService` | 修复 BUG-01～BUG-06、发布前联动与公式语法校验、废除明细块物理归集 |
| 后端 | `CalcAndValidateService`、`ValidationIssue` | `IF`/函数公式引擎、`orgScope` 跨单位穿透、SQL 下推聚合、比较符/容差、校验溯源与预览 |
| 后端 | `FetchProfileService`、`FetchProfileController`、`FetchExecutionService`、`TaskAndVersionService`、`MaterialFillService`、`MaterialController` | 取数方案管理与版本强制锁定、数据编制虚拟穿透行与只读穿透视图 |
| 前端 | `TemplateDesignerDialog.vue`、`FetchProfileView.vue`、`DataVersionView.vue`、`DataCompileView.vue`、`MaterialWorkspaceView.vue`、`router/index.ts`、`App.vue` | 模板汇总/规则/多候选接口 UI、取数方案管理与版本绑定、虚拟穿透与校验数据预览抽屉 |

## 验证方式
- 自动化：`UnitAggregationSeamTest`、`CalcFormulaAndOrgScopeTest`、`FetchProfileRoutingTest`、`ReportSystemAcceptanceTest`
- 索引校验：`python3 tools/index/gen_index.py` & `python3 tools/index/check_index.py`
