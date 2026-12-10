# CR-006 全量走查确认项与组织、审批口径收口

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-10 |
| 提出人 / 拍板人 | 需求方（逐项拍板，见第 4 节） |
| 状态 | **已实现**（2026-12-10 收口，6 批提交见第 12 节） |
| 基线提交 | `46ba44f fix(review): 修复全量走查确认的 12 处逻辑缺陷`（本地领先 `origin/main` 1 个提交，未推送） |
| 影响规则编号 | AT25～AT28（修改）、AT44（修改）、AT49～AT52（修改）、AT63（**部分满足**）、AT66（修改）、AT77 / AT78（**红线，期望值不得变**） |
| 影响卡片 | [fill-workspace](../index/features/fill-workspace.md)、[fetch](../index/features/fetch.md)、[aggregate](../index/features/aggregate.md)、[calc-validate](../index/features/calc-validate.md)、[template-designer](../index/features/template-designer.md)、[excel-io](../index/features/excel-io.md)、[data-version](../index/features/data-version.md)（`approval`、`task-scope` 卡片不存在，见第 8 节） |

## 0. 给接手的开发窗口

1. 先完整阅读仓库根目录 `AGENTS.md`，其中的硬规则与本文件冲突时以硬规则为准，本文件与实现冲突时**停下确认**，不要自行发挥。
2. 基线是 `46ba44f`。开工前执行 `git log --oneline -3` 确认，若 HEAD 已变化，逐项核对行号是否漂移（本文件行号按该基线给出，允许 ±10 行）。
3. `mvn` 不在 PATH，后端测试用：
   ```bash
   cd backend && /usr/local/apache-maven-3.9.9/bin/mvn -o test
   ```
4. pre-commit 已启用（`core.hooksPath=.githooks`），提交会自动跑索引生成；**不要**用 `--no-verify` 绕过。
5. 第 2 项涉及 `CalcCrossOrgAndValidationSeamTest` 的 AT77/78 期望值 `50.04`，这是红线，任何改动都不得让它变化。
6. 第 11 项动手前必须先执行核对 SQL，结果非空**停下来报告**，不要自动转换存量数据。

## 1. 背景

上一轮全量走查（`46ba44f` 已修 12 处）之后，剩余 15 项逐个与需求方讨论并拍板。其中第 8 项属于功能删除（组织调动登记），会让 AT63 只满足后半句，属于需求偏差，必须在规格书与追踪矩阵留痕。

## 2. 通用硬约束

- 代码标识符英文、注释/文档/提交信息中文。
- 金额一律 `BigDecimal`（`DecimalUtils`），禁止 `double`。
- 写操作必须经过 `WriteGuardService` 前置校验；业务异常抛 `BizException`，统一 `ApiResponse` 返回。
- 外部系统只通过 `adapter/` 接口访问。
- 迁移脚本三份镜像同步：`backend/src/main/resources/db/gaussdb/`、`backend/src/main/resources/db/h2/`、`database/gaussdb/`。
- **已交付的 `V*.sql` 不修改**，变更一律新增更高版本号脚本（本次为 `V11__align_unique_indexes.sql`）。
- 改完代码：更新功能卡片 → `python3 tools/index/gen_index.py` → `python3 tools/index/check_index.py`（错误必须为 0）。
- `docs/index/generated/` 下手改无效，会被脚本覆盖。

## 3. 决策总表

| # | 议题 | 最终口径 | 主要改动位置 |
|---|---|---|---|
| 1 | 历史已发布版本 preset 补齐 | 只对草稿生效，已发布版不动 | `TemplateService#ensureTable49PresetStructure` / `#ensureDynamicHeaderPreset` |
| 2 | 纵向合计口径 | CALC + `orgScope=SELF` 排除当前行；VALIDATE 含本行 | `CalcAndValidateService#evalAst` 纵向聚合分支 |
| 3 | 异步作业未接线 | **只登记，不修** | `AsyncJobService` |
| 4 | NO_BUSINESS 与写入互斥 | 服务端拒绝写入，要求先撤销声明；无改数的空保存/空计算放行；前端置灰 | `MaterialFillService`、`MaterialWorkspaceView.vue` |
| 5 | 明细/实体块单元格写保护 | 拒绝式保护，仅 `manualSave=true` 生效 | `MaterialFillService#saveBlockData`、`#enforceCellWriteProtection` |
| 6 | 三岗互斥比对范围 | 比对本轮全部提报人与审核人 | `MenuAuthAdapter`、`MockMenuAuthAdapter`、`ApprovalService#review` |
| 7 | 移除编报单位 | 软归档（读取侧过滤），审批中的单位禁止移出 | `MaterialFillService#listMaterials`、`UnitAggregationService#loadSourceContexts`、`TaskBindingService#updateMaterialScopesInternal` |
| 8 | 组织调动 | **删除登记功能**，组织树保持单套静态 | `TaskAndVersionService`、`TaskController`、`TaskOrgView.vue`、`AGENTS.md` |
| 9 | 配置包跨模板引用 | 导出允许单模板；导入拓扑排序；缺失依赖阻塞该模板导入 | `TemplateService#evaluateOrApplyBundle` |
| 10 | Excel 回导 | 模式必填、期间校验、元数据解析兜底、`REPLACE_PERIOD` 过滤可写列并预检提示 | `ExcelController`、`ExcelService#importMaterial`、`MaterialWorkspaceView.vue` |
| 11 | 表头分隔符 | 后端只保留 `/` | `HeaderAssembler#parseHeaderPath` |
| 12 | 复制作用域与发布幂等 | 复制前置作用域与依赖校验；发布撞唯一索引后重查幂等返回；补 V11 索引 | `TemplateService#createTemplate` / `#publishDraft`、`V11` |
| 13 | 公式未声明标识符 | 发布检查 BLOCKING，运行时不改 | `FormulaExpressionEngine.Parser`、`TemplateService#checkDraft` |
| 14 | 取数主键规范化 | 两侧共用 `normalizeKeyPart` | `FetchExecutionService` |
| 15 | `CLEAR_FIELDS` 造空行 | 取数跳过未落库行 + 写入侧兜底 | `FetchExecutionService`、`MaterialFillService#loadBlockRows` / `#saveBlockData` |

