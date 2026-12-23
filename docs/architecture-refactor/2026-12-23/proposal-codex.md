# 天然气管输定价成本监审报表系统 · 标准架构优化与代码重构方案

审计日期 2026-12-23　｜　MODEL_NAME `codex`　｜　代码基线 `75a21cf`　｜　状态为待评审提案

**建议先封住错误交付和并发写入的风险，再按业务用例迁移。** 上线前优先处理 CSV 错期与少行、演示身份隔离、一次性重建入口、保存与提报并发。保留单体、同库事务和现有技术栈。每次只切换一个用例的写入方，允许回退到旧实现，禁止双写。第 1 节是现状，第 2～7 节是拟议方案，所有新类、接口、门禁和指标均待实施。

## 1. 全量扫描摘要与现状架构诊断

### 1.1 范围、证据与复核口径

- 先查 `AGENTS.md`、`docs/README.md`、`docs/index/features/` 16 张卡片、`GLOSSARY.md`、`docs/adr/0001-entity-catalog.md`、`docs/01_系统架构与详细设计方案.md`、`docs/02_高斯数据库DDL说明与变更对照.md` 和 `docs/index/generated/` 全部七份索引。对照 `docs/quality-audit/2026-12-12/17-最终独立验收报告.md` 与 `docs/quality-audit/2026-12-15/全量代码走查与分波次修复方案.md`，按当前源码重判。HEAD 已含历史 FIX-W1-01～09，本文波次单独编号。
- 业务依据为 `docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md` 的 F09、A02、C09、G04、AT11 等条目以及 `docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv`。Q07 精度舍入、Q15 批量与性能、Q17 日志留存仍须业务决定。
- 路径简记：`J/` 为 `backend/src/main/java/com/pipeline/report/`，`M/` 为 `J/module/`，`F/` 为 `frontend/src/`，`R/` 为 `backend/src/main/resources/`，`T/` 为 `backend/src/test/java/com/pipeline/report/`。下文 Java 类名均指同名 `.java` 文件，业务包见下表；Vue 文件位于 `F/views/` 或 `F/components/`。行号以本次基线为准。
- 逐文件扫描全部主 Java、前端源文件及迁移目录，按索引回读关键方法、SQL、配置和测试。物理行采用 UTF-8 `splitlines()`，计注释、空行、样式；方法用 `tools/index/indexlib.py#parse_java` 识别，从去掉前置注解后声明行至配对右括号，首尾均计。SQL 统计按源码字面值，动态表名另追调用方。类型与依赖统计为静态信号。
- 实测只读命令 `python3 -B tools/index/gen_index.py --check` 通过，`python3 -B tools/index/check_index.py -v` 返回 16 张卡片、0 错误、5 条时效警告，见第 5 节。为遵守单文件限制，未执行会写入构建目录或数据库的测试、打包、启动和迁移。以下并发交错、驱动返回类型和耗时均需运行验证。

### 1.2 后端规模与耦合

`backend/pom.xml` 的 Java 17、Spring Boot 3.3.5、Spring JDBC、POI 5.3.0 保持不变。48 个主 Java 文件共 21,627 行，另有 39 个测试 Java 文件。索引与 `parse_endpoints()` 均识别 88 个端点。下表事务列数 `@Transactional` 标记，JDBC 列数 `jdbcTemplate.` 文本出现次数，均不代表运行次数。业务包依赖省略普遍存在的 common、adapter，含 Controller 和纯工具类引用。

|包|文件|行|事务|JDBC|直接导入的业务包 / 关键职责|
|---|---:|---:|---:|---:|---|
|根|1|13|0|0|ReportSystemApplication，已启用异步|
|adapter|6|596|0|4|依赖 common，组织、菜单、外部取数各一接口一 Mock|
|common|14|1,012|0|10|依赖 adapter，无 module 导入，已有业务 SQL|
|template|7|6,770|12|151|calc、job、task|
|fill|2|3,004|7|51|aggregate、approval、calc、fetch、job、query、task、template|
|calc|2|2,598|3|17|approval、fill、task、template|
|task|4|2,207|15|96|fetch、job、template|
|excel|3|2,180|4|6|fill、job、query、task、template|
|fetch|3|1,440|4|30|fill、job、task、template，另有 1 处 TransactionTemplate|
|approval|1|507|3|23|job、task|
|aggregate|1|494|1|6|approval、calc、fill、job、task、template|
|job|3|466|0|9|query，由 JobAndAuditController 引入|
|query|1|340|0|1|template，仅见读取及外部查询|
|合计|48|21,627|49|404|按源码目录归属|

**双向导入逐对核验**。下面 7 对是包级直接双向边，其中业务包之间 6 对。它们不能证明 Spring Bean 循环注入，也不等于所有可能的环路数量。

|包对|正向证据|反向证据|优先切口|
|---|---|---|---|
|common ↔ adapter|WriteGuardService:3–4|MenuAuthAdapter:3、MockMenuAuthAdapter:3–5|身份值移入 shared，守卫移出 common|
|fill ↔ aggregate|MaterialController:7|UnitAggregationService:8|汇总端点移至 aggregate|
|fill ↔ calc|MaterialController:9|CalcAndValidateService:6|计算端点移至 calc|
|fill ↔ fetch|MaterialController:10、MaterialFillService:8|FetchExecutionService:7|取数入口归 fetch，锁定路线由工作台查询组装|
|calc ↔ template|CalcAndValidateService:8|TemplateService:6|提取 FormulaExpressionEngine|
|task ↔ fetch|TaskAndVersionService:5|FetchExecutionService:9|期间算法归 engine，方案校验放进绑定用例|
|task ↔ template|TaskBindingService:7|TemplateRebuildService:8|将一次性重建移出在线业务|

**类文件与方法分别排序**。两侧排名互不对应，文件计同文件内嵌类型。右侧 `类#方法` 结合上表及左侧可直接定位。

|名次|类文件相对 M/|行|方法及起止行|行|
|---:|---|---:|---|---:|
|1|template/TemplateService.java|4,114|`ExcelService#previewImport` 901–1560|660|
|2|fill/MaterialFillService.java|2,627|`TemplateExcelImportService#previewExcel` 172–658|487|
|3|calc/CalcAndValidateService.java|2,086|`TemplateService#checkDraft` 1398–1823|426|
|4|excel/ExcelService.java|1,932|`FetchExecutionService#previewFetch` 79–492|414|
|5|task/TaskBindingService.java|1,330|`MaterialFillService#saveBlockData` 851–1149|299|
|6|template/TemplateExcelImportService.java|1,048|`ExcelService#renderMaterialSheet` 589–880|292|
|7|fetch/FetchExecutionService.java|779|`CalcAndValidateService#evalAst` 979–1264|286|
|8|template/EntityCatalogSyncService.java|681|`TemplateService#evaluateOrApplyBundle` 3464–3739|276|
|9|fetch/FetchProfileService.java|604|`MaterialFillService#listMaterials` 49–320|272|
|10|template/TemplateRebuildService.java|548|`TemplateService#convertSingleT1Block` 2040–2294|255|

**SQL 热点**。对 `FROM/JOIN/INTO/UPDATE` 后的 `OOS_PC_*`、`SYS_MOCK_*` 表名去重，写表另按 `INSERT INTO/UPDATE/DELETE FROM` 识别。TemplateRebuildService 涉及 21 表、显式写 12 表，MaterialFillService 17/5、TaskBindingService 17/6、TemplateService 15/10、TaskAndVersionService 13/8、FetchProfileService 11/2。最集中的 `OOS_PC_SOURCE_IND_REL_UNIT` 有 7 个类直接写，`OOS_PC_RPT_EXECUTION` 有 5 个。`TaskBindingService:669–676,766,889,936` 等拼接表名不在字面值统计内，已补入第 3 节。`FetchProfileService:423–451` 的跨版本反查连接绑定、模板版本、目录、版本扩展与方案，说明仅禁止跨包 import 无法保证数据边界。

### 1.3 前端规模与接口分布

`frontend/package.json` 采用 Vue 3、TypeScript、Element Plus、Pinia、Vite。`F/` 下共 31 个 .vue/.ts/.css 文件，剔除 3 个 .test.ts 后 28 个、14,686 行。全文 `\bany\b` 命中 511 次，含泛型和注释，不能当作语法树类型错误数。`api.(get|post|put|patch|delete|request)` 命中 107 处，含泛型和变量 URL，视图 96、`stores/session.ts` 11。调用点数与后端端点数口径不同。

|前五名单文件组件，相对 F/views/|行|any 词次|API 调用点|ref 或 reactive / computed 调用|核实职责|
|---|---:|---:|---:|---:|---|
|template/TemplateDesignerDialog.vue|3,877|163|10|39 / 34|2143–2202 版本装载与建草稿，3690–3733 保存、检查、发布|
|fill/MaterialWorkspaceView.vue|2,180|68|26|54 / 57|1064–1257 期间与多单位，1315–1376 落盘，1658–1905 取数、汇总、导入导出与历史|
|template/TemplateCenterView.vue|1,470|40|16|46 / 11|900–981 两种导入，1037–1070 列表及 T1，1175–1274 类型、草稿与版本|
|fill/DataCompileView.vue|826|30|8|21 / 13|492–593 查询、导出与冻结，614–683 批量办理和预览|
|task/BindingSettingView.vue|777|18|11|23 / 10|531–533 联查，619–705 开关、换版和范围|