## 4. 逐项实施说明

### 4.1 历史已发布版本 preset 补齐（P1）

**问题**：`@EventListener(ApplicationReadyEvent)` 触发的 `ensureTable49PresetStructure` / `ensureDynamicHeaderPreset` 在 SQL 里不过滤 `VERSION_STATE`，会向**已发布版本**插入 `DIM_ITEM`（`SORT_NO + 1`）并回写 `report_config` / `agg.forbidden`，导致该版本 `DEFINITION_HASH` 与发布时快照不一致，破坏版本不可变语义。

**口径**：启动补数据只对 `VERSION_STATE='DRAFT'` 生效，已发布版本一律不动。

**改动**：
- 两处查询补 `AND VERSION_STATE = 'DRAFT'`（关联 `OOS_PC_RPT_TMPL_VERSION`）。
- 两处写入前复查版本状态，避免启动过程中被并发发布。

**验证**：新增用例——构造已发布版本缺 presets，触发事件后断言该版本 `DIM_ITEM` 数量与 `DEFINITION_HASH` 均未变化；再构造草稿，断言被补齐。

### 4.2 纵向合计口径（P1）

**问题**：CALC 规则在 `orgScope=SELF` 做纵向合计时，`rowByItemKey` 含目标行自身，明细块退回 `cache.rows(...)` 同样含当前行，合计结果把本行算了两遍。

**口径**：
- CALC + `SELF`：**排除当前行**（维度块按 `itemKey` 排除，明细块按 `recordKey` 排除）。
- VALIDATE：**保留含本行**，AT77/78 期望值 `50.04` 不变。
- `orgScope != SELF`（走 `aggregateAcrossInstances`）语义不动；`OTHER_BLOCK` 自指属配置错误，由发布检查阻断，不在此处兜。

**改动**：`CalcAndValidateService#evalAst` 中 `RECORD_SET` / 纵向汇总分支，按当前节点所处规则用途（CALC / VALIDATE）决定是否剔除当前行。

**验证**：新增 CALC+SELF 断言（合计 = 其余行之和）；`CalcCrossOrgAndValidationSeamTest#validateSixOperatorsToleranceAndSourcePreviewPaginationAndAuthGuard` 必须保持 `50.04`。

> 历史坑：上一轮尝试"一律排除本行"导致 AT77/78 得到 `-50`，已回退。本次必须区分规则用途。

### 4.3 异步作业未接线（P1，**只登记不修**）

`AsyncJobService` 的 5000 行阈值分支未被任何调用方触发，实际全部走同步路径。本次只在变更记录登记，不改代码。

### 4.4 NO_BUSINESS 与写入互斥（P2）

**问题**：资料被标记"无相关业务"后仍可写入数据，产生状态与数据矛盾。

**现状核实**：全仓**没有任何写入侧判定**。`NO_BUSINESS` 目前只用于：汇总时跳过空来源（`UnitAggregationService:426`）、计算引用外部无业务表返回空（`CalcAndValidateService:409/747/800`）、提报前置校验（`ApprovalService:173/178`）。`setBusinessState:1095` 只拦"已有数据时声明无业务"，不拦反方向。所以本项是**新增校验**，不是搬迁现有判定。

**口径**：
- **拦截点是 `saveBlockData` 的数据落库收口**（`anyChanged` 判定处），不是只拦人工保存入口。理由：`setBusinessState` 已保证"NO_BUSINESS 状态下不存在任何数据"，这条不变量必须对所有写入路径成立；只拦人工保存的话，取数、计算、汇总、回导照样能把数据写进去，状态与数据再次矛盾。
- **空变更放行**：只读操作、零行保存、计算结果无变化（`CalcAndValidateService` 只在有变更时才调用 `saveGeneratedBlockData`）都不触发拦截。
- 违反时抛 `BizException("FORBIDDEN", "当前资料已声明无相关业务，禁止写入数据；如需填报请先撤销声明")`。
- 前端在 `NO_BUSINESS` 状态置灰输入区与保存按钮，仅作 UX，不作为唯一防线。

**改动**：`MaterialFillService#saveBlockData` 在计算出 `anyChanged` 后、写库前插入判定；`MaterialWorkspaceView.vue` 同步置灰。

**验证**：新增用例——`NO_BUSINESS` 后人工保存带 values 被拒；取数提交、汇总提交同样被拒；空 rows 保存与被跳过的空计算正常返回。

### 4.5 明细/实体块单元格写保护（P2）

**问题**：`enforceCellWriteProtection` 只在 `DIMENSION` 分支调用；`DTL_JSON` 分支直接 `merged.putAll(...)`、`saveEntityRows` 直接拼列，只读格、固定文本格、公式目标格全部可被绕过前端直接改写。

**口径**（拍板为"拒绝"，非静默丢弃）：
1. 只读 / `FIXED_TEXT` / `editable=false` 被改成非空且不等于默认值 → `READONLY_CELL`；`null` 或等于默认值放行。
2. 命中 `collectCalcTargets`（`*:fieldCode` 或具体记录）→ `FORBIDDEN`。
3. **仅 `manualSave=true` 生效**：取数（`saveGeneratedBlockData`）、计算、汇总、Excel 回导均不受影响。
4. 人工保存路径**忽略客户端回传的系统状态**（`CALCULATED` / `CALC` / `FETCHED` / `AGGREGATED`），不得据其放行。
5. `ITEM_CODE` / `ITEM_NAME` 角色列豁免。
6. 实体块现有 `SCHEMA_MISMATCH` 行为不变。

**改动**：
- `enforceCellWriteProtection` 增加"系统写入放行"开关参数（人工保存传 false），并允许 `itemDef == null`（明细/实体无单元格级配置时按字段级 `readonly` / `editable` 判定）。
- `saveBlockData` 的 `DTL_JSON` 与 `ENTITY` 分支调用该保护，`formulaTargets` 由 `collectCalcTargets(block, fieldByCode)` 提供。

**验证**：三条新增用例——明细块只读列篡改 → `READONLY_CELL`；明细块公式目标列篡改 → `FORBIDDEN`；同一请求经 `saveGeneratedBlockData` 写入不被拦。

### 4.6 三岗互斥比对范围（P1）

**问题**：`ApprovalService#review` 只取本轮**最近一条** `SUBMIT` 与最近一条 `PASS`，而一轮内有两段提报（`MGMT_FILL`、`LEGAL_FILL`）与两段审核（`MGMT_AUDIT`、`LEGAL_AUDIT`）。先审管理段、后审法人段的人可以再做 `LEGAL_REVIEW`，因为 `lastAuditor` 已指向后者。

**口径**：
- 复核节点比对**本轮全部提报人与审核人**。
- 审核节点**不**比对提报人（需求原文："填报与审核可兼任，复核与二者互斥"）。
- 不做岗位组合互斥（不禁止账号同时挂 `FILLER` 与 `REVIEWER`），只在具体流转时按人拦。

**改动**：
- `MenuAuthAdapter#checkReviewerExclusion` 签名改为 `(String actionNode, Set<String> excludedActors)`；`MockMenuAuthAdapter` 只负责比对。
- `ApprovalService#review` 一次查出 `SELECT DISTINCT ACTOR FROM OOS_PC_RPT_APPROVAL_ACTION WHERE ROUND_GID = ? AND ACTION_TYPE IN ('SUBMIT','PASS')` 作为入参。

**验证**：新增用例复现"X 审 MGMT_AUDIT → D 提 LEGAL_FILL → Y 审 LEGAL_AUDIT → X 复核 LEGAL_REVIEW"，断言 `FORBIDDEN`；现有 `ReportSystemAcceptanceTest`（审核用填报员账号、复核换 `*_reviewer`）与 `RouteAHardeningTest:259` 必须继续通过。

### 4.7 移除编报单位（P1）

**问题**：移除只把 `MATERIAL_SCOPE.IS_ACTIVE` 置 0，实例与数据留存；写入已被 `WriteGuardService#requireTaskAndBindingActive` 拦，但**读取未拦**（`listMaterials`、聚合来源上下文都不 join `MATERIAL_SCOPE`），被移除单位仍显示在编制列表里；若该单位正在审批中，`review()` 会因同一条守卫失败，导致轮次既不能通过也不能退回，**永久卡死**。

**口径**（软归档，数据不删、不加列、可逆）：
1. 读取侧补范围过滤。**注意实例表 `OOS_PC_SOURCE_IND_REL_UNIT` 没有 `BINDING_GID` 列**，绑定要经 `OOS_PC_RPT_TASK_BINDING` 按 `(TASK_GID, SOURCE_INDEX_GID)` 解析：
   ```sql
   JOIN OOS_PC_RPT_TASK_BINDING b
     ON b.TASK_GID = u.TASK_GID AND b.SOURCE_INDEX_GID = u.SOURCE_INDEX_GID
   JOIN OOS_PC_RPT_MATERIAL_SCOPE s
     ON s.BINDING_GID = b.BINDING_GID AND s.SOURCE_COMP_ID = u.SOURCE_COMP_ID AND s.IS_ACTIVE = 1
   ```
   作用于 `MaterialFillService#listMaterials` 与 `UnitAggregationService#loadSourceContexts`。
2. **接受严格过滤**（无有效 scope 行的实例在编制列表中不可见）。依据：实例的唯一创建路径是 `updateMaterialScopesInternal → ensureInstanceExists`（`TaskBindingService:774/794`）与版本复制（`TaskAndVersionService:437`），两者都发生在"绑定 + 有效 scope + 任务范围"齐备之后；scope 行只会被置为 `IS_ACTIVE=0`，从不物理删除。查询类资料（`Q-01`）同样由 `ensureDefaultQueryMaterial:44-67` 建立绑定并调用 `updateMaterialScopesInternal`，会被正常保留。目录项尚未绑定资料的情况本来就没有实例，不受影响。
3. 写入侧保持现状。
4. 单位重新加入范围时 `updateMaterialScopesInternal` 会把 `IS_ACTIVE` 复位为 1、`SCOPE_REV + 1`，历史数据原样回归（不要物理删除）。
5. **移除前置校验**：对被移除的每个单位，检查其全部实例当前轮次 `PROCESS_NODE`，只要存在不属于 `DRAFT` / `COMPLETED` 的，整次拒绝并提示"请先撤回或退回该单位资料后再移出编报范围"。
6. "已报/未报类统计查询"**在代码中不存在**（`MATERIAL_SCOPE` 全仓仅出现在两个类：`WriteGuardService:219` 与 `TaskBindingService:125/383/743/758/762/767`，均为写入守卫或绑定配置读取，无计数统计）。本子条删除，不再寻找。