另查 `approval/ApprovalCenterView.vue` 586 行，401–528 直接请求列表、审核、批审、整表预览和历史；`F/components/DynamicReportTable.vue` 269 行、`HeaderColumnNode.vue` 426 行，均无直接 API 调用。`F/utils/fetchMapping.ts:6–48`、`aggregatePreview.ts:2–27` 已有类型化函数基础，可沿用。

### 1.4 分级诊断清单

P0 阻断相关场景上线。P1 在对应模块迁移前补齐保护。P2 随触及范围修正。证据中“可能”表示静态推导，须用第 5 节的反例验证。

|编号|影响范围|已核实的精确证据|潜在后果及处理|
|---|---|---|---|
|P0-01|分份明细全量 CSV|工作台 :1094–1115 读取时带 periodKey，:1783–1814 单单位明细跨页重取仅带块与页码。MaterialController:64–74 → MaterialFillService:453–456 → PeriodResolver:101–121 缺省为末年|非末年查看时可能交付末年数据。固定一次导出快照，每页传同一期间并比对响应|
|P0-02|查询资料分页 CSV|`F/views/fill/QueryMaterialPanel.vue:226–236,316–333` 请求 `POST /api/v1/materials/{relUnitGid}/query?includeAllRows=true`，MaterialController:45–62 固定传 false，QueryReportService:275–295 分页时只装当前页|全量导出退回 full.rows 并提示成功，可能少行。先禁止不完整成功，复用只读投影做限量导出|
|P0-03|保存、提报、冻结|MaterialController:254–262,318–331 在审批事务外计算 hasData。ApprovalService:165–197,224–244 按轮次修订推进，实例状态只按主键更新。MaterialFillService:853–855,1353–1380 后段锁块状态并仅比较 DATA_REV；TaskAndVersionService:140–162 改冻结|保存先过守卫，提报或冻结先完成，原保存仍可能通过修订判断。统一锁序，锁后重验节点、冻结和有数事实，执行双会话测试|
|P0-04|非演示环境的身份与外部数据|`F/api/client.ts:9–12` 默认 admin，`J/common/WebConfig.java:84–106` 按 X-User 加载用户。`J/adapter/MockMenuAuthAdapter.java:12–21`、MockOrgAdapter:10–20、MockExternalFetchAdapter:12 普通组件；TaskAndVersionService:52 直连 SYS_MOCK_ORG|若沿用演示装配，客户端身份与模拟组织会进入真实流程。受信身份与适配器未就绪时禁止启动生产模式|
|P0-05|一次性重建与审计留存|TemplateController:85–89 仍映射 `POST /api/v1/templates/rebuild-entity-templates`，默认预演；TemplateRebuildService:65–108,493–507 有双菜单、草稿、空数据、引用、冻结版本等保护，:311–367 删除执行、审批、日志和绑定，:337–338 还循环数据表|具备授权时可在线触发大范围删除。检查后到删除前还有备份 I/O。移至受限维护入口，在线环境不注册执行路由，保留原保护和恢复演练|
|P1-01|公共层、元数据与模块边界|`J/common/WriteGuardService.java:73–96,199–231` 共读八张业务表，`SystemMetaController:61–93` 自行查资源，见 1.2 双向边|公共包变化牵动业务状态和组织。抽取上下文投影、资源查询和纯策略|
|P1-02|模板、复制、换版与重开|TemplateService:1260–1398,1879–1960,3464–3739 混合草稿、发布、配置包。TaskAndVersionService:319–418、TaskBindingService:633–724、MaterialFillService:1256–1312 直接改实例与审批轮次|易漏迁移、审计或资格失效。按第 3 节唯一写入方在同一事务协作|
|P1-03|导入、计算、汇总事务|ExcelService:899–943,1517–1533；CalcAndValidateService:60–181,389–412,581–610；UnitAggregationService:238–264,338–365|POI、跨期求值、组织查询和重算可能拉长连接占用或锁等待。先测时长，再以快照校验缩短边界|
|P1-04|单笔及批量取数、作业状态|MaterialController:199–218,347–363；`R/application.yml:20` 阈值 5000，代码直接比较常量。`DataCompileView.vue:635–665` 未传期间，批量传 null，FetchExecutionService:143 → PeriodResolver:110–117 分份要求显式期间|分份批取会被拒绝，批量大明细仍同步。工作台 :1666–1669 收到 ASYNC 立即重载，可能还看不到结果。统一决策与回执|
|P1-05|预览提交与重试|FetchExecutionService:465–469,499–527,574–595 使用 PRE_ 加执行号，提交参数 requestId 未参与去重；ExcelService:1591–1625,1643–1644 两类提交已完成分支均早于写守卫。AsyncJobService:32–82 分步更新作业|同一执行号已有防重复机制，重复创建预览仍可能形成两个执行号。回放需先核身份和可见范围；进程中断可能遗留 PENDING/RUNNING|
|P1-06|大整数主键与复制来源|`J/common/SnowflakeIdGenerator.java:11–16` 生成 19 位值；WebConfig:49–52 只定制 Long，TaskBindingService#previewRebind:444–447,520 的 frozenBlockers 和 MaterialFillService:555–562 的复制来源直接取 JDBC Map；`R/db/gaussdb/V2__alter_existing_tables.sql:24` 为 NUMERIC(19)|若驱动给出 BigDecimal，Long 序列化器不覆盖，前端解析后再转字符串已晚。按字段映射，见 3.2|
|P1-07|金额边界与显示|`J/common/JsonUtils.java:18–25,58–62,83–96` 普通 Map 与精确读取分开；TaskBindingService:753–768 迁移 DATA_JSON 走普通解析；TemplateService:4025–4032 规范化数字经 double；`F/utils/headerTree.ts:172–181`、工作台 :1011–1014 走 Number|原生 JSON 小数、配置比较及高精度显示或筛选可能失真。区分原值、展示和配置，禁止浮点结果回写|
|P1-08|双库与迁移|`R/db/{gaussdb,h2}/V2__alter_existing_tables.sql:79–81`、`V3__create_rpt_tables.sql:777–781,836–841`；GaussDbSchemaMigrator:46–67|三处唯一性保护不相同；脚本执行和记账分开，失败恢复需实测。见 3.5|
|P1-09|前端编辑与保存|DynamicReportTable:191–210 与 HeaderColumnNode:315–318 都先改 row.values 再发事件，工作台 :1211–1216,1255–1258,1315–1376 另用对象引用跟踪脏行|对象替换、粘贴、跨页与失败重试容易错配。让页面持有草稿，表格只发补丁|
|P1-10|控制器和弱类型契约|MaterialController:186–218,294–376 解析 Map、批量循环和调度；JobAndAuditController:61–89 直接查外部接口且开放模板查询 includeAllRows；`F/stores/session.ts:5–24,45–99` 混合会话和设计器资源|传输、规则与外部返回类型耦合，分页边界易分叉。分离请求 DTO、应用命令、投影和持久化行|
|P2-01|前端静态检查|`frontend/tsconfig.json` strict 为 false；`frontend/package.json` build 仅 vite build，test 只匹配 src/utils/*.test.ts|构建成功不足以证明页面类型或迁移后的测试被执行。按域建立检查基线|
|P2-02|机械索引可信度|`tools/index/indexlib.py:294–319,448–453` 仅识别字面 URL、追加索引；`docs/index/generated/db.md` 同时列出两版 UK_ACC_ENT_RECORD；`tools/index/check_index.py:148–164` 镜像差异默认警告|变量 URL、删除重建和部分索引谓词易被遗漏。按第 5 节补校验|

### 1.5 已有保护及事务边界核查

|链路|已满足的部分|剩余边界|
|---|---|---|
|外部取数|FetchExecutionService:193–234 先分页和检查完整性，:463–477 用 TransactionTemplate 批量暂存，:497–595 独立提交并校验上下文、暂存与状态|当前 Controller 路径没有将远程拉取包入提交事务。异步仅覆盖提交，来源拉取和预览仍同步|
|Excel|ExcelService:316 流式工作簿导出；:1579–1649 提交复核范围、过期、摘要和状态|:886–926 三个预检入口有事务，解析工作簿与暂存同处。:1670–1674,1717–1721 分块保存未透传最初修订，需在一次锁定后维护事务内修订|
|计算与校验|FormulaExpressionEngine:1–30 已是纯 Java、BigDecimal；CalcAndValidateService:72–103 检测跨期依赖并排序|:144–181 求值及写入同事务，:391–412 校验遍历全部期间，:581–610 锁后合并校验字段，仍应比对计算所用修订|
|汇总|UnitAggregationService:238–265 重新预检，全部不可用时抛错保留原表，:338–365 锁后合并并联动重算|:135–176 组织与来源资格读取在执行事务内。先保留汇总与重算共同回滚，禁止拆成两次可见提交|
|审批与并发|ApprovalService:73–127 按本轮管理复核或法人审核通过凭据核对绑定、数据修订和业务状态；:297–307 复核人排除本轮全部提报和审核人，填报与审核可兼任；:320–355,448–453 有轮次条件更新|行修订存在可选分支，见 MaterialFillService:995–1004,1104–1118,1745–1751。删除按实例、块、期、行键，见 :1023,1594。保留实例级兜底并明确客户端必传条件|
|分层与金额|ExcelController:24–51 已用 MergedExportRequest 和二进制响应；DecimalUtils:10–30 有精确解析与规范化，ExcelService:1754–1770 超 15 位有效数字写文本|未见 JPA Entity 混用。主要问题是 Map 兼任多种模型。MockExternalFetchAdapter:157–179 的 double 为演示数据，POI 格式转换也不能据此判定核心金额计算使用浮点|

## 2. 目标标准架构蓝图

### 2.1 后端包结构

维持 `backend/pom.xml` 单工程，按业务能力组织代码。下图列出完整目标边界，目录按实际职责创建。迁移中旧类可作为短期委托入口，每个用例只保留一个活动实现。

```text
backend/src/main/java/com/pipeline/report/
├── ReportSystemApplication.java
├── bootstrap/                  Spring 装配、Web 拦截器、线程池、迁移器
├── shared/
│   ├── api/                    ApiResponse、ValidationIssue、异常映射
│   ├── error/                  BizException、错误码
│   ├── identity/               Actor、用户上下文的最小值类型
│   ├── value/                  标识、DecimalUtils、修订值
│   └── jdbc/                   批量参数、JSON 与时间的 JDBC 编解码
├── adapter/
│   ├── port/                   OrgAdapter、MenuAuthAdapter、ExternalFetchAdapter
│   ├── mock/                   演示实现及其三张表
│   └── real/                   经联调的外部实现，按实际接入创建
├── engine/
│   ├── formula/                表达式、AST 求值、依赖排序
│   ├── period/                 已给定任务期间下的规范化与键生成
│   ├── grid/                   表头、单元格策略、字段值规范化
│   └── aggregate/              输入行的汇总与重算计划
├── kernel/
│   ├── material/               实例、修订、块状态、冻结、守卫与上下文读取
│   ├── approval/               轮次、动作、凭据及节点流转
│   └── execution/              执行、暂存、来源、提交条件更新
└── module/
    ├── template/               模板定义、实体目录、发布、T1、配置包
    ├── task/                   任务、范围、绑定、换版、数据版本
    ├── fill/                   维度、JSON 明细、实体行及手填规则
    ├── fetch/                  方案路由、取数预检及提交
    ├── calc/                   取快照、计算校验与溯源
    ├── excel/                  POI 输入输出与导入用例
    ├── approval/               提报、审核、撤回与重开用例
    ├── aggregate/              选源、资格复核、汇总与联动重算
    ├── query/                  只读资料、工作台及跨域列表投影
    └── job/                    调度、进度、恢复和审计
```

单域约定，以 `module/fill/` 为例。kernel 内有存储的三个包也按 api、domain、infra 隔离，均无 HTTP 入口。

```text
api/          BlockDataFacade、BlockSnapshot、BlockChangeSet     跨域公开契约
web/          BlockController、SaveBlockRequest、SaveBlockResponse
application/  SaveBlockUseCase、SaveMultiOrgUseCase              组织调用和确定事务
domain/       CellWritePolicy、RowChange、ChangeOrigin           纯规则
infra/jdbc/   DimensionRows、JsonDetailRows、EntityRows         SQL 与结果映射
```

Controller 校验传输格式、转换身份和命令；应用服务调用本域具体 JDBC 类及其他域公开契约；领域类不读取用户上下文。只有跨域、外部替换或确有多实现时定义接口。`query` 的工作台投影从 `MaterialFillService#listMaterials/getMaterialDetail` 拆出，固定查询规则和授权范围，避免原服务改名后继续全包依赖。

### 2.2 允许依赖矩阵

下表为编译期白名单。域间箭头限定到对方 `api`，内部 web → application → domain，application 可用本域 infra，infra 只接受本域模型及下层值类型。业务域均可按需引用 shared、engine、adapter.port 和 kernel.api；表内只列额外业务依赖。外层薄用例可组合多个域，但不得引入反向边。

|调用方|允许|禁止或迁出|
|---|---|---|
|shared|JDK 与对应技术库，纯值子包不使用 Spring|领域表、adapter、engine、kernel、module|
|adapter.port / mock / real|port 用 shared 值类型，实现用 port、shared 和外部 SDK|业务 Service、业务表，Mock 表仅 mock 可读|
|engine|JDK、shared.value/error、显式传入的不可变数据|Spring、JDBC、POI、用户上下文、远端回调|
|kernel.material / approval / execution|shared、engine、adapter.port，approval 可调用 material.api，execution 只记录执行事实|module、其他内核内部类。material 只读审批上下文投影，不反调 approval|
|job、template、fill|job 无业务依赖；template → job；fill → template、job|job 不导入 query 或 fetch，fill 不反查 fetch、task 或审批用例|
|fetch|template、fill、job|直读 task 内部服务；锁定路由输入由受限投影提供|
|task|template、fill、fetch、job|直写审批、实例、业务行或执行记录|
|calc、approval|template、fill、job，资格由 kernel.approval 提供|互调 Service、直接持有对方仓储|
|aggregate|template、fill、calc、job|复制明细、直接修改实例或审批表|
|query|template、fill、fetch、task 的只读接口和授权只读 SQL 投影|任何业务 DML、触发提交、返回内部 JDBC 行|
|excel|template、fill、query、job|其他域依赖 POI 类、导入绕开正常守卫|
|bootstrap|注册所有实现，装配作业处理器和只读上下文查询|业务分支或业务 SQL|

**解环顺序**。先移动公式与期间纯函数；再将 `MaterialController` 按 URL 所属用例拆开，路径暂留，`JobAndAuditController` 中两条查询路由移到 query。期间的任务数据由上下文投影读取。`FetchProfileService:423–451` 的版本兼容检查由 task 装配所需模板和方案事实，fetch 仅判定路线。少数需要同库联查的守卫和查询投影登记表、列、权限与消费者，禁止以“只读”之名绕过单位范围。跨域同库事务无需事件总线。

### 2.3 前端组织

```text
frontend/src/
├── main.ts、App.vue、router/、styles/
├── shared/
│   ├── http/                  client.ts、request.ts、download.ts、ApiError.ts
│   ├── types/                 Gid、DecimalText、Page、Revision
│   ├── ui/                    确认框、状态展示
│   └── report-grid/           ReportGrid.vue、HeaderColumnNode.vue、CellEditor.vue
│       ├── model/             列树、单元格策略、补丁、键盘导航、粘贴
│       └── types/             GridRow、Column、CellPatch、IssueLocation
├── stores/                    session.ts，身份、任务、版本、可管理单位和离开保护
└── modules/
    ├── template/              api/、types/、composables/、components/、views/
    ├── task/                  同结构，含版本与报送设置
    ├── fill/                  同结构，含编制列表与工作台
    ├── fetch/                 方案与取数
    ├── approval/              审核、复核、历史
    ├── query/                 只读查询
    └── job/                   作业查询与审计
```

路由保持 `F/router/index.ts` 已注册的入口，先迁移内部实现。计算、导入和汇总在工作台内先作为 composable，产生第二个独立调用方再提域。视图只组合组件与用例，域 api 负责路径、DTO 和响应转换，跨域仅导入公开类型、组件和用例。`stores/session.ts` 中设计器元数据、模板计数移入模板域，保留共享会话选择与离开确认。单元格草稿、预检号、轮询句柄和弹窗归页面，禁止全部塞入 Pinia。

## 3. 核心契约、数据表归属与架构红线

### 3.1 37 张核心表的唯一归属

按 `R/db/gaussdb/` 的 V1 十张、V3 二十三张、V5 两张、V9 两张计。`V12__fetch_rule_routing.sql:14–24` 创建后删除的 TMP_V12_DEFAULT_PLAN 不计入。**Owner 是目标逻辑写入责任**。只有该域的 JDBC 写入类可执行 DML，发起用例通过公开接口加入原事务。读取列为跨域方式，Q 表示 `module/query` 的已授权投影，K 表示守卫专用只读投影。无需给每张表建数据库视图。

“跨”指当前 SQL 位于目标写入域之外，含获准的业务操作迁移，不能据此认定用户越权。“迁”指原职责整体移入新内核。“动态”仅在该表被实体目录及块选中时成立。静态证据列中数字均为源码行号，固定表 DDL 版本列可直接回查。

|序|表名|版本|唯一 Owner / 允许写入类|跨域读取|当前写入证据与边界|
|---:|---|---|---|---|---|
|1|OOS_PC_ACCOUNT_ENTITY_REL|V1|fill / EntityRows|BlockDataFacade|跨·动态 E，目录第 8 行|
|2|OOS_PC_AUDIT_DATA_VERSION|V1|task / DataVersions|VersionFacade、Q|TaskAndVersionService:297|
|3|OOS_PC_AUDIT_SPEC_CERTS|V1|fill / EntityRows|BlockDataFacade|跨·动态 E，目录第 826 行|
|4|OOS_PC_AUDIT_TASKS|V1|task / 当前应用只读，主数据由上游维护|TaskFacade、K|WriteGuardService:202 读取，未见主 Java 直接写|
|5|OOS_PC_AUDIT_TASK_SCOPE|V1|task / TaskScopes|TaskFacade、K|TaskAndVersionService:82,89|
|6|OOS_PC_RPT_APPROVAL_ACTION|V3|kernel.approval / ApprovalActions|QualificationFacade、Q|迁 ApprovalService:235,330,362,457；跨 MaterialFillService:1289、重建:333,347|
|7|OOS_PC_RPT_APPROVAL_ROUND|V3|kernel.approval / ApprovalRounds|QualificationFacade、K|迁 ApprovalService:225,320,354,373,448；跨 MaterialFillService:1275,1301、版本:360、绑定:692,702,1271、重建:335|
|8|OOS_PC_RPT_ASYNC_JOB|V3|job / Jobs|JobFacade|AsyncJobService:37,61,66,79；跨 重建:329|
|9|OOS_PC_RPT_BOUND_FIELD|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:1039,2872|
|10|OOS_PC_RPT_CHANGE_LOG|V3|job / AuditEvents，仅业务追加|AuditFacade|AuditLogService:37；跨 重建:341,360 删除|
|11|OOS_PC_RPT_CUSTOM_TYPE|V5|template / CustomTypes|CatalogFacade|EntityCatalogSyncService:472–487、TemplateService:340,389,403|
|12|OOS_PC_RPT_DIM_DATA|V3|fill / DimensionRows|BlockDataFacade|MaterialFillService:962,995,1001,2219；跨 版本:381、绑定:669,766,924–936、重建:42–43,338|
|13|OOS_PC_RPT_DIM_FIELD|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:1037,2855|
|14|OOS_PC_RPT_DIM_ITEM|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:460,463,1036,2898|
|15|OOS_PC_RPT_DTL_DATA|V3|fill / JsonDetailRows|BlockDataFacade|MaterialFillService:1023,1109,1114,1182；跨 版本:397、绑定:671,766,926–936、重建:42–43,338|
|16|OOS_PC_RPT_DTL_FIELD|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:1038,2863|
|17|OOS_PC_RPT_EXECUTION|V3|kernel.execution / Executions|ExecutionFacade、Q|迁 FetchExecutionService:465,574、ExcelService:1517,1643；跨 UnitAggregationService:313、版本:433、重建:331|
|18|OOS_PC_RPT_EXEC_SOURCE|V3|kernel.execution / ExecutionSources|ExecutionFacade|迁 UnitAggregationService:322,330；跨 重建:326|
|19|OOS_PC_RPT_EXEC_STAGE|V3|kernel.execution / ExecutionStages|ExecutionFacade，按执行号受限读取|迁 ExcelService:1529、FetchExecutionService:473；跨 重建:324|
|20|OOS_PC_RPT_FETCH_PLAN|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:1034,2967，随模板版本发布|
|21|OOS_PC_RPT_FETCH_PROFILE|V9|fetch / FetchProfiles|RouteFacade|FetchProfileService:248,290,319|
|22|OOS_PC_RPT_FETCH_PROFILE_ITEM|V9|fetch / FetchProfiles|RouteFacade|FetchProfileService:318,332,367|
|23|OOS_PC_RPT_MATERIAL_SCOPE|V3|task / MaterialScopes|BindingFacade、K|绑定:1185,1204,1209；跨 重建:353,410|
|24|OOS_PC_RPT_MIGRATION|V3|task / Migrations|BindingFacade|绑定:503,724；跨 重建:351|
|25|OOS_PC_RPT_RESOURCE|V3|template / CatalogResources|CatalogFacade|EntityCatalogSyncService:404,439,450,496；SystemMetaController:63,93 为读取|
|26|OOS_PC_RPT_RULE|V3|template / TemplateDefinitions|TemplateFacade|TemplateService:1035,2914；calc 只消费已发布定义|
|27|OOS_PC_RPT_TASK_BINDING|V3|task / Bindings|BindingFacade、K|绑定:60,242,300,306,370,593,720；跨 重建:355,404|
|28|OOS_PC_RPT_TEMPLATE|V3|template / Templates|TemplateFacade、Q|TemplateService:589,632,702,814,1292,1945|
|29|OOS_PC_RPT_TMPL_BLOCK|V3|template / TemplateDefinitions|TemplateFacade、K|TemplateService:484,620,1040,1368,2440|
|30|OOS_PC_RPT_TMPL_VERSION|V3|template / TemplateVersions|TemplateFacade|TemplateService:593,716,813,1137,1283,1298,1924,3103|
|31|OOS_PC_RPT_VERSION_EXT|V3|task / DataVersions|VersionFacade、K|版本:150,155,226,231,312,418|
|32|OOS_PC_SOURCE_INDEX|V1|task / MaterialCatalog|BindingFacade、Q|绑定:54,195,340；跨 重建:362,398|
|33|OOS_PC_SOURCE_IND_REL_UNIT|V1|kernel.material / MaterialInstances|MaterialFacade、K、Q|迁 MaterialFillService:826,1205,1234,1242,1309,1373,1417；跨 ApprovalService:242,338,380,464、CalcAndValidateService:217,608、UnitAggregationService:355、版本:162,347,366、绑定:633,710,1262,1277、重建:343|
|34|OOS_PC_SPEC_ASSET_CARD|V1|fill / EntityRows|BlockDataFacade|跨·动态 E，目录第 148 行|
|35|SYS_MOCK_ORG|V1|adapter.mock / 演示种子|OrgAdapter|MockOrgAdapter:20,37；TaskAndVersionService:52 跨域读|
|36|SYS_MOCK_ORG_TRANSFER|V5|adapter.mock / 演示种子|OrgAdapter，按需提供|未见主 Java 直接 DML，不假设组织转移已接入|
|37|SYS_MOCK_USER|V1|adapter.mock / 演示种子|MenuAuthAdapter|MockMenuAuthAdapter:21,41 只读|

表中“版本”指 TaskAndVersionService，“绑定”指 TaskBindingService，“重建”指 TemplateRebuildService。**动态 E** 依据 `R/entity-catalogs.json`，MaterialFillService:1582–1595,1703,1749 动态删增改；跨域来自版本:445–470 动态复制、绑定:676,782–784,889,928–936 迁移及删块、重建:52–58,337–338 遍历删除。表名和列名需经过物理元数据核验，值用参数绑定，禁止从请求拼标识符。

**另列两表**。`database/ddl/V16__audit_adj_certs_entity_table.sql:4,202–203` 的 OOS_PC_AUDIT_ADJ_CERTS 归 fill / EntityRows，目录第 993 行，同 E；DBA 负责 DDL，读取走 BlockDataFacade。`J/common/GaussDbSchemaMigrator.java:31–38,66` 创建和登记 OOS_PC_RPT_SCHEMA_HISTORY，归 bootstrap，仅迁移器写、运维只读。两者均不挤占 37 表口径。

### 3.2 HTTP、错误码和精度

**固定接口外壳**。沿用 `J/common/ApiResponse.java` 的 code、message、data、context、issues、retryable，成功为 OK，可选空字段省略。`GlobalExceptionHandler:12–32` 当前按字符串分派，未列出的业务异常默认 400；`F/api/client.ts:15–42` 成功解包，Blob 错误另行解析。新增有类型的 `request<T>` 返回 T，`download` 保留文件名、状态及二进制，错误统一还原 ApiError。保留 `ExcelController:24–51` 的二进制成功响应，不能用 JSON 包一层文件。

|建议内部号段|用途及既有对外 code 示例|HTTP 与调用方处理|
|---|---|---|
|1000–1999|认证与授权，UNAUTHORIZED、FORBIDDEN、PROXY_FILL_FORBIDDEN|401/403，重新确认身份或权限|
|2000–2999|参数、对象、规则，VALIDATION_ERROR、NOT_FOUND、PERIOD_REQUIRED|400/404，定位到字段、块和期间|
|3000–3999|并发、冻结、节点，REV_CONFLICT、BINDING_CHANGED、FROZEN、NODE_READONLY、IDEMPOTENT_CONFLICT|409，保留本地草稿，用户对比后重试|
|4000–4999|模板、计算和审批规则，按现有 code 登记|现有 400/409 按码冻结，issues 提供定位|
|5000–5999|执行、外部接口、文件，FETCH_INCOMPLETE、PREVIEW_EXPIRED|保留已发布映射，新网关故障再区分 502/504|
|9000–9999|未预期错误，INTERNAL_ERROR|500，返回跟踪标识，详细异常仅服务端记录|

号段只用于内部错误目录和查重，每一现有码只登记一次。未经契约变更不将字符串换成数值。明确 JSON 解析与参数校验失败为 400，权限、冻结和修订冲突不得由通用拦截器自动重放。

- **主键**。DTO 中 GID、来源 GID、外部编码与 recordKey 均为字符串，修订、数量和页码仍为整数。RowMapper 对 NUMERIC(19) 使用精确整数转换并校验 Java long 范围，超界明确拒绝。不能对任意 BigDecimal 套 Long 序列化。前端 `type Gid = string`，从路由、请求到 Map 键全程保留文本。
- **金额**。金额原值用十进制字符串或 null，领域计算用 BigDecimal，经过 DecimalUtils 规范化，动态 JSON 按字段类型精确解析。禁止嵌套 Map 中先转 Double 再转回。空、零、空字符串、固定文字分开处理。保存、计算、显示精度各自配置，Q07 未确认的舍入策略不重定。前端按字符串分段格式化，范围筛选精确比较或交给后端，保持 Excel 超 15 位文本回导。
- **往返样例**。`{"relUnitGid":"1000000000000000001","dataRev":7,"bindingRev":3,"values":{"amount":"1234567890123456.78","missing":null,"zero":"0"}}`。覆盖冻结阻断列表、复制来源、作业结果、嵌套行、预览和导出。比较真实 HTTP JSON 的节点类型和 JS 解析后原文，不能仅断言 Java Map。

### 3.3 写入守卫、资格和事务

将 `WriteGuardService` 的原接口暂作委托。`MaterialContextReader` 以实例号一次装入任务、范围、绑定、模板类型、冻结及轮次事实，`WritePolicy` 根据操作类型返回允许或稳定错误码。适配器先取可信身份及组织范围；写入事务内核对其有效性及本地条件。`requireReadable` 只解决查看范围，冻结、重开和任务配置各有专用条件。显式 `ChangeOrigin` 区分手填、取数、导入、计算、汇总、迁移，保留 F09、AT80 的代填差异，不能开放客户端自选来源。

|动作|锁定后必须成立|同一事务的结果|
|---|---|---|
|手填、导入、取数|任务有效、范围已下发未锁、资料范围启用、绑定一致、非查询、可写节点、冻结例外成立、代填允许、期间合法|仅规范值实际变化时更新行修订及实例修订，校验过期，原资格按快照失效，追加审计|
|提报|先鉴权并识别同请求回放，再查 DRAFT、MGMT_FILL 或 LEGAL_FILL；有数或 NO_BUSINESS，无不完整汇总；开启强校验时全部有效块与期间通过且修订相同|按现有口径选管理或法人审核节点，写动作、轮次和实例，回放不增加 UPLOAD_NUM|
|审核、复核|复核人不得出现在本轮所有提报人或通过审核人中；校验目标轮次、当前节点与 ROUND_REV|管理审核 → 管理复核 → 法人填报，法人审核 → 法人复核 → 办结。退回作废旧轮并开新轮|
|撤回、冻结、重开|撤回限待管理或法人审核且下一节点未办；单表解冻与办结重开分开；重开须原因|未改数撤回按原凭据重算资格；冻结覆盖只影响可写性，办结重开作废旧轮并回草稿|
|换版、复制、汇总|换版遇冻结阻断；复制不继承资格；汇总按当天组织及来源资格，禁混选上下级、禁明细物理归集|换版保留兼容值并重置审批；来源全不可用保留原数据，部分可用经确认存不完整草稿，后续下级改数只标上级待更新|

资格统一交 `QualificationPolicy`。根据当前轮有效性、有效期间完整性、最近一次管理复核或法人审核通过快照核验模板版本、绑定修订、DATA_REV 和业务状态；不得仅看 processNode。沿用 `ApprovalService:73–127,394–464`、`MaterialFillService:1386–1419` 的资格和 AT64 语义。是否清理历史期间状态按现行需求和 CR 核定，禁止将旧状态直接物理抹除。

**并发协议**。准备阶段取修订快照；提交阶段用同一事务中的统一顺序访问必要记录。对相互竞争的操作，范围或版本、绑定 → 按实例号升序的实例 → 当前轮 → 执行记录 → 按块、期间、行键排序的业务行。对低频配置变更使用共享的版本校验或必要行锁，避免每笔保存独占任务级锁。父级标记涉及的实例也纳入排序，锁后重算受影响集，集合变化则中止重试。所有写路径共同遵守协议才有效。

- 手动覆盖请求必须带 expectedDataRev、expectedBindingRev，现有行按批准的粒度校验 expectedRowRev。删除继续用实例修订兜底，若启用行粒度则连删除行也带修订。内部生成操作绑定服务端快照。Q15 决定前维持实例冲突优先，禁止只移除实例比较。
- 锁后重读守卫、业务数据存在性及来源资格，比较快照与当前数据、绑定、轮次和冻结。条件更新影响行数不为 1 即抛 BizException 并整体回滚。多块提交维护事务内最新修订，不能用初始修订逐块误拒自己的写入。
- 单实例改数、审计、执行状态同提交。多单位保存保留 `MaterialFillService:616–705` 整批校验后一次落库。批量提报/审核按 `ApprovalSeamTest:218` 逐资料隔离；批量取数逐项回执，Q15 定案前不扩大事务。事务置于独立 Spring Bean 公共方法或 TransactionTemplate，禁止依赖同类自调用开启新事务。

### 3.4 同步和异步共用一次提交

现状 `MaterialController:208–216` 两支都调用 `commitFetch`。应统一的是**入口决策、提交前复核和回执**。`WebConfig:55–67` 已有 4/8 线程、容量 100 的有界池，`AsyncJobService:44–83` 已传用户快照并 finally 清理，继续使用。

```java
// 目标契约，位于 module/job/api。只先接 FETCH_COMMIT。
record JobCommand(String type, String execGid, String requestId, String actorId) {}
record JobReceipt(String status, String execGid, String jobGid) {}
interface JobHandler {
    String type();
    JobReceipt execute(JobCommand command);
}
interface JobDispatcher {
    JobReceipt dispatch(JobCommand command, int sourceRows, boolean directDetail);
}
```

1. `FetchUseCase.prepare` 在事务外拉取并校验完整性，短事务写 EXECUTION、EXEC_STAGE。单笔与批量都显式传期间。普通维度保留预览确认，批量按原用户确认语义逐项执行。使用服务端来源行数和 `report.async-threshold-rows`；只对直接提交的明细应用严格大于，5000 同步，5001 异步。Q15 未决定前不扩大范围。
2. 同步直接调注册的 `FetchCommitHandler`。异步持久化可恢复命令，创建 PENDING，事务提交后派发。处理器由 bootstrap 注册，job 不引用 fetch 实现。线程只持久化必要标识，重新核验操作者权限，finally 清理上下文；去掉工作线程才读取调用者的无快照重载。
3. 两支进入同一 `FetchCommitTx`。先确认调用者可见、执行种类和所属实例，再处理已提交回放；新提交复查期别、修订、状态、过期时间与暂存完整性。保留 `EXEC_STATE='PREVIEWED'` 条件更新、填报保存和审计同事务。请求键绑定规范化参数，同键不同参数冲突；核对 `R/db/gaussdb/V3__create_rpt_tables.sql:842–851` 已有唯一键，先利用现有列，新增约束前查重复。
4. 作业按条件从 PENDING 认领 RUNNING，只有最终落库才 COMPLETED。队列拒绝、超时或重启时先对照执行记录，已提交则补记成功，未提交且仍有效才允许受控重试。失败信息脱敏，不能把已提交的数据再次追加。`GET /api/v1/jobs/{jobGid}` 保留菜单和单位范围校验，页面在终态后刷新，离开即停轮询。进度和审计、执行事实各自存储。

### 3.5 外部适配与三处迁移治理

- 保留三接口。`R/application.yml:7–26` 默认 local；`R/application-local.yml` 启用 H2、Flyway 与演示回退；`R/application-gaussdb.yml:3–8` 使用 PostgreSQL JDBC 和 stringtype=unspecified。`docker-compose.yml:24–42` 当前是高斯演示装配，切数据库不会获得真实身份。建议显式组合数据库与用途 profile，演示高斯使用 `gaussdb,demo`，生产只允许真实适配器，缺实现或装配多个时启动失败。真实身份取经确认的可信主体，外部输入不得直接选择用户，禁演示回退、枚举账号和 Mock 种子。TaskAndVersionService:52 改为批量查组织再按 compId 合并。
- 现有高斯应用目录与 `database/gaussdb/` 均为 V1～V15、V17 共 16 个 V*.sql，文件名和字节逐一相等。H2 共 18 个，同名 16 个中 13 个内容不同。V8、V12、V13 字节相同。H2 多出的 V16、V18 对应 `database/ddl/`，由 ADR 0001 和 `tools/index/check_exceptions.json` 明确豁免。37 张共有表解析出的列名集合一致，不能据此推定类型和约束完全一致。
- `V3__create_rpt_tables.sql:44` 的 MANIFEST_JSON 在高斯为 JSONB、H2 为 CLOB，`V17__register_basic_indicators_audit_contract.sql:10–20` 高斯含 jsonb 转换。`V11__align_unique_indexes.sql` 在高斯保留发布、任务模板两条带谓词唯一索引，H2 以普通列组合唯一模拟，须用 NULL 和非目标状态样本验证。`V13__task_period_type_and_split.sql:84–99` 已将明细及三张实体行键纳入 PERIOD_KEY，不把旧索引当作仍有效。
- **必须补测三条唯一性差异**。高斯 `UK_REL_UNIT_NEW_LINK` 限非空数据版本，同任务、版本、资料、单位不得重复；`UK_RPT_TMPL_COMMON_CODE` 限公共模板同码；`UK_RPT_ROUND_OPEN` 限每实例一个 OPEN 轮。H2 三者仅为普通索引。先在高斯以相同业务键做正反例，再按需要新增 H2 等价约束或在共享集成测试中验证，禁止把部分唯一直接改成全表唯一。
- 高斯应用目录作为常规迁移唯一编辑源，脚本复制生成交付镜像，H2 维护同版本显式适配。DBA 表由 `database/ddl/` 单独负责。四目录合查目前上限 V18，下次候选号 V19，落地前复查。保留已交付版本，未冻结 Schema 的调整走增量脚本，空库可重放。正式基线须由 DBA 审核 V1 存量与 V4 演示种子的处理，不得照搬演示初始化。
- 将 JSON 绑定、时间、元数据及标识符大小写放入小型 JDBC 辅助类，沿用 EntityCatalogSyncService:504 起的物理探测，禁止 Service 散布产品判断。GaussDbSchemaMigrator:46–67 现按版本查重，脚本连接与写历史分离。优先确保部署期单执行者、部署前校验脚本清单及摘要；如目标库支持相应事务语义，同连接执行与记账。否则设计明确的失败核验与人工恢复步骤，禁盲目重跑。

## 4. 关键核心模块重构拆解样板（类与文件级）

选择按物理行规模最大的 template、fill 和直接承担报表交付的工作台。类名表示目标文件，建议一条用例一批迁移。Excel 的最长方法与计算引擎单列落点，避免只把大类换成一个同样复杂的协调类。

### 4.1 template：从草稿校验到发布

**原状**。TemplateService 4,114 行，占模板域约六成。`checkDraft` 426 行，`extractRuleDeps:3159`、`hasCycle:3208` 和 `hasExternalTemplateCycle:1852` 分别处理规则与外部模板；`publishDraft:1879–1949` 还包含幂等、阻断、路由兼容、快照和条件更新。TemplateExcelImportService 1,048 行，预览 487 行，:663–665 创建阶段有事务。TemplateRebuildService 548 行兼具备份、删除、重导与恢复。

|新文件，位于 M/template/ 下|从哪里提取|职责及事务|
|---|---|---|
|web/TemplateVersionController.java、SaveDraftRequest.java|TemplateController 的 draft、check、publish|保留 URL，校验版本号、修订和请求号，映射 DTO，无事务|
|application/LoadDefinition.java、infra/jdbc/TemplateDefinitions.java|getVersionDetail:1149、写子表:2855–2967|返回不可变 TemplateDefinition，集中组装块、字段、项目、规则及计划|
|domain/DraftValidator.java、RuleReferenceValidator.java、FetchPlanValidator.java|checkDraft:1398–1823|接收已装配事实，返回同一 ValidationIssue 列表，统一字段、单元格、映射和依赖定位|
|J/engine/formula/DependencyGraph.java、FormulaExpressionEngine.java|extractRuleDeps、hasCycle、原 calc/FormulaExpressionEngine|图算法共享；模板节点与运行期“块 × 期间”由各自工厂构造，不混合语义|
|application/SaveDraftTx.java、PublishTemplateTx.java、infra/jdbc/TemplateVersions.java|saveDraft:1260–1396、publishDraft:1879 起|分别承担短写事务，保留 DRAFT_REV、草稿状态、发布请求键和审计|
|application/BundlePlanner.java、ImportBundleTx.java、T1BlockMapper.java|evaluateOrApplyBundle:3464–3739、convertSingleT1Block:2040–2294|预演和执行共用同一解析计划，预演无写入，执行复核引用并整包回滚|
|application/TemplateWorkbookReader.java、CreateTemplatesTx.java|TemplateExcelImportService:172–658,663 起|事务外解析文件并报告行列，事务内复核并创建|
|application/CatalogSync.java、infra/jdbc/CatalogResources.java|EntityCatalogSyncService:65–137,404–496|保留缺表跳过报告，单目录的资源和类型更新同事务，禁止在启动同步中建物理表|

**发布调用链**。`POST /api/v1/templates/versions/{tmplVersionGid}/publish` → TemplateVersionController → LoadDefinition → DraftValidator → PublishTemplateTx。先确认发布权限与同请求回放；事务内重读 DRAFT_REV、依赖版本、路由事实，发生变化就拒绝或重验。按草稿状态与原修订条件更新版本，同时更新主档指针与审计。阻断、并发失败或审计失败均回滚。`/check` 共用校验器，不能拿上一次检查通过代替提交复核。

**切换顺序**。先用现有 `T/TemplateValidateSeamTest.java`、`Cr006TemplateGovernanceTest.java` 锁定校验输出和发布状态；补同请求重放、规则引用变化、配置包成环、预览零写。再让旧服务委托新校验器，逐次迁移保存与发布。重建移出在线依赖，离线维护仍走既有守卫，保留 `Cr012RebuildTest`、`Cr012RebuildRollbackTest` 验证失败回滚。删除日志的政策由 Q17 单独决策。

### 4.2 fill：将可写判定、行处理和整表状态分开

**原状**。MaterialController 377 行同时负责报表、审批、汇总、取数及批量。MaterialFillService 2,627 行横跨 `listMaterials:49–320`、`getMaterialDetail:425–567`、多单位保存、三种存储、`reopenCompleted:1256`、`bumpInstanceRevisionAndNotifyParents:1353` 及单元格规则。`saveBlockData:839–855` 已让手填与生成写入共用底层方法，应保留这一点。

|新文件|原入口与职责|事务落点|
|---|---|---|
|M/query/application/WorkspaceQuery.java、infra/jdbc/MaterialListProjection.java|listMaterials、getMaterialDetail 的跨域展示，批量取范围、版本、资格、路由|只读并投影 DTO，不逐行调用多个 Facade|
|M/fill/web/BlockController.java、SaveBlockRequest.java|`PATCH /api/v1/materials/{relUnitGid}/blocks/{blockKey}` 与多单位入口|只接收可写字段、键与修订；拒绝客户端提供生成来源|
|M/fill/application/SaveBlockUseCase.java、SaveMultiOrgUseCase.java|原 :616–705,838–855，准备变更集并校验全部目标单位|手填最外层开启事务；多单位一次事务，排序锁定全部目标|
|J/kernel/material/MaterialContextReader.java、WritePolicy.java、MaterialInstances.java|WriteGuardService、填报 :1193–1254,1353–1419|读取并复核可写条件，条件更新修订，精确合并块状态与父级标记|
|M/fill/domain/RowChangePlanner.java、CellWritePolicy.java|原 :851–1149,1882–1904 及手工覆盖规则|纯函数产生新增、更新、删除、未变四类结果，区分空、零、只读和人工覆盖|
|M/fill/infra/jdbc/DimensionRows.java、JsonDetailRows.java、EntityRows.java|原 :933–1188,1582–1759|按已验证存储类型选择 SQL，返回实际影响行数，实体标识符来自目录|
|M/fill/api/BlockDataFacade.java、application/ApplyBlockChanges.java|原 saveGeneratedBlockData 以及复制和换版的行操作|加入调用方事务；普通写与经授权的迁移命令分开，严禁通用跳过守卫开关|
|M/approval/application/SubmitMaterialTx.java、ReopenMaterialTx.java，J/kernel/approval/RoundTransitions.java|MaterialController:254–262、MaterialFillService:1256–1312、ApprovalService:139–471|同一个实例锁下查有数、重验轮次、写动作与实例指针，提报计数只加一次|

**一次保存**。BlockController → SaveBlockUseCase → 锁定后调用 WritePolicy → RowChangePlanner → 选取一种 Rows → MaterialInstances 更新 DATA_REV 与 BLOCK_STATE_JSON → AuditFacade。未变不抬修订、不抹 MANUAL_OVERRIDE。任一行冲突整批回滚，返回具体单位、块、期间和记录键。导入、取数、重算走相同 ApplyBlockChanges，外层先校验自己的权限、预览或来源条件。

**把最长事务拆到可验证的位置**。`ExcelService#previewImport` → WorkbookReader 解析 → ImportPlanner 生成行计划 → StageImportTx 复核修订并写暂存。`commitImport` 由 CommitImportTx 锁住全部单位、重验预览、逐块写入，不能逐块独立提交。`CalcAndValidateService` → CalcSnapshotLoader → 纯 GraphPlanner 和 AstEvaluator → ApplyCalculationTx 比对目标与全部来源修订，提交校验状态与血缘。汇总先在事务外取得组织快照；若来源、组织或资格无法可靠复验，先保留现有同事务读取和联动重算，避免为缩短时间牺牲一致性。

### 4.3 工作台与受控表格

**原状**。`MaterialWorkspaceView.vue` 2,180 行，54 个 ref/ reactive 和 57 个 computed 调用，既维护身份切换和脏数据，也发送 26 处 HTTP 请求。`DynamicReportTable.vue:79–160` 管树、位置和策略缓存，:169–231 处理导航、粘贴、聚焦。`HeaderColumnNode.vue:185–318` 混合编辑器行为、格式、问题提示和写值。`F/utils/headerTree.ts:5–19,53–93,122–187` 混合注入上下文、纯函数和 CSV。

```text
modules/fill/views/MaterialWorkspaceView.vue
├── components/WorkspaceToolbar.vue        用例开关、单位与期间切换
├── components/BlockWorkspace.vue          展示当前块、分页与错误定位
│   └── shared/report-grid/ReportGrid.vue
│       ├── HeaderColumnNode.vue            仅递归表头与列
│       └── CellEditor.vue                  编辑态、键盘事件，发出 CellPatch
├── components/ImportDialog.vue、AggregateDialog.vue、ValidationPanel.vue
├── composables/useWorkspaceContext.ts      路由、单位、期间、请求代次
├── composables/useBlockDraft.ts            草稿、删除集、冲突与保存快照
├── composables/useWorkspaceExport.ts       下载、分页一致性、导出范围
├── composables/useFetchExecution.ts        预览、提交，复用 job 的 useJobStatus
└── api/materials.ts、types/material.ts     有类型的请求、响应与校验
```

1. 先抽取请求与 `WorkspaceKey`，由实例、模板版本、块、期间、单位集合及筛选快照组成。沿用 :822 的 isCurrent 判定。查询序号、页码和卸载一起决定结果是否仍可接收。切换前保留 `session.confirmDiscardIfDirty`，过期响应不清当前草稿。
2. `ReportGrid` 接收只读行、列、编辑策略和问题列表；单元格输入与矩阵粘贴都发 `CellPatch[]`。补丁以实例、块、期间、itemKey 或 recordKey、字段键定位，未保存新行用临时键。`useBlockDraft` 唯一修改草稿，统一按钮、快捷键、校验前保存。成功只清已确认快照，失败保留输入。键盘导航、合并表头和 focusCell 继续由表格维护。
3. `useWorkspaceExport` 对每页复用同一查询条件并校验期别、修订、返回数量。资料查询保持分页上限，新增受限导出用例时复用 QueryReportService 的授权过滤与行投影，先从可控样本开始；外部源无稳定快照时不能仅靠翻页拼接声称完整。错误或截断须提示失败，禁止下载冒充全量。
4. `useFetchExecution` 区分预览、已提交和已排队；排队保存 jobGid 并在有权时轮询，失败展示服务端原因，完成仅刷新原上下文。`DataCompileView` 批量结果同步呈现期间、执行号和逐项终态。`ApprovalCenterView` 提取审核及历史查询，`TemplateCenterView` 提取 Excel、配置包流程，`TemplateDesignerDialog` 再按块字段编辑、规则、发布分拆。

## 5. 自动化架构守护与工程门禁

### 5.1 后端可编码规则

先沿用 `tools/index/` 的 Python 标准库及现有 JUnit。`backend/pom.xml` 未声明 ArchUnit；若获准添加测试依赖，可将包依赖改为字节码检查。以下为拟实现规则。现状按“源类、目标类或表、规则号”冻结存量例外，记录负责人、移除波次及证据。新增违规立即失败，已归零的规则不能重新放宽。

|规则|机器判定|应当报错的样例或反例|
|---|---|---|
|B01|解析 import、静态导入和全限定引用，shared 不得依赖业务、内核或 adapter，adapter.port 只依赖值类型|公共层再出现 WriteGuardService 式依赖|
|B02|engine 和 domain 禁止 org.springframework、java.sql、javax.sql、org.apache.poi、UserContext 和跨域 Service|AstEvaluator 持有 JdbcTemplate|
|B03|任意跨域依赖检查目标包为对方 api，按 2.2 建有向图，强连通分量大小大于 1 即失败|fill → fetch → fill；job 直接注入 FetchExecutionService|
|B04|RestController 禁注入 JdbcTemplate、DataSource、外部实现及事务模板，禁止声明事务|SystemMetaController 式直接查资源表|
|B05|写 SQL 必须属于表 Owner 的 infra.jdbc；只读例外精确到查询投影。迁移、演示种子和测试分开检查|TaskBindingService 新增审批表 UPDATE、query 新增 DELETE|
|B06|web 不返回 RowMapper 行或 adapter 实现类型；以 Spring MVC 映射测试核对 JSON 外壳与二进制白名单|将 FetchPageResponse 直接作为新公共 DTO|
|B07|提交型用例经代理进入事务，检查写库前事务有效；外部拉取、POI 解析处断言无活动事务|在 fetchPage、WorkbookReader 测试替身中断言失败|
|B08|非演示上下文禁 Mock Bean 和 SYS_MOCK 引用；缺实现、重复实现、演示回退打开均失败|仅切 gaussdb 仍注入 MockMenuAuthAdapter|
|B09|金额域禁 double、float、doubleValue 及 new BigDecimal(double)；仅准登记的边界转换|金额求和走 double，Excel 受 15 位保护的出口单独验证|

B07、B08 依靠 Spring 集成测试验证，静态正则无法证明实际事务传播或运行时 Bean 选择。所有重要 SQL 保留参数绑定，对动态标识符的未解析来源按失败处理。

### 5.2 前端与索引扩展

- `frontend/package.json` 尚未声明 ESLint、vue-tsc。依赖授权后锁定兼容版本，启用 Vue/TS 解析和 `no-restricted-imports`，禁止 views、components、stores 直接导入 axios 或底层 client，禁止 shared 反向导入 modules，跨域只经公开入口。启用 `vue/no-mutating-props`、`@typescript-eslint/no-explicit-any`，对行对象别名补冻结输入测试。先约束新文件，再逐域消化存量。
- 保留 `npm test`、`npm run build`，增加本地锁定工具的 `vue-tsc --noEmit` 及 ESLint。迁移测试前扩展 test 脚本的文件发现范围，明确包含旧工具和新域测试，避免移动后测试数下降。`node --test` 覆盖十进制显示、列树转义、粘贴矩阵、只读过滤、补丁归属、过期响应、跨期导出和异步终态。组件聚焦与弹窗交互另按 `docs/核心功能验证矩阵.md` 做页面验收。
- `tools/index/indexlib.py#parse_java` 为写入扫描提供方法范围，保留 SQL 字符串和 Java 文本块，合并静态拼接，解析 INSERT、UPDATE、DELETE、MERGE、TRUNCATE 及批处理。增加表责任清单，映射物理表、允许包、动态表集合、证据和例外期限。目录来自 `R/entity-catalogs.json`，未知拼接列为待处理并阻断新增。用漏登记表、跨域删表、合法 DBA 表各做一个脚本测试。
- `parse_sql_dir` 按数字版本重放 DROP INDEX 与 CREATE，保留列序、唯一性、谓词、默认值和可空性。`check_sql_mirrors` 校验高斯两份文件名及字节，H2 比对归一化结构和差异白名单。V16/V18 必须在 DBA 和 H2 均有对应文件，防止只豁免缺失。新增重号、旧迁移内容变化、未经登记的弱化约束均报错。对 3.5 三组约束执行实际插入反例。
- `gen_index.py#Model/gen_api` 按“HTTP 动词、路径模板”建立前后端映射，`indexlib.py#parse_front_file` 补变量 URL、泛型、封装请求和模板分支，无法静态解析的调用登记契约样本。后端用 RequestMappingHandlerMapping 导出路由并通过 MockMvc 核对必传字段、类型、分页、状态码、文件头。前端对同一批脱敏样本验证解包。无页面调用的管理接口需分类登记，不能据此直接删接口。
- `gen_index.py#build` 统一生成视图，`check_index.py#main` 接入检查。新增 domain 目录后同时修正前端扫描范围和路由解析。保留 `@feature/@rule` 锚点，禁止手改生成文件。`--strict` 会把全部警告转成失败，当前先设置“无新增 + 到期清理”。

本次 5 条均由卡片与文件提交时间差触发。aggregate 核 TemplateService 的汇总开关；job-audit 核 FetchExecutionService 的提交审计；query-material 核 ExcelService 和工作台查询导出；template-bundle 核模板中心与服务端配置包；template-excel-import 核模板中心及 T1 行为。由相应域逐项确认，不能把时间差直接当成功能缺陷。

### 5.3 必须增加的验收反例

|编号|准备与操作|判定及现有测试落点|
|---|---|---|
|G1|分份两年分别置不同标记，选择非末年，记录数超过当前页；查询资料 501 行、页长 20，从第 2 页选择全量|CSV 期别及行键集合精确匹配，无错期、漏行、重复。模拟源中断时不提示成功。扩展 `F/utils/headerTree.test.ts` 与新导出用例|
|G2|两连接用屏障交错“保存通过初检 → 提报或冻结提交 → 保存继续”，再交换顺序；另测删除最后一行与提报|结果可解释为合法串行顺序，进入只读后不能写，提报事实与快照一致；冲突无残留动作或审计。`T/WriteGuardHttpSeamTest.java:97,145`、`ApprovalSeamTest.java:99,259`|
|G3|同一批次重复提交、预览后换版、不同身份重放；5000/5001 行、分份批量、队列拒绝、提交后进程中断|相同执行号至多一次改数；过期、换版、无权限均拒绝；同步与异步结果相同，最终作业与执行一致。`T/FetchExecutionSeamTest.java:351,642`、RouteAHardeningTest|
|G4|跨期依赖成环、空值与零、手工覆盖、下级资格在汇总中变化、联动重算抛错|环被定位，未授权覆盖为零；无资格来源不落入有效汇总，失败时汇总、血缘、状态同时回滚。`T/Cr010PeriodSplitTest.java:152,179`、UnitAggregationSeamTest|
|G5|版本复制、换版删块、停用实体、同记录键跨期、19 位 GID 和高精度金额经两库及 HTTP 往返|复制不继承资格，换版行与审计一致，同期重复拒绝、异期保留，金额与标识逐字符一致。`T/BindingAndVersionSeamTest.java:55,198,448`、Cr017AdjustVoucherEntityTest|
|G6|重复公共模板码、同实例两条 OPEN、同版本同单位重复实例；另测已关闭轮和不同任务合法数据|高斯拒绝三组违规、允许合法样本。H2 若无等价约束，必须保留高斯门禁并记录差异。重启不重复迁移|
|G7|同一输入分别单格输入与整块粘贴，覆盖可写和只读行，切期间后让旧请求晚到；多单位一行冲突|只读格无补丁，其他格每项一次；旧响应无权覆盖新页面，多单位整批失败保留草稿。`F/utils/headerTree.test.ts:44,67`、MultiOrgBlockViewAndExportTest|
|G8|非演示装配缺少真实实现、缺少可信主体、在线调用重建；维护流程在重导阶段失败|生产配置阻止不安全启动或拒绝请求，在线无执行入口；维护事务完整回滚。`T/Cr012RebuildRollbackTest.java` 与新增上下文测试|

`T/MultiOrgBlockViewAndExportTest.java:124–133` 的 5001 行覆盖分页，不能替代 G3 的异步测试。性能基线应固定机器、JDK、库版本和样本，分别记录预览、暂存、提交、查询、导出各段的 SQL 次数、连接占用、锁等待、堆峰值和 P95；同场景前后对照，未约定 SLA 前不虚设毫秒承诺。

## 6. 分波次重构路线图与验收门禁

### 6.1 强制命令组

以下命令供**后续获准实施时**执行，非本次审计的通过记录。各组从仓库根目录运行，任一步失败即阻断该波次交付。

**A · 每波基础回归**。遵循 `README.md` 与 `AGENTS.md`。首次在干净构建环境按锁文件执行 `(cd frontend && npm ci)`。改代码后先更新受影响卡片和锚点，再重新生成索引，检查生成差异；CI 在已同步的提交上仅使用 --check 复核。

```bash
set -e
(cd backend && mvn test)
(cd frontend && npm test && npm run build)
python3 tools/index/gen_index.py
python3 tools/index/gen_index.py --check
python3 tools/index/check_index.py -v
git diff --check
```

**B · openGauss Docker 冒烟**。仅限已授权的隔离演示环境，使用独立空卷、无同名容器且 15432/18080 未占用。`docker-compose.yml` 固定容器名，禁止复用个人已有卷。下例用已配置的 PostgreSQL 兼容客户端连接本机演示库，凭据由验收环境注入，先确认目标、DDL 权限及镜像版本。DBA 已在该验收库预置 V16、V18 时跳过两条 -f，不能在存量库反复执行。隔离调整后 Compose 需明确启用 gaussdb,demo。

```bash
set -euo pipefail
(cd backend && mvn package)
docker compose up -d --wait opengauss
export PGHOST=127.0.0.1 PGPORT=15432 PGDATABASE=report_system PGUSER=report_user
psql -X -v ON_ERROR_STOP=1 -f database/ddl/V16__audit_adj_certs_entity_table.sql
psql -X -v ON_ERROR_STOP=1 -f database/ddl/V18__fix_adj_certs_comments.sql
docker compose up -d --build backend
base=http://127.0.0.1:18080/api/v1
check_report_demo() {
  curl -fsS --retry 30 --retry-delay 2 --retry-all-errors -H 'X-User: admin' "$base/auth/me" |
    python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["code"]=="OK" and r["data"]["user"]["username"]=="admin"'
  curl -fsS -H 'X-User: admin' "$base/entity-catalogs/sync-status" |
    python3 -c 'import json,sys; r=json.load(sys.stdin); d=r["data"]; assert r["code"]=="OK" and d["status"]=="SYNCED" and d["skipped"]==0 and d["applied"]==4'
}
check_report_demo
history_count=$(psql -X -At -v ON_ERROR_STOP=1 -c 'SELECT COUNT(*) FROM OOS_PC_RPT_SCHEMA_HISTORY')
test "$history_count" -eq "$(find backend/src/main/resources/db/gaussdb -name 'V*.sql' | wc -l)"
docker compose restart backend
check_report_demo
test "$history_count" -eq "$(psql -X -At -v ON_ERROR_STOP=1 -c 'SELECT COUNT(*) FROM OOS_PC_RPT_SCHEMA_HISTORY')"
```

当前目录基线为四个实体配置、16 条高斯迁移，因新增变更而调整断言时必须附变更单。再逐项比对历史表 VERSION、SCRIPT 与迁移清单，执行 G6 和该波次业务反例，保留脱敏结果；仅 HTTP 200 不算通过。缺 Docker、目标库能力、客户端或授权时记录“受阻”，H2 不能替代。验收后只停止本轮隔离服务，不清理共享卷。

**C · 前端类型和边界**。现有工具未配置完整，需先单独批准依赖及锁文件变更。批准前采用第 5 节的路径扫描和已有测试，未跑的类型门禁保持待验收，不能记绿。

```bash
(cd frontend && ./node_modules/.bin/vue-tsc --noEmit && ./node_modules/.bin/eslint src)
(cd frontend && node --test src/utils/*.test.ts)
```

### 6.2 波次与退出条件

|波次|目标与主要文件|前置依赖|风险与回滚点|强制命令与退出证据|
|---|---|---|---|---|
|Wave 0 规范与门禁|技术负责人冻结 `tools/index/`、路由、表责任、脚本基线；测试负责人补 G1–G8 中受影响反例。先独立修复 P0-01/02，未修复前停用有问题的全量导出|固定 75a21cf 的行为样本，确认历史修复，建隔离库|误报阻断交付。仅回退新增检查实现，保留失败反例；不得重新开放错误导出|A+B；G1/G6 通过，存量 5 条警告明确归属。P0-03～05 有可复现用例或隔离措施|
|Wave 1 底座与内核|后端与 DBA 迁移 `J/common`、`adapter`、`kernel`，先收口守卫和实例、轮次条件更新，隔离重建与 Mock，落实 P0-03～05 和 GID 契约|Wave 0，对齐身份来源、写入矩阵、锁序|并发死锁、真实环境误用演示配置。按用例退回已加保护的旧入口；身份隔离和关闭在线重建不得撤销|A+B；G2、G5、G8 通过。真实适配器未联调不得批准上线|
|Wave 2 标杆模块与引擎纯化|template、fill 依第 4 节逐条切换，提取 formula、period、grid，calc 先分离快照与求值|Wave 1，冻结同输入下的校验与写入结果|规则顺序、空值、人工调整、资格发生偏移。新旧只读结果对照，旧服务委托可逆，绝不影子写入|A+B；G2/G4/G5；模板阻断项、行值、修订、轮次与审计匹配|
|Wave 3 全量后端迁移|task、approval、fetch、job、aggregate、excel、calc、query 迁移至公开接口。统一提交、暂存、批量期间、重试和只读投影|Wave 2 与 Q15 已确认部分，创建明确处理器和状态转换|异步重复执行、汇总半成功、遗漏实体。停派新作业，按执行记录核对在途项后切回同一处理器；数据库用前向修正或隔离快照恢复|A+B；G2–G6、G8；B01–B09 无新增违规，跨域直写清零，批量逐项可追踪|
|Wave 4 前端模块化与契约对齐|`F/api`、`stores`、表格、工作台优先，随后编制、审批、模板中心与设计器。取消旧页面直连和会话中设计器状态|稳定 DTO、错误样本、组件事件、作业回执；工具依赖获准|切换丢稿、列头错位、旧响应覆盖。按路由回退兼容页面，仅保留一个编辑状态源|A+B+C；G1、G3、G5、G7，执行工作台、审核和导出页面验收，旧 API 适配器无剩余调用|

每一波以可独立回退的小改动交付，按“新增契约与测试 → 旧入口单向委托 → 切换调用方 → 删除旧路径”推进。若优先级冲突，先关闭高风险入口，再迁移模块。未上线允许一次性同步改 DTO 与调用方，但必须扫描全部引用，涉及外部契约先核实消费者。不可逆 Schema 变更单列验证，旧 V 文件不回写。每波同步功能卡片、索引、接口和 DDL 文档，需求改变另立 CR、更新规格和矩阵，架构采纳后正式归档 ADR。

## 7. 关键架构决策记录（ADR）与反过度设计说明

以下为候选决策，未写入 `docs/adr/`。保留已采纳的 ADR 0001。

|候选决策|比较过的方案|选择和理由|何时重新评估|
|---|---|---|---|
|A 单工程边界|单 Maven 包约束、多 Maven 模块|选择单工程分包。当前 48 个主 Java 文件，核心困难是跨表写和跨域依赖，多构建单元本身解决不了写入归属|出现独立发布、不同依赖生命周期，或门禁无法约束稳定边界|
|B 业务一致性|各域各自维护状态、同库内核、跨进程协调|选择实例、审批、执行三个窄边界。需要共享的是状态迁移和提交条件，行保存及模板语义仍在业务域|需要跨数据源事务，或内核出现不相关规则堆积|
|C 计算与汇总|全部保留在事务服务、纯算法配快照、独立规则平台|选择复用 FormulaExpressionEngine 并提取纯算法。SQL 下推和权限留在外层；来源不可复验时保留原事务|以压测证明快照成本或规则复杂度成为瓶颈|
|D 作业执行|控制器内分叉、现有线程池与作业表、独立消息系统|选择统一处理器，复用已存在的执行号和数据库条件更新。优先解决重复提交和终态恢复|队列长期饱和、要求跨节点抢占或独立扩缩容|
|E 编辑状态|全部 Pinia、页面 composable、表格内部拥有业务草稿|选择页面持有草稿与修订，Pinia 保存会话，受控表格只持交互态。输入、粘贴、导入和切换有明确写入点|出现经确认的跨路由恢复或多人实时协同需求|

**明确不做**

- 不迁微服务，不切换 Java、Spring Boot、JDBC、openGauss/H2、Vue、TypeScript、Element Plus、Pinia、Vite，不引入 MyBatis-Plus 或 JPA。
- 不为 37 张表逐表生成控制器、接口和空实现，不建设通用 CRUD 基类、独立工作流平台、消息总线、分布式锁或全局事件溯源。
- 不重写全部公式、表格或 Excel 布局，不强制所有操作超过 5000 行即异步，不以行数阈值机械拆类。
- 不改已交付迁移，不把 DBA 实体表混入高斯自动迁移，不假定 H2 测试等于目标库验收，不在真实环境加载演示身份或数据。
- 不擅定 Q07、Q15、Q17，不未经授权改依赖、发布、部署、删除审计或提交代码。此次交付仅为本方案。