**验证**：新增用例——移除后 `listMaterials` 不再返回该单位、写入抛 `FORBIDDEN`；审批中移除被拒；重新加入后数据仍在且可写。

### 4.8 删除组织调动登记（功能删除）

**口径**：组织树只保留 `SYS_MOCK_ORG` 一套静态数据；单位真实变动由人工重新填报。**表保留空表**，不做 DROP。

**改动**：
- 后端：`TaskAndVersionService#listOrgTransfers`、`#recordOrgTransfer` 整个删除；`TaskController` 的 `GET/POST /tasks/{taskGid}/org-transfers` 删除。`java.time.LocalDate` 无残留 import（均为全限定名）。
- 前端：`TaskOrgView.vue` 的「+ 登记组织调动」按钮、调动台账区块、登记弹窗、`transfers` 状态、`loadAll` 里的 GET、`submitTransfer`、`.transfer-arrow` 样式。
- 保留：组织树展示；`MockOrgAdapter#detectAncestorDescendantConflicts`（AT63 后半句仍需它）。
- 文档：`AGENTS.md:37` 删除 `org-transfer` 路由行；变更记录登记 AT63 部分满足。

**需求偏差**：`docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md:332` 的 AT63 前半句"任务期间单位调动"不再具备实现路径。在规格书该行与追踪矩阵 AT63 条加注"仅满足按当天静态组织树识别上下级并阻止混选"，**不改写原始措辞**。

**验证**：全仓 grep `org-transfers` / `orgTransfer` 仅剩文档变更记录；组织树页面可正常展示；单位混选冲突提示正常。

### 4.9 配置包跨模板引用闭环

**问题**：导入时 `sourceTmplCode → sourceTmplGid` 的解析依赖 `tmplGidByCode`，而它只在循环内新建模板后才回填（`TemplateService:2720`），因此**包内模板的先后顺序决定成败**；解析不到时既不报错也不记为 issue，悬空引用直接落草稿。

**口径**：
1. 导出允许单模板，不做依赖完整性校验。
2. 导入前按 `sourceTmplCode` 依赖对 `incomingTemplates` 做**拓扑排序**，被引用者优先；包内成环抛 `CIRCULAR_DEPENDENCY`。
3. 解析不到的引用记入 `itemIssues`，码 `MISSING_DEPENDENCY`，**阻塞该模板导入**（其余模板照常导入），消息列出缺失的 `sourceTmplCode` 与宿主规则名。
4. 不做 `externalTemplateRefs` 依赖清单。

**改动**：`TemplateService#evaluateOrApplyBundle` 循环前插入排序步骤；`:2643-2649` 解析失败分支追加 issue。

**验证**：新增用例——包内 A 引用 B 且 A 在前，导入成功；只含 A 不含 B，A 报 `MISSING_DEPENDENCY` 且 B 无关；A↔B 互引报 `CIRCULAR_DEPENDENCY`。

### 4.10 Excel 回导收口

**问题**：`ExcelController:76` 默认 `REPLACE_PERIOD`（前端默认是 `SYNC_KEYS`，故只影响非 UI 调用）；`ExcelService:755` 的 `periodKey` 来自文件 meta 且无校验；`:743` 缺字段直接 `NumberFormatException` → 500；`REPLACE_PERIOD` 删旧建新只写文件中的列，`exportable=false` 的列必被清空，且不过滤 `editableCodes`。

**口径**：
1. `detailImportMode` **必填**，缺失抛 `VALIDATION_ERROR "必须显式指定回导模式"`。
2. 期间校验基准取 `TASK_PERIOD`：`effectivePeriod(meta.periodKey)` 必须等于 `TASK_PERIOD`，否则 `CONTEXT_MISMATCH`，文案写清"文件期间 X，当前期间 TASK_PERIOD"。依据：系统没有"资料当前期间"的持久状态——`MaterialFillService:446` 只是把请求里的 `periodKey` 回显（缺省 `TASK_PERIOD`），导出侧 `effectivePeriod` 也是同一缺省；多期间落库只可能来自计算规则 `ROW_PERIOD`，不属于回导场景。**不要**采用"两侧都是显式期间才比较"的写法：服务端侧永远不显式，等于完全不校验。将来若支持多期间填报，改为从实例上下文取当前期间再比较。
3. `:743` 包 try-catch，缺键/非法 → `VALIDATION_ERROR "身份元数据缺少或非法模板版本号"`。
4. `REPLACE_PERIOD`：插入行按 `editableCodes` 过滤（与 `UPDATE_ONLY` 的 `:1014` 一致）；预检响应增加 `clearedFields`（当前块字段中文件未包含者），前端确认弹窗列出"以下 N 列将因本次覆盖被清空"并要求二次确认。
5. **回导侧遇到不可写列是"过滤 + 明示"，不是拒绝**（与 4.5 的人工保存有意不同：批量路径不能因一格失败整份回滚）。

**验证**：新增用例——缺 `detailImportMode` → 400；期间不符 → `CONTEXT_MISMATCH`；meta 缺 `tmplVersionGid` → `VALIDATION_ERROR` 而非 500；`REPLACE_PERIOD` 导入后只读列保持原值、`clearedFields` 正确列出。

### 4.11 表头分隔符统一（P2）

**问题**：后端 `HeaderAssembler#parseHeaderPath:61` 把 `/`、`>`、`|` 都当层级分隔符；前端 `utils/headerTree.ts:42` 只认 `/`。同一个 `headerPath="A>B"` 在页面是一层表头，导出 Excel 是两层合并表头。

**口径**：统一为 `/`，后端删掉 `>` 和 `|`；Javadoc 同步。

**前置核对 SQL**（务必先跑，结果非空则停下报告）：
```sql
SELECT TMPL_VERSION_GID, BLOCK_KEY
FROM OOS_PC_RPT_TMPL_BLOCK
WHERE BLOCK_CONFIG_JSON LIKE '%>%' OR BLOCK_CONFIG_JSON LIKE '%|%';
```
核到结果后需人工确认这些字符确实出现在 `headerPath` 里（也可能是表头文案本身）。当前种子与样例配置包全部使用 `/`，预期为空集。

**验证**：`ExcelService` 导出多层表头用例 + 前端 `headerTree.test.ts` 补一条断言（`A>B` 视为单层）。

### 4.12 复制作用域与发布幂等（P1）

**问题一**：`createTemplate` 的复制分支只校验来源版本 `PUBLISHED`，不校验来源模板作用域，也不校验复制进来的 `EXTERNAL_TEMPLATE` 引用是否可达。跨作用域复制能保存成功，直到发布才被 `checkDraft` 的 `EXT_SCOPE_FORBIDDEN` 拦下；引用悬空的新模板要到计算时才炸。

**问题二**：`publishDraft` 的幂等是"先查再写"，两个同 `reqId` 的并发请求都查到空集，只有一个 `UPDATE` 成功，另一个抛 `REV_CONFLICT`——重试拿到冲突而不是幂等结果。

**问题三**：`UK_RPT_TMPL_VER_PUB_REQ` 与 `UK_RPT_TMPL_TASK_CODE` 在 h2 镜像里是普通 `CREATE INDEX`，gaussdb 是部分唯一索引，三份镜像语义不一致，导致并发缺陷在测试环境测不出来。同类的 `UK_RPT_TMPL_COMMON_CODE` 也是普通索引，但**本次不动**，理由见第 6 节。

**口径**：
1. 复制前置校验作用域，规则与 `checkDraft:1207-1216` 一致：`COMMON` 目标只能从 `COMMON` 来源复制；`TASK` 目标只能从 `COMMON` 或**同任务** `TASK` 来源复制；违反抛 `EXT_SCOPE_FORBIDDEN`。
2. 复制时扫描来源版本全部 `EXTERNAL_TEMPLATE` 的 `sourceTmplGid`，校验目标模板存在且 `LATEST_VERSION_GID` 非空，缺失抛 `MISSING_EXT_TMPL`。
3. `publishDraft` 的 `pubUpdated == 0` 分支：先按 `TMPL_GID + reqId` 重查已发布记录，命中且哈希一致则返回该版本详情，未命中才抛 `REV_CONFLICT`。
4. 新增 `V11__align_unique_indexes.sql`（三份镜像）修正索引，见第 6 节。

**验证**：新增用例——`TASK→COMMON` 复制被拒；复制含失效外部引用的模板被拒；同 `reqId` 并发发布返回同一版本；h2 上重复 `PUBLISH_REQUEST_ID` 触发唯一索引冲突。

### 4.13 公式未声明标识符（P2）

**问题**：`validateSyntax` 以 `skipEval=true` 运行，任何标识符都返回 `ONE`，不检查是否存在；运行时未知标识符在 `FormulaExpressionEngine:330-341` 返回 `null`，按空值策略变 0 或 null。于是"变量名拼错"发布通过、计算静默得 0。

**口径**：
1. 在 `Parser` 内采集标识符（`skipEval` 模式下，排除函数名、`true/false/null`），**不要用正则**（会把字符串字面量内容误判）。
2. 发布检查新增 `UNDECLARED_IDENTIFIER`（BLOCKING），消息列出未声明变量与已声明变量清单。
3. **运行时不改**，避免存量模板批量失败。

**验证**：新增用例——正文 `A + B` 而只声明 `A`，发布被拒并给出 `B`；正文含字符串 `'B'` 时不误报。

### 4.14 取数主键规范化（P2）

**问题**：`buildTargetNormalizedKey:604` 与 `buildSourceNormalizedKey:624` 都用 `v.toString().trim()` 比较。接口返回 JSON 数字 `1001.0`、表里存字符串 `1001` 时匹配失败。后果按策略不同：`FIELD_UPDATE` 整批报"目标不存在的新主键"；`CLEAR_FIELDS_WRITE` 维度表整批失败、明细表多造行；`SYNC_KEYS` 表现为删旧建新（`recordKey` 全换、未映射列丢失）。

**口径**：
1. 抽 `normalizeKeyPart(Object)`：`Number` / `BigDecimal` → `DecimalUtils.toCanonicalString(new BigDecimal(v.toString()))`；`String` → 仅 `trim()`（**不解析数值**，保护 `01001` 这类前导零编码）；其他 → `toString().trim()`。
2. 两侧都用它。
3. 主键字段的**写入值**也规范化（`applyMappings` 中，来源是数值且目标是主键时写 canonical 字符串），避免把 `1001.0` 写进主键列。
4. `FIELD_UPDATE` 的报错文案追加"来源键原始值"与"目标现有键前 3 个样例"。
5. 不加宽松匹配：`01001` 与 `1001` 仍视为不同。

**验证**：新增用例——源 `1001.0` 与目标 `1001` 匹配成功；源 `01001` 与目标 `1001` 不匹配；`SYNC_KEYS` 下 `1001` 与 `1001.0` 不再产生删旧建新。

### 4.15 `CLEAR_FIELDS` 造空行（P2）

**问题**：`loadBlockRows` 对维度块返回模板全部固定项目，未落库的项目是合成行（`recordKey = DIM_<item>_<period>_DEFAULT`、`rowRev = 0`）。`CLEAR_FIELDS_WRITE` 把"目标有、来源没有"的行全部转成清理动作，提交时 `saveBlockData` 查不到既有行 → INSERT 一条 `DATA_JSON` 全 null、状态全 `CLEARED` 的空记录，并触发 `DATA_REV + 1` 与"上报待更新"。

**口径**：
1. `loadBlockRows` 为每行加显式标记 `saved: true/false`（不要用 `rowRev == 0` 隐式推断）。
2. `FetchExecutionService:319-329` 遇到 `saved == false` 不产生 `CLEAR_FIELDS`（本来就没有值可清），`clearFieldCount` 相应不计。
3. `saveBlockData` 维度分支 INSERT 前兜底：既有行不存在且本次 `values` 全部为 null → 跳过该行，不 INSERT、不计 `anyChanged`。

**验证**：新增用例——维度块有 5 个固定项目未落库，`CLEAR_FIELDS_WRITE` 提交后 `DIM_DATA` 行数不变、`DATA_REV` 不变、无审计新增记录；已有值的项目正常被清空并刷新状态。

## 5. 提交划分与执行顺序

| 批次 | 内容 | 说明 |
|---|---|---|
| 1 | 4.2、4.4、4.5、4.14、4.15 | 数据正确性组 |
| 2 | 4.7、4.8 | 任务与范围组（含组织调动删除） |
| 3 | 4.1、4.9、4.11、4.12、4.13 | 模板与配置包组（含 V11） |
| 4 | 4.10 | Excel 回导组 |
| 5 | 4.6 | 审批组 |
| 6 | 4.3 | 只写变更记录 |

每批提交前执行第 9 节全部命令；提交信息用中文，格式 `fix(scope): ...` / `refactor(scope): ...` / `feat(scope): ...`。

## 6. 数据库变更

新增 `V11__align_unique_indexes.sql`，三份镜像同步。

**h2**（不支持部分索引；H2 的唯一索引对 NULL 视为各不相同，语义与 gaussdb 的部分唯一索引等价）：
```sql
DROP INDEX IF EXISTS UK_RPT_TMPL_VER_PUB_REQ;
CREATE UNIQUE INDEX IF NOT EXISTS UK_RPT_TMPL_VER_PUB_REQ
    ON OOS_PC_RPT_TMPL_VERSION (TMPL_GID, PUBLISH_REQUEST_ID);

DROP INDEX IF EXISTS UK_RPT_TMPL_TASK_CODE;
CREATE UNIQUE INDEX IF NOT EXISTS UK_RPT_TMPL_TASK_CODE
    ON OOS_PC_RPT_TEMPLATE (OWNER_TASK_GID, TMPL_CODE);
```

**gaussdb（两份内容相同）**：
```sql
DROP INDEX IF EXISTS UK_RPT_TMPL_VER_PUB_REQ;
CREATE UNIQUE INDEX IF NOT EXISTS UK_RPT_TMPL_VER_PUB_REQ
    ON OOS_PC_RPT_TMPL_VERSION (TMPL_GID, PUBLISH_REQUEST_ID)
    WHERE VERSION_STATE = 'PUBLISHED' AND PUBLISH_REQUEST_ID IS NOT NULL;

DROP INDEX IF EXISTS UK_RPT_TMPL_TASK_CODE;
CREATE UNIQUE INDEX IF NOT EXISTS UK_RPT_TMPL_TASK_CODE
    ON OOS_PC_RPT_TEMPLATE (OWNER_TASK_GID, TMPL_CODE)
    WHERE SCOPE_TYPE = 'TASK';
```

> 注意：gaussdb 上这两个索引本就存在且语义正确，V11 只是幂等重建；h2 是从普通索引升级为唯一索引。执行前确认 h2 测试库无重复 `(OWNER_TASK_GID, TMPL_CODE)` 行（测试库每次重建，正常无风险）。h2 的 `(OWNER_TASK_GID, TMPL_CODE)` 唯一索引对 NULL 视为各不相同，公共模板（`OWNER_TASK_GID` 为 NULL）不会互相冲突，与 gaussdb 的部分唯一索引语义等价。

**为什么 `UK_RPT_TMPL_COMMON_CODE` 不动**：gaussdb 侧是 `UNIQUE (TMPL_CODE) WHERE SCOPE_TYPE='COMMON'`，业务校验 `checkTemplateCodeUnique:2209-2220` 同样只在 COMMON 域内查重，即**允许公共模板与某任务私有模板使用同一编码**。h2 不支持部分索引，若改成 `UNIQUE (TMPL_CODE)`，这种合法组合会被数据库拒绝，与业务口径直接冲突；用计算列模拟需要给 `OOS_PC_RPT_TEMPLATE` 加列且三份镜像不对称，收益不抵成本。

两个必须补、一个不补的分界是：`UK_RPT_TMPL_VER_PUB_REQ` 是**发布幂等的生产正确性依赖**（第 4.12 项的"撞索引后重查"离开它就不成立），必须在测试环境可验证；`UK_RPT_TMPL_COMMON_CODE` 只是并发重复创建的数据库兜底，业务层单线程校验已覆盖，h2 上缺它只影响一个极小概率的并发用例。

除本脚本外，其余 14 项**不涉及表结构变更**（第 7 项不改表、第 8 项不删表、第 15 项的 `saved` 是内存行标记）。

## 7. 文档同步清单

1. 功能卡片**只更新实际存在的 7 张**：`fill-workspace`、`fetch`、`aggregate`、`calc-validate`、`template-designer`、`excel-io`（`data-version` 仅在被本 CR 触及 `TaskAndVersionService#copyDataVersion` 时才改）。各自补「行为」「易错点」「关联文件」「变更历史」并链接本 CR。
2. **`approval` 与 `task-scope` 卡片不存在**（`docs/index/features/` 现有 `calc-validate`、`excel-io`、`fill-workspace`、`aggregate`、`data-version`、`fetch`、`template-designer` 七张）。本次**不新建**，第 4.6、4.7、4.8 项的文档记录落在本 CR 与需求文档里。实现时**禁止**新增 `// @feature approval`、`// @feature task-scope` 锚点——`check_index.py:84` 对"锚点没有对应卡片"报**错误**并阻断提交；确需锚点时先建卡片再提交。卡片缺失本身登记到第 8 节。
3. `AGENTS.md`：删除 `org-transfer` 路由行；**不要**为不存在的卡片补路由行，也不需要为本次改动的其他卡片调整路由表。
4. `docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md`：AT63 加注"部分满足"（不改原措辞）；AT44、AT49～AT52、AT66、AT25～AT28 描述如与本次口径不符，直接更新条目。
5. `docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv`：同步上述条目。
6. `python3 tools/index/gen_index.py` → `python3 tools/index/check_index.py`（错误 0；警告逐条判断）。
7. 本文件状态在实现完成后改为"已实现"。

## 8. 登记但本次不修

- 异步作业未接线（4.3）。
- 模板发布检查 `hasExternalTemplateCycle` 只沿 `LATEST_VERSION_GID` 遍历（草稿未发布时环检测不完整）。
- 汇总跨单位不校验来源单位是否仍在本资料有效编报范围内（第 7 项只做了读取侧过滤；绕过前端直接传 `selectedCompIds` 仍可汇总已移除单位）。
- 明细块公式目标列在规则 `target.itemKey` 写成具体项目时无法与 `recordKey` 对齐，属数据模型缺口（第 5 项按"能判就判"实现）。
- h2 镜像缺 `UK_RPT_TMPL_COMMON_CODE` 的数据库级唯一性（业务层 `checkTemplateCodeUnique` 已覆盖，见第 6 节）。
- `AGENTS.md` 路由表共 17 个卡片 id，物理上只有 7 张卡片。缺卡的是 `template-excel-import`、`template-bundle`、`template-publish`、`task-scope`、`binding`、`approval`、`query-material`、`write-guard`、`job-audit`（第 8 项删掉 `org-transfer` 后正好这 9 个）。建议单开一个"补齐功能卡片"的 CR 处理，不要在缺陷修复批次里顺手写，避免卡片内容失真。

## 9. 验收命令

```bash
cd backend && /usr/local/apache-maven-3.9.9/bin/mvn -o test
cd frontend && npm run build && npm test
python3 tools/index/gen_index.py
python3 tools/index/check_index.py
```

判定标准：后端 `Failures: 0, Errors: 0` 且 `BUILD SUCCESS`；前端构建通过、测试全绿；`check_index.py` 错误 0。

## 10. 红线

1. 第 2 项不得改变 AT77/78 的 VALIDATE 期望值 `50.04`。
2. 第 5 项只作用于 `manualSave=true`，不得拦取数、计算、汇总、Excel 回导。
3. 第 11 项如核对 SQL 有结果，必须停下报告，不得自动把存量 `>`/`|` 转成 `/`。
4. 第 8 项只删登记功能，不删 `SYS_MOCK_ORG_TRANSFER` 表、不动 `MockOrgAdapter` 的冲突检测。
5. 已交付 `V*.sql` 不修改，索引修正一律走 `V11`。
6. 任何一项在实现中发现与本文件口径冲突，先停下确认，不自行扩大改动范围。

## 11. 实施反问与补充结论（2026-12-10）

开发窗口在开工前提出 6 个口径未明示的问题，逐条结论如下（正文相关小节已同步改写，以正文为准）：

| # | 问题 | 结论 | 落点 |
|---|---|---|---|
| 1 | `approval` / `task-scope` 卡片不存在，新建还是收敛 | **不新建**，本次只改现有 7 张卡片；这两项的行为记录落在本 CR 与需求文档。实现时**禁止新增** `@feature approval` / `@feature task-scope` 锚点（`check_index.py:84` 会报错阻断提交） | 第 7 节 |
| 2 | 4.4 拦截放在哪一层 | **`saveBlockData` 落库收口**，覆盖人工保存、取数、计算、汇总、回导；只读与零变更放行。理由：`NO_BUSINESS` 状态下必须恒无数据，只拦人工入口挡不住其他四条路径 | 4.4 |
| 3 | 4.7 读取侧 JOIN 会不会让未绑定的资料一并消失 | **接受严格过滤**。实例只能由"绑定 + 有效 scope"创建，scope 只停用不删除，查询类资料也有绑定与 scope。另：正文原 JOIN 写法有误（实例表没有 `BINDING_GID`），已改为经 `OOS_PC_RPT_TASK_BINDING` 关联 | 4.7 第 1、2 条 |
| 4 | 4.7 的"已报/未报统计查询"不存在 | 确认**不存在**（`MATERIAL_SCOPE` 只出现在 `WriteGuardService` 与 `TaskBindingService`，无计数统计），该子条删除 | 4.7 第 6 条 |
| 5 | 4.10 期间校验基准 | 用 `TASK_PERIOD` 严格比较；**不采用**"两侧都是显式期间才比较"（服务端侧永远不显式，等于不校验） | 4.10 第 2 条 |
| 6 | 4.12 是否顺带修 `UK_RPT_TMPL_COMMON_CODE` | **不修**。它与另两条同类，但业务口径允许"公共模板与任务私有模板同码"，h2 无部分索引，改成全局唯一会拒绝合法组合。只补生产正确性依赖的两条，此条登记 | 第 6 节、第 8 节 |

## 12. 实施记录（2026-12-10）

实际开工 HEAD 为 `a228eb9 docs(cr-006): 记录六项反问确认结论与卡片收敛口径`（非第 0 节所述 `46ba44f`，代码无漂移），六批提交如下：

| 批次 | 内容 | 提交 |
|---|---|---|
| 1 | 4.2 纵向合计、4.4 NO_BUSINESS 互斥、4.5 单元格写保护、4.14 取数主键、4.15 CLEAR_FIELDS 空行 | `2e5919e` |
| 2 | 4.7 移除编报单位、4.8 删除组织调动登记 | `ca1960d` |
| 3 | 4.1 草稿限定补数据、4.9 配置包依赖、4.11 表头分隔符、4.12 复制与发布幂等、4.13 未声明标识符、`V11` | `6f045d2` |
| 4 | 4.10 Excel 回导收口 | `ae07c4b` |
| 5 | 4.6 三岗互斥比对范围 | `a0a8fdd` |
| 6 | 4.3 登记（不改代码）与本文件收口 | 本提交 |

### 4.3 异步作业未接线（只登记，不修）

核实结论：`AsyncJobService#createJob` / `#runAsync` 在 `backend/src/main/java` 内**没有任何调用方**（仅测试直接调用以验证任务状态流转），`report.async-threshold-rows` 配置项也未被任何 Java 代码读取；导入、取数、计算、汇总全部走同步路径。按拍板本次保持现状，接入异步调度需单独立项（涉及进度回写、失败重试、事务边界与前端轮询）。

### 4.11 核对 SQL 结果

开工前实跑第 4.11 节核对 SQL，结果为空集（`CHECK_RESULT_SIZE=0`），未转换任何存量 `>` / `|` 数据。

### 4.13 实现细化（不改变拍板口径）

运行时 `EXPR_TEXT` 求值会把**当前行全部字段编码**预注入表达式环境，因此发布检查的"已声明"集合为 `sources[].alias` **并集** 本块 `fieldCode`；否则 `amt * 2` 这类既有合法写法会被误拦。未声明变量判定与阻断行为不变。

### 12.1 交付后代码走查修复（2026-12-10）

对本轮六批提交做 Standards / Spec 双轴走查，修复三处实现缺陷，口径均按第 4 节既有拍板，不扩大范围：

| # | 问题 | 修复 | 验证 |
|---|---|---|---|
| 1 | 4.5 实体块写保护用 `Objects.equals` 比较「JDBC 物理列旧值（`BigDecimal`）」与「前端回传 JSON 值」，同一数值 `100.00` vs `100` 被误判为篡改，原样保存即抛 `FORBIDDEN`/`READONLY_CELL` | `enforceCellWriteProtection` 改用 `sameCellValue`（任一为数值时按 `BigDecimal.compareTo` 数值等价，兼容前端回传 `"100.00"` 这类数值文本；纯文本仍按 `toString().trim()` 比较）；`ENTITY` 分支不再误判 | 新增 `Cr006DataIntegrityTest#entityCellWriteProtectionDoesNotMisjudgeUnchangedNumericValue`：整数、两位小数文本原样回传通过，改值仍被拒 |
| 2 | 4.5 第 4 条要求人工保存忽略客户端回传状态，但公式目标分支保留 `"MANUAL_OVERRIDE".equals(inState) \|\|` 放行，客户端可绕过单元格 `allowManualOverride`（与其 Javadoc「具备权限**且**允许覆盖」自相矛盾） | 改为仅按 `allowManualOverride` / `formulaOverridable` 放行，仍校验 `OVERRIDE_FORMULA` 并强制写 `MANUAL_OVERRIDE` | 补齐用例：`valueStates=MANUAL_OVERRIDE` 篡改公式目标格仍 `FORBIDDEN` |
| 3 | 4.9 新增 `action=BLOCKED_MISSING_DEPENDENCY`，模板中心 `bundleActionLabel/Tag` 未映射，页面直接显示英文码且无警示色 | `TemplateCenterView.vue` 增加「依赖缺失已阻塞」/`warning` 映射 | `npm run build` + `npm test` 通过 |

同时补齐 AGENTS 4.1-3 锚点（`validateCopySource`、`sortTemplatesByDependency`、`collectPackageDependencies`、`normalizeKeyWriteValue`、`describeSourceKey`），修正 `readColumnIgnoreCase` 的注释/注解顺序与 `enforceCellWriteProtection` 的 Javadoc 错位。

走查保留项（不修）：4.5 明细/实体块 `target.itemKey` 指向具体记录的公式目标仍不可判（数据模型缺口，见第 8 节）；4.9 `issues` 仍为字符串数组，`MISSING_DEPENDENCY` 以文案前缀承载；`data-version` 卡片因 `TaskAndVersionService`/`TaskController` 被删方法触发过期警告（本 CR 第 7 节已约定不改该卡片）。

