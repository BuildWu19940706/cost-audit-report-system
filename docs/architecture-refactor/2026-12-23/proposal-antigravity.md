# 天然气管输定价成本监审报表系统 — 标准架构优化与代码重构方案

- **编写角色**：企业级系统首席架构师（Antigravity）
- **基线日期**：2026-12-23
- **重构前提**：项目处于未上线窗口期，无历史生产数据兼容包袱；**严格保留现有核心技术栈**（后端 Java 17 + Spring Boot 3.3.5 + Spring JDBC + openGauss/H2；前端 Vue 3 + TypeScript + Element Plus + Pinia + Vite），拒绝高成本低收益的换栈或微服务化。
- **审计方式**：全量只读代码扫描（后端 48 个主 Java 文件 / 21,627 行、39 个测试类 / 11,968 行；前端 28 个源码文件 / 14,405 行；数据库 4 处 DDL 目录 / 37+1 张持久表；索引工具链 `tools/index/`）。

---

## 1. 全量扫描摘要与现状架构诊断

### 1.1 代码规模与热点统计

#### 后端代码规模（48 个主类，合计 21,627 行）
前 10 个超大类合计 **15,749 行**，占全后端主代码的 **72.8%**，典型的“上帝服务（God Service）”高度集中：

| 排名 | 类名 | 文件路径 | 行数 | 主要职责混杂现象 |
|---:|---|---|---:|---|
| 1 | `TemplateService` | `backend/src/main/java/com/pipeline/report/module/template/TemplateService.java` | 4,114 | 模板 CRUD、草稿校验、发布、T1 导入、配置包导入导出、实体目录查询、表4-3/4-9 启动硬编码补齐 |
| 2 | `MaterialFillService` | `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | 2,627 | 列表查询、详情加载、多单位读写、行级校验/合并、实体表动态 SQL、单表冻结、**直接重写审批轮次** |
| 3 | `CalcAndValidateService` | `backend/src/main/java/com/pipeline/report/module/calc/CalcAndValidateService.java` | 2,086 | DAG 拓扑、AST 求值、跨期/跨单位聚合、动态实体表 SQL 聚合、校验落库、来源预览 |
| 4 | `ExcelService` | `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | 1,932 | 查询/标准/展示/合并导出、列宽行高布局、POI 解析、导入预检、暂存提交 |
| 5 | `TaskBindingService` | `backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java` | 1,330 | 资料登记、绑定配置、范围管理、换版预检、JSON/实体表数据迁移、实例初始化、直查 Mock 表 |
| 6 | `TemplateExcelImportService` | `backend/src/main/java/com/pipeline/report/module/template/TemplateExcelImportService.java` | 1,048 | 标准 Excel 模板生成、解析预览、批量创建模板 |
| 7 | `FetchExecutionService` | `backend/src/main/java/com/pipeline/report/module/fetch/FetchExecutionService.java` | 779 | 路由解析、分页取数、4 写 3 空策略计算、暂存与提交 |
| 8 | `EntityCatalogSyncService` | `backend/src/main/java/com/pipeline/report/module/template/EntityCatalogSyncService.java` | 681 | 启动配置读取、`INFORMATION_SCHEMA` 探测、资源表与报表类型同步 |
| 9 | `FetchProfileService` | `backend/src/main/java/com/pipeline/report/module/fetch/FetchProfileService.java` | 604 | 取数方案 CRUD、数据版本兼容性跨表校验、锁定路由解析 |
| 10 | `TemplateRebuildService` | `backend/src/main/java/com/pipeline/report/module/template/TemplateRebuildService.java` | 548 | CR-012 一次性数据清理重建工具（残留于生产服务并直删全库 12 张表含审计日志） |

#### 后端超长方法 Top 10

| 排名 | 类#方法 | 位置 | 行数 |
|---:|---|---|---:|
| 1 | `TemplateExcelImportService#previewExcel` | `module/template/TemplateExcelImportService.java:L172-L658` | 487 |
| 2 | `TemplateService#checkDraft` | `module/template/TemplateService.java:L1398-L1823` | 426 |
| 3 | `TemplateService#evaluateOrApplyBundle` | `module/template/TemplateService.java:L3464-L3739` | 276 |
| 4 | `MaterialFillService#listMaterials` | `module/fill/MaterialFillService.java:L49-L320` | 272 |
| 5 | `TemplateService#convertSingleT1Block` | `module/template/TemplateService.java:L2040-L2294` | 255 |
| 6 | `CalcAndValidateService#validateMaterial` | `module/calc/CalcAndValidateService.java:L391-L627` | 237 |
| 7 | `TaskBindingService#adoptMigration` | `module/task/TaskBindingService.java:L548-L741` | 194 |
| 8 | `TaskAndVersionService#copyDataVersion` | `module/task/TaskAndVersionService.java:L251-L442` | 192 |
| 9 | `TemplateRebuildService#analyze` | `module/template/TemplateRebuildService.java:L113-L301` | 189 |
| 10 | `TemplateService#getSampleConfigBundle` | `module/template/TemplateService.java:L3286-L3444` | 159 |

#### 跨模块依赖与跨表写热点
- **包级循环依赖**：
  - `common <-> adapter`：`WebConfig`、`WriteGuardService`、`SystemMetaController` 依赖 `adapter.*`；`MockMenuAuthAdapter`/`MockOrgAdapter`/`MenuAuthAdapter` 反向依赖 `common.*`。
  - `module.template <-> module.task`：`TaskBindingService`、`TaskAndVersionService` 依赖 `TemplateService`；`TemplateRebuildService` 反向依赖 `TaskBindingService`。
  - `module.fill` 与其余 6 个模块高扇入/高扇出：`MaterialController` 直接注入 7 个 Service；`MaterialFillService` 依赖 `ApprovalService`、`FetchProfileService`、`TaskBindingService`、`PeriodResolver`、`TemplateService`、`AuditLogService`，同时又被 `CalcAndValidateService`、`ExcelService`、`FetchExecutionService`、`UnitAggregationService` 依赖。
- **跨表写入热点**：
  - `OOS_PC_SOURCE_IND_REL_UNIT` 被 **7 个服务**直接写（`MaterialFillService`、`ApprovalService`、`CalcAndValidateService`、`UnitAggregationService`、`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService`）。
  - `OOS_PC_RPT_APPROVAL_ROUND` 被 **5 个服务**直接写；`OOS_PC_RPT_APPROVAL_ACTION` 被 **3 个服务**直接写。
  - `OOS_PC_RPT_EXECUTION` 被 **5 个服务**直接写；`OOS_PC_RPT_EXEC_STAGE` 被 **3 个服务**直接写。

#### 前端代码规模（28 个文件，合计 14,405 行）
前 5 个巨型单文件组件合计 **9,130 行（占全前端 63.4%）**；全前端共有 **504 处 `any`**、**105 处散落的 `api.*` 直接调用**，且 `frontend/tsconfig.json:L13` 配置 `"strict": false`，`frontend/package.json:L7` 的 `build` 脚本未执行 `vue-tsc --noEmit`、无 ESLint 约束：

| 排名 | 组件文件 | 总行数 | Template / Script / Style | `any` 数量 | 直调 `api.*` | 响应式状态数 (`ref`/`reactive`/`computed`/`watch`) |
|---:|---|---:|---|---:|---:|---:|
| 1 | `frontend/src/views/template/TemplateDesignerDialog.vue` | 3,877 | 1,936 / 1,802 / 137（10 Tab + 8 Dialog） | 163 | 10 | 75 |
| 2 | `frontend/src/views/fill/MaterialWorkspaceView.vue` | 2,180 | 746 / 1,207 / 225（6 Dialog + 1 Drawer） | 68 | 25 | 113 |
| 3 | `frontend/src/views/template/TemplateCenterView.vue` | 1,470 | 723 / 566 / 179 | 40 | 16 | 57 |
| 4 | `frontend/src/views/fill/DataCompileView.vue` | 826 | 359 / 343 / 122 | 29 | 7 | 36 |
| 5 | `frontend/src/views/task/BindingSettingView.vue` | 777 | 420 / 294 / 61 | 18 | 11 | 33 |

---

### 1.2 分级架构诊断清单（P0 / P1 / P2）

#### P0 — 架构红线 / 高风险（上线前必须消除）

| 编号 | 维度 | 影响范围 | 精确代码证据 | 潜在风险 |
|---|---|---|---|---|
| **P0-1** | 外部解耦失效 | `adapter/`、`module.task` | 1) `MockExternalFetchAdapter.java:L12`、`MockMenuAuthAdapter.java:L12`、`MockOrgAdapter.java:L10` 均标注无条件 `@Component`，无 `@Profile("local")` 隔离；<br>2) `TaskAndVersionService.java:L52`、`TaskBindingService.java:L477,L481` 绕过 `OrgAdapter` 直接 SQL `JOIN/SELECT SYS_MOCK_ORG`。 | 切生产 openGauss 或接入真实组织/权限适配器时发生 Bean 冲突或因生产库无 `SYS_MOCK_ORG` 直接 SQL 崩溃。 |
| **P0-2** | 跨表越权写与状态分裂 | `OOS_PC_SOURCE_IND_REL_UNIT`、`OOS_PC_RPT_APPROVAL_*` | 1) 资料实例主表被 7 个服务直接 `UPDATE`，其中 `BLOCK_STATE_JSON` 由 `MaterialFillService.java:L826,L1358,L1396`、`CalcAndValidateService.java:L206,L583`、`UnitAggregationService.java:L340` 各自 `FOR UPDATE` 拼接 JSON；<br>2) `MaterialFillService#reopenCompleted`（`MaterialFillService.java:L1256-L1325`）绕过 `ApprovalService` 直接 `UPDATE OOS_PC_RPT_APPROVAL_ROUND` 并 `INSERT OOS_PC_RPT_APPROVAL_ACTION`。 | 审批状态机、修订号与块状态语义散落多处，后续新增审批规则或状态字段必然出现漏改与脏写。 |
| **P0-3** | 残留运维工具破坏审计不可变性 | `module.template` | `TemplateRebuildService.java:L324-L362` 位于生产业务包中并由 `TemplateController` 暴露端点 `POST /api/v1/templates/rebuild-entity-templates`，在 `execute()` 中直接物理 `DELETE` 包括 `OOS_PC_RPT_CHANGE_LOG`（L341, L360）、`OOS_PC_RPT_APPROVAL_ACTION`（L333, L347）在内的 12 张业务/审计表，并引入 `template -> task` 反向依赖。 | 违反监审审计日志不可篡改底线；误触发将物理清空历史数据；锁死 `template <-> task` 循环依赖。 |
| **P0-4** | 长事务与同步阻塞 | `module.excel`、`module.calc`、`module.aggregate`、`module.fill` | 1) `ExcelService#previewImport`（`ExcelService.java:L886-L960`）在 `@Transactional` 内完成最大 20MB 的 `new XSSFWorkbook(...)` 解压与全表解析；<br>2) `CalcAndValidateService#executeCalculate/validateMaterial`（`CalcAndValidateService.java:L60,L389`）与 `UnitAggregationService#executeAggregate`（`UnitAggregationService.java:L238`）将全量内存计算、跨单位查询及嵌套重算全部包在单事务内；<br>3) `MaterialController#previewFetch`（`MaterialController.java:L180-L202`）中 `previewFetch` 外部拉取全同步阻塞，仅明细 `directCommit` 且硬编码 `sourceRows > 5000` 才转异步提交，`application.yml:L19` 的 `report.async-threshold-rows` 配置完全未被读取。 | 数据库连接池在大文件/大数据量并发下迅速耗尽；连接超时回滚与锁等待放大；异步能力仅覆盖单一分支。 |
| **P0-5** | 高精度数值与大整数序列化漏网点 | `common/JsonUtils`、`module.excel`、`frontend/utils/headerTree.ts` | 1) `WebConfig#longToStringCustomizer`（`WebConfig.java:L47-L52`）仅覆盖 Spring MVC 默认 `ObjectMapper`，而 `JsonUtils.MAPPER`（`JsonUtils.java:L18-L21`）是独立实例，未注册 `Long -> String` 且 `JsonUtils#parseMap`（L58）未开启 `USE_BIG_DECIMAL_FOR_FLOATS`；<br>2) 前端 `formatCellDisplay`（`frontend/src/utils/headerTree.ts:L166-L176`）用 `Number(val)` 直接转数值格式化，超 15~16 位大金额会精度丢失；<br>3) `ExcelService.java:L1767` 使用 `cell.setCellValue(bd.doubleValue())`；`TemplateService.java:L4027` 规范哈希使用 `n.doubleValue()`；`MockExternalFetchAdapter.java:L138-L278` 全量使用 `double` 算金额。 | 大金额/高精度小数经 JSON 往返或前端千分位/百分比渲染时静默产生舍入误差；19 位 Snowflake ID 经 `JsonUtils.toJson` 嵌入 JSONB 后若被前端直接解析将精度丢失。 |

#### P1 — 高耦合 / 难维护（重构核心目标）

| 编号 | 维度 | 影响范围 | 精确代码证据 | 潜在风险 |
|---|---|---|---|---|
| **P1-1** | `common/` 反向依赖业务表与适配器 | `common/` | 1) `WriteGuardService.java:L71-L230` 位于 `common/`，却直查 8 张业务表（`OOS_PC_SOURCE_IND_REL_UNIT` 等），硬编码 `WRITABLE_NODES`（L21），并依赖 `MenuAuthAdapter`/`OrgAdapter`；<br>2) `SystemMetaController.java:L60-L151` 位于 `common/`，直接执行 SQL 查 `OOS_PC_RPT_RESOURCE` 且在 Controller 内硬编码系统字段清单。 | `common/` 沦为大杂烩，无法被基础层/引擎层安全复用，并制造 `common <-> adapter` 双向环。 |
| **P1-2** | 后端全裸 `Map<String, Object>` 与 Controller 写编排 | `module.fill`、`module.job`、全后端 Controller | 1) 后端 88 个端点几乎零强类型 Request/Response DTO，大量 `req.get("...").toString()` 存在 NPE 风险（如 `MaterialController.java:L122,L216,L254`）；<br>2) `MaterialController.java:L180-L202,L279-L376` 直接编写异步分发与批量提报/审核/取数编排；<br>3) `JobAndAuditController.java:L62-L120` 混入 `ExternalFetchAdapter` 与 `QueryReportService` 并在 Controller 中写单位防越权逻辑 `enforceManageableOrgParams`。 | 前后端契约完全隐式，字段改名无编译期保护；业务编排无法被定时/异步任务或测试直接复用。 |
| **P1-3** | 无独立数据访问层，Service 与 SQL 强耦合 | 全部 10 个业务模块 | 48 个 Java 类中 **0 个 Repository/DAO 类**，所有 SQL（含动态实体表 SQL、JSON 拼装、批量分片）直接散落在 Service 业务方法中（如 `TemplateService` 4,114 行、`MaterialFillService` 2,627 行）。 | 业务规则无法脱离数据库进行单元测试；SQL 复用困难，同一张表的查询投影在多个 Service 重复拷贝。 |
| **P1-4** | DDL 三处同步漂移与双迁移引擎割裂 | `db/gaussdb/`、`db/h2/`、`database/gaussdb/`、`database/ddl/` | 1) `db/gaussdb` 与 `database/gaussdb` 靠人工双份维护；`db/h2` 存在 `V16`/`V18` 且与 `database/ddl/V16,V18` 内容不同，`check_index.py:L157` 仅因 `check_exceptions.json` 跳过校验而未验证 `database/ddl`；<br>2) `GaussDbSchemaMigrator.java:L21-L72` 无脚本 checksum 校验、无多节点并发启动锁，与 Flyway 维护两套历史表；<br>3) `SYS_MOCK_ORG_TRANSFER`（V5）全库 0 处引用，`OOS_PC_RPT_CUSTOM_TYPE` 使用 `BIGINT/SMALLINT` 与全库 `NUMERIC(19)/NUMERIC(2)` 风格不统一；`application-gaussdb.yml` 的 `report.db-dialect` 从未被读取。 | 生产部署时因迁移脚本漂移或并发启动导致 Schema 不一致；方言差异隐性埋雷。 |
| **P1-5** | 异步作业能力薄弱且不统一 | `module.job`、`module.fill` | `AsyncJobService.java:L54-L82` 仅在 `MaterialController#previewFetch` 单个分支接入；进度写死 `10% -> 100%`；无分批进度回调、无服务重启孤儿 `RUNNING` 作业恢复机制；大明细导入、批量导出、跨单位汇总均未接入统一异步框架。 | 5,000+ 行导入/导出/汇总场景缺乏一致的进度反馈与容错恢复。 |
| **P1-6** | 前端视图巨型化与表格组件非受控突变 | `frontend/src/views/`、`frontend/src/components/` | 1) `TemplateDesignerDialog.vue`（3,877 行）与 `MaterialWorkspaceView.vue`（2,180 行）承载大量弹窗状态与 25+ 处直连 API；<br>2) `DynamicReportTable.vue:L200-L201` 与 `HeaderColumnNode.vue:L326-L329` 在组件内部直接执行 `row.values[field.fieldCode] = val` 就地修改 `props.rows`，违背单向数据流；<br>3) `headerTree.ts:L180-L208` 将浏览器 DOM 导出（`exportRowsToCsv`）与纯算法混放。 | 前端状态联动脆弱，多单位协同编辑与脏追踪难以排查，无法平滑开启 TypeScript `strict` 模式。 |

#### P2 — 规范与一致性（同步治理）

| 编号 | 维度 | 影响范围 | 精确代码证据 | 潜在风险 |
|---|---|---|---|---|
| **P2-1** | 错误码无统一枚举与分段治理 | 全后端 `BizException` | 全仓库散落 **50+ 个手写错误码字符串**（如 `"VALIDATION_ERROR"` 142 处、`"FORBIDDEN"` 49 处，且同义混用 `"DUPLICATE_KEY"`/`"DUPLICATE_CODE"`/`"DUPLICATE_ITEM"`、`"EXPIRED"`/`"PREVIEW_EXPIRED"`），`GlobalExceptionHandler.java:L16-L22` 仅硬编码映射 10 个码的 HTTP 状态。 | 前端无法基于稳定错误码做精确交互降级（如冲突自动刷新、过期引导重预检）。 |
| **P2-2** | 特定模板业务硬编码混入启动流程 | `module.template` | `TemplateService#ensureTable49PresetStructure`（`TemplateService.java:L418-L450`）在 `ApplicationReadyEvent` 中硬编码匹配 `COST_0e182f78_S25`/`S19`/`%4-9%社会保险%` 并修改草稿块结构。 | 通用报表引擎与特定调查表号强耦合，启动期隐式改库增加排障成本。 |
| **P2-3** | 无工程级静态类型与架构门禁 | 后端测试、前端构建 | 1) 后端 39 个集成测试全部平铺在 `com.pipeline.report` 根包下，无 ArchUnit 边界守护；<br>2) 前端 `tsconfig.json` 关闭 `strict`、无 ESLint、`npm run build` 未运行 `vue-tsc --noEmit`。 | 重构成果缺乏自动化防线，后续迭代易迅速回退至高耦合状态。 |

> **现状正向基线核实（保留发扬，避免误伤）**：
> 1. `FetchExecutionService#previewFetch`（`FetchExecutionService.java:L458-L473`）已采用 `TransactionTemplate` 将外部接口分页拉取放在事务外、仅暂存入库开短事务，是事务边界的正面样板；
> 2. 核心金额计算与表达式求值主链路（`DecimalUtils`、`FormulaExpressionEngine`、`CalcAndValidateService`）严格使用 `BigDecimal`，未发现业务公式用 `double` 的缺陷；
> 3. 审批资格派生（`ApprovalService#evaluateQualifications`）严格基于真实 `PASS` 动作快照与当前修订比对，拒绝信任布尔摘要列，设计非常扎实。

---

## 2. 目标标准架构蓝图

### 2.1 后端标准架构（单工程模块化分层）

保持单一 Spring Boot Maven 工程，以清晰顶层分包替代当前的扁平 `common + adapter + module` 结构：

```text
com.pipeline.report
├── shared/                              # 【纯粹技术共享层】严禁依赖业务表、业务模块或 adapter
│   ├── api/                             # ApiResponse, PageResult, ValidationIssue
│   ├── error/                           # ErrorCode(分段枚举), BizException, GlobalExceptionHandler
│   ├── security/                        # CurrentUser, UserContext
│   ├── json/                            # JsonCodec(统一 ObjectMapper：Long->String + USE_BIG_DECIMAL_FOR_FLOATS)
│   ├── decimal/                         # DecimalUtils
│   ├── id/                              # SnowflakeIdGenerator
│   └── db/                              # BatchQuery, SqlDialect(H2/GaussDB方言隔离), GaussDbSchemaMigrator
├── adapter/                             # 【外部系统防腐层】仅定义 Port 接口 + 按 Profile 隔离的 Adapter 实现
│   ├── port/                            # OrgPort, MenuAuthPort, ExternalFetchPort (只依赖 shared)
│   ├── mock/                            # @Profile({"local","demo"}) MockOrgAdapter, MockMenuAuthAdapter, MockExternalFetchAdapter
│   └── web/                             # WebConfig(拦截器/CORS/Jackson/POI安全阈值/线程池)
├── kernel/                              # 【业务内核横切层】跨全业务域的稳定上下文、守卫、周期与审计基座
│   ├── guard/                           # WriteGuardService, InstanceContext(仅通过内部只读视图/Port取上下文)
│   ├── period/                          # PeriodResolver, MaterialPeriod (从 module.task 下沉)
│   ├── audit/                           # AuditLogPort, AuditLogService (从 module.job 下沉，供全模块同事务写审计)
│   └── asyncjob/                        # AsyncJobService, AsyncTaskDispatcher, AsyncTaskHandler (统一同步/异步执行抽象)
├── engine/                              # 【无状态纯领域引擎层】零 Spring JDBC/Web 依赖，可独立毫秒级单测
│   ├── formula/                         # FormulaExpressionEngine, AstEvaluator, NullStrategy
│   ├── dag/                             # RuleDependencyGraph, CrossPeriodCycleDetector
│   └── header/                          # HeaderAssembler, DynamicHeaderExportResolver
└── module/                              # 【10 个业务域模块】高内聚、按表归属隔离、跨模块仅走 facade/
    ├── template/                        # 模板主档、版本、草稿、校验、发布、配置包、T1/Excel导模、实体目录
    ├── task/                            # 监审任务、任务范围、数据版本、报送绑定、资料范围、换版迁移
    ├── fill/                            # 资料实例、维度/明细/实体业务数据读写、多单位填报、单表冻结
    ├── approval/                        # 整表审批状态机、轮次、动作事实、取数资格派生、已办结重开
    ├── fetch/                           # 取数方案主档/路由、接口取数预览与原子提交
    ├── calc/                            # 计算与校验编排（调用 engine.formula/dag + fill/approval Facade）
    ├── aggregate/                       # 跨单位维度汇总预览与执行
    ├── excel/                           # 报表 Excel 导出（标准/展示/合并/查询）与标准回导
    ├── query/                           # 只读查询报表与系统元数据查询（承接原 SystemMetaController + query-reports）
    └── ops/                             # 运维/一次性迁移工具（@Profile("ops")，隔离原 TemplateRebuildService）
```

#### 单个 `module/<domain>` 内部标准 5 层结构

```text
module/<domain>/
├── api/             # REST Controller + 强类型 Request/Response Record DTO（仅做参数绑定、@Valid 与调用 application）
├── application/     # 用例编排 Service（控制事务边界：非事务前置 I/O + TransactionTemplate 短事务落库）
├── domain/          # 领域模型、状态机、策略类、值对象（纯 Java 逻辑，无 JdbcTemplate）
├── infra/           # Repository（JdbcTemplate SQL 封装，严格限定只写本模块 Owner 表）
└── facade/          # 跨模块公开契约（仅暴露只读 DTO 或受控命令接口，禁止暴露内部表结构/裸 Map）
```

---

### 2.2 依赖方向矩阵

```mermaid
flowchart TD
    subgraph Entry["API & Web 入口"]
        API["module.*.api (Controller + DTO)"]
        WEB["adapter.web (WebConfig / Interceptor)"]
    end

    subgraph Modules["业务模块层 (module.*)"]
        M_FILL["fill"]
        M_APPR["approval"]
        M_CALC["calc"]
        M_AGG["aggregate"]
        M_FETCH["fetch"]
        M_EXCEL["excel"]
        M_TASK["task"]
        M_TMPL["template"]
        M_QUERY["query"]
    end

    subgraph Core["引擎与业务内核层"]
        ENGINE["engine.* (纯计算/DAG/表头)"]
        KERNEL["kernel.* (WriteGuard / Period / Audit / AsyncJob)"]
    end

    subgraph Base["端口与技术共享层"]
        PORT["adapter.port (Org / Auth / Fetch Port)"]
        MOCK["adapter.mock (@Profile local/demo)"]
        SHARED["shared.* (Error / Json / Decimal / DB)"]
    end

    API --> Modules
    WEB --> PORT
    WEB --> SHARED
    Modules --> ENGINE
    Modules --> KERNEL
    Modules --> PORT
    Modules --> SHARED
    KERNEL --> PORT
    KERNEL --> SHARED
    ENGINE --> SHARED
    PORT --> SHARED
    MOCK -.实现.-> PORT
```

#### 层级与模块间依赖红线表

| 调用方 | 允许依赖 | 严禁依赖（红线） |
|---|---|---|
| `shared.*` | 仅 JDK / Spring Core / Jackson / JDBC 基础类 | 任何 `adapter.*`、`kernel.*`、`engine.*`、`module.*`、任何业务 SQL 表 |
| `adapter.port.*` | `shared.*` | `adapter.mock.*`、`kernel.*`、`module.*` |
| `adapter.mock.*` | `adapter.port.*`、`shared.*` | 任何 `module.*`；严禁无 `@Profile` 注入生产环境 |
| `engine.*` | `shared.*`（纯计算/数据结构） | `JdbcTemplate`、`Spring Web`、`adapter.*`、`kernel.*`、`module.*` |
| `kernel.*` | `adapter.port.*`、`shared.*` | `module.*.infra`、`module.*.api`、反向依赖具体业务写逻辑 |
| `module.template` | `engine.*`、`kernel.*`、`adapter.port.*`、`shared.*` | **禁止依赖 `module.task`、`module.fill`、`module.approval`**（彻底断开 `template <-> task` 环） |
| `module.task` | `module.template.facade`、`module.fetch.facade`、`module.fill.facade`、`module.approval.facade`、`kernel.*` | 禁止直连 `SYS_MOCK_ORG`；禁止直接写 `OOS_PC_RPT_APPROVAL_*` 或业务数据表 |
| `module.approval` | `kernel.*`、`adapter.port.*`、`shared.*` | 禁止依赖 `module.fill`、`module.calc`、`module.aggregate`（审批作为独立状态机被下游调用） |
| `module.fill` | `module.template.facade`、`module.approval.facade`、`module.fetch.facade`、`module.task.facade`、`kernel.*` | 禁止直接写 `OOS_PC_RPT_APPROVAL_ROUND/ACTION`；禁止依赖 `calc`/`aggregate`/`excel` |
| `module.calc` / `fetch` / `excel` / `aggregate` | `module.fill.facade`、`module.template.facade`、`module.approval.facade`、`engine.*`、`kernel.*` | 禁止互相循环依赖；禁止直接 `UPDATE OOS_PC_SOURCE_IND_REL_UNIT`（须经 `FillStateFacade`） |
| `module.query` | `module.template.facade`、`adapter.port.*`、`kernel.*` | 禁止执行任何写表 SQL |

---

### 2.3 前端标准架构（`frontend/src/` 目录树）

消除散落的 `api.*`、504 处 `any` 与 2,000~3,800 行巨型视图，按领域垂直内聚：

```text
frontend/src/
├── api/
│   ├── http.ts                          # 唯一 Axios 实例、X-User 注入、统一 ErrorCode 分流与 Blob 解包
│   └── types/                           # ApiResponse<T>, PageResult<T>, ValidationIssue, ErrorCode
├── components/
│   ├── report-table/                    # 【纯受控动态表格引擎】零业务 API 依赖、不原地修改 props
│   │   ├── DynamicReportTable.vue       # 容器（键盘网格导航、矩阵粘贴协调、定位闪烁）
│   │   ├── HeaderColumnNode.vue         # 递归多级表头与单元格外壳
│   │   ├── CellEditor.vue               # 拆出的按类型输入编辑器（TEXT/NUMBER/DATE/ENUM/BOOLEAN）
│   │   ├── types.ts                     # ReportBlockDef, FieldDef, ReportRow, CellPolicy, CellPatch
│   │   ├── headerTree.ts                # 纯算法：表头树构建、叶列提取、剪贴板 TSV 解析
│   │   ├── cellPolicy.ts                # 纯算法：单元格策略解析与高精度字符串数字格式化（无 Number() 精度丢失）
│   │   └── csvExport.ts                 # 浏览器 CSV 导出（与纯算法解耦）
│   └── common/                          # 通用徽章、确认框、分页栏、异步作业进度条组件
├── stores/                              # Pinia 严格收口：仅存放跨路由全局上下文，严禁塞入单页临时表单状态
│   ├── auth.store.ts                    # 当前用户、本单位、管辖组织树、切换演示账号
│   ├── context.store.ts                 # 当前激活 Task、DataVersion、全局未保存脏守卫
│   └── meta.store.ts                    # 枚举字典、系统字段、资源目录（按需缓存）
├── domains/                             # 【按业务域高内聚组织】每个域自治 api / types / composables / components / views
│   ├── template/                        # api.ts, types.ts, composables/, components/(10个设计器子面板+弹窗), views/
│   ├── task/                            # api.ts, types.ts, views/(TaskOrgView, DataVersionView, BindingSettingView)
│   ├── fetch/                           # api.ts, types.ts, utils/fetchMapping.ts, views/FetchProfileView.vue
│   ├── fill/                            # api.ts, types.ts, composables/, components/(7个工作台弹窗/抽屉), views/
│   ├── approval/                        # api.ts, types.ts, views/ApprovalCenterView.vue
│   └── audit/                           # api.ts, types.ts, views/AuditLogView.vue
├── router/index.ts
├── utils/                               # 纯通用工具（labels.ts, confirmAction.ts, decimalFormat.ts）
└── main.ts / App.vue
```

**Pinia 状态收口原则**：
1. 仅保留 3 个薄全局 Store（`auth`、`context`、`meta`），全部强类型定义，清零 `as any`；
2. 单页面/对话框状态（筛选条件、分页、弹窗开关、编辑草稿、脏行集合）一律由对应域的 `composables/use*.ts` 承载，随路由/组件卸载自动销毁，杜绝跨页污染。

---

## 3. 核心契约、数据表归属与架构红线

### 3.1 37 张核心表归属矩阵（及独立交付表说明）

依据 `docs/index/generated/db.md` 全量 37 张表（外加附注 V16 DBA 独立交付实体表与迁移历史表），确立**单写归属（Single Owner）红线**：

| # | 表名 | 唯一 Owner 模块 | 允许写入方（目标态） | 跨模块读取方式 | 当前越权跨表写标注 |
|---:|---|---|---|---|---|
| 1 | `OOS_PC_AUDIT_TASKS` | `task` | `TaskRepository`（存量只读/管理） | `TaskQueryFacade` / `PeriodResolver` | 无（当前 0 写） |
| 2 | `OOS_PC_AUDIT_TASK_SCOPE` | `task` | `TaskScopeRepository` | `TaskQueryFacade` / `WriteGuard` | 无（仅 `TaskAndVersionService` 写） |
| 3 | `OOS_PC_AUDIT_DATA_VERSION` | `task` | `DataVersionRepository` | `TaskQueryFacade` | 无（仅 `TaskAndVersionService` 写） |
| 4 | `OOS_PC_RPT_VERSION_EXT` | `task` | `DataVersionRepository` | `TaskQueryFacade` / `WriteGuard` | 无（仅 `TaskAndVersionService` 写） |
| 5 | `OOS_PC_SOURCE_INDEX` | `task` | `MaterialCatalogRepository` | `TaskQueryFacade` | **越权**：`TemplateRebuildService` 直接删改 |
| 6 | `OOS_PC_RPT_TASK_BINDING` | `task` | `TaskBindingRepository` | `TaskQueryFacade` / `WriteGuard` | **越权**：`TemplateRebuildService` 直接删改 |
| 7 | `OOS_PC_RPT_MATERIAL_SCOPE` | `task` | `MaterialScopeRepository` | `TaskQueryFacade` / `WriteGuard` | **越权**：`TemplateRebuildService` 直接删改 |
| 8 | `OOS_PC_RPT_MIGRATION` | `task` | `MigrationRepository` | `TaskBindingService` 内部 | **越权**：`TemplateRebuildService` 直接删 |
| 9 | `OOS_PC_SOURCE_IND_REL_UNIT` | `fill` | `MaterialInstanceRepository`（经 `FillInstanceFacade`） | `WriteGuard` / `MaterialQueryFacade` | **严重越权（7 方写）**：`ApprovalService`、`CalcAndValidateService`、`UnitAggregationService`、`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 均直接写 |
| 10 | `OOS_PC_RPT_DIM_DATA` | `fill` | `DimDataRepository`（经 `FillDataFacade`） | `FillDataFacade` / `CalcDataLoader` | **越权**：`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 直接写/删 |
| 11 | `OOS_PC_RPT_DTL_DATA` | `fill` | `DtlDataRepository`（经 `FillDataFacade`） | `FillDataFacade` / `CalcDataLoader` | **越权**：`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 直接写/删 |
| 12 | `OOS_PC_ACCOUNT_ENTITY_REL` | `fill`（数据）/ DBA（DDL） | `EntityDataRepository`（动态白名单） | `FillDataFacade` / `CalcDataLoader` | **越权**：`TaskAndVersionService#copyEntityTable`、`TaskBindingService#migrateEntityTable`、`TemplateRebuildService` 绕过 `fill` 动态写/删 |
| 13 | `OOS_PC_AUDIT_SPEC_CERTS` | `fill`（数据）/ DBA（DDL） | `EntityDataRepository`（动态白名单） | `FillDataFacade` / `CalcDataLoader` | 同 #12（动态表名跨模块直写） |
| 14 | `OOS_PC_SPEC_ASSET_CARD` | `fill`（数据）/ DBA（DDL） | `EntityDataRepository`（动态白名单） | `FillDataFacade` / `CalcDataLoader` | 同 #12（动态表名跨模块直写） |
| 15 | `OOS_PC_RPT_TEMPLATE` | `template` | `TemplateRepository` | `TemplateQueryFacade` | 无（仅 `TemplateService` 写） |
| 16 | `OOS_PC_RPT_TMPL_VERSION` | `template` | `TemplateVersionRepository` | `TemplateQueryFacade` | 无（仅 `TemplateService` 写） |
| 17 | `OOS_PC_RPT_TMPL_BLOCK` | `template` | `TemplateBlockRepository` | `TemplateQueryFacade` / `WriteGuard` | 无（仅 `TemplateService` 写） |
| 18 | `OOS_PC_RPT_DIM_FIELD` | `template` | `TemplateStructureRepository` | `TemplateQueryFacade` | 无 |
| 19 | `OOS_PC_RPT_DIM_ITEM` | `template` | `TemplateStructureRepository` | `TemplateQueryFacade` | 无 |
| 20 | `OOS_PC_RPT_DTL_FIELD` | `template` | `TemplateStructureRepository` | `TemplateQueryFacade` | 无 |
| 21 | `OOS_PC_RPT_BOUND_FIELD` | `template` | `TemplateStructureRepository` | `TemplateQueryFacade` | 无 |
| 22 | `OOS_PC_RPT_RULE` | `template` | `TemplateRuleRepository` | `TemplateQueryFacade` | 无 |
| 23 | `OOS_PC_RPT_FETCH_PLAN` | `template` | `TemplateFetchPlanRepository` | `TemplateQueryFacade` | 无 |
| 24 | `OOS_PC_RPT_CUSTOM_TYPE` | `template` | `CustomTypeRepository` / `EntityCatalogSyncService` | `TemplateQueryFacade` | 无（模块内双写，待收口至单一 Repository） |
| 25 | `OOS_PC_RPT_RESOURCE` | `template`（目录登记） | `ResourceCatalogRepository` | `TemplateQueryFacade` / `query` 元数据接口 | 无（当前 `SystemMetaController` 越层直读） |
| 26 | `OOS_PC_RPT_FETCH_PROFILE` | `fetch` | `FetchProfileRepository` | `FetchProfileFacade` | 无 |
| 27 | `OOS_PC_RPT_FETCH_PROFILE_ITEM` | `fetch` | `FetchProfileRepository` | `FetchProfileFacade` | 无 |
| 28 | `OOS_PC_RPT_APPROVAL_ROUND` | `approval` | `ApprovalRoundRepository`（经 `ApprovalFacade`） | `ApprovalFacade` / `WriteGuard` | **严重越权（5 方写）**：`MaterialFillService#reopenCompleted`、`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 直接写 |
| 29 | `OOS_PC_RPT_APPROVAL_ACTION` | `approval` | `ApprovalActionRepository`（只追加不可删） | `ApprovalFacade` | **严重越权（3 方写）**：`MaterialFillService#reopenCompleted` 直接插入；`TemplateRebuildService` 直接删除 |
| 30 | `OOS_PC_RPT_EXECUTION` | `kernel.execution`（或归属 `fill` 下统一执行台账） | `ExecutionLedgerRepository`（统一台账服务） | `ExecutionLedgerFacade` | **越权（5 方写）**：`FetchExecutionService`、`ExcelService`、`UnitAggregationService`、`TaskAndVersionService`、`TemplateRebuildService` 各写各的 |
| 31 | `OOS_PC_RPT_EXEC_STAGE` | `kernel.execution` | `ExecutionStageRepository` | 仅台账内部按 `execGid` 读取 | **越权（3 方写）**：`FetchExecutionService`、`ExcelService`、`TemplateRebuildService` |
| 32 | `OOS_PC_RPT_EXEC_SOURCE` | `kernel.execution` | `ExecutionLedgerRepository` | `ExecutionLedgerFacade`（供 `fill` 标脏） | **越权（2 方写）**：`UnitAggregationService`、`TemplateRebuildService` |
| 33 | `OOS_PC_RPT_ASYNC_JOB` | `kernel.asyncjob` | `AsyncJobRepository` | `AsyncJobService` | **越权**：`TemplateRebuildService` 直接物理删除 |
| 34 | `OOS_PC_RPT_CHANGE_LOG` | `kernel.audit` | `AuditLogRepository`（**严格只追加 Append-Only**） | `AuditLogService` | **严重越权**：`TemplateRebuildService.java:L341,L360` 直接物理删除审计日志 |
| 35 | `SYS_MOCK_ORG` | `adapter.mock`（仅本地/演示） | 仅迁移种子 | **严禁业务直查**，只能经 `OrgPort` | **越权读**：`TaskAndVersionService.java:L52`、`TaskBindingService.java:L477,L481` 直接 JOIN |
| 36 | `SYS_MOCK_ORG_TRANSFER` | `adapter.mock`（**废弃清理**） | 无 | 无（全库 0 处引用） | 死表，未上线窗口期可评估删除或明确标注预留 |
| 37 | `SYS_MOCK_USER` | `adapter.mock`（仅本地/演示） | 仅迁移种子 | **严禁业务直查**，只能经 `MenuAuthPort` | 无 |

> **附注（37 表之外的 2 张运行期/独立表）**：
> - `OOS_PC_AUDIT_ADJ_CERTS`（V16，DBA 独立交付，见 `ADR 0001`）：同 #12~#14，数据写入归属 `fill.infra.EntityDataRepository`，受 `EntityCatalogRegistry` 白名单管控；
> - `OOS_PC_RPT_SCHEMA_HISTORY`：由 `GaussDbSchemaMigrator` 自动创建，归属 `shared.db` 基础设施层，任何业务代码严禁访问。

---

### 3.2 核心横切规范

#### 1. 统一错误码分段、响应体与大数/金额序列化契约
- **分段 `ErrorCode` 枚举（替代 50+ 散落字符串）**：统一在 `shared.error.ErrorCode` 定义，绑定默认 `HttpStatus` 与 `retryable` 属性：
  - `AUTH_*`（401/403）：`AUTH_UNAUTHORIZED`, `AUTH_FORBIDDEN`, `AUTH_PROXY_FILL_FORBIDDEN`
  - `CONFLICT_*`（409）：`CONFLICT_REV`, `CONFLICT_BINDING_CHANGED`, `CONFLICT_FROZEN`, `CONFLICT_NODE_READONLY`, `CONFLICT_DUPLICATE_KEY`, `CONFLICT_IDEMPOTENT`
  - `VALIDATION_*`（400）：`VALIDATION_FAILED`, `VALIDATION_PERIOD_INVALID`, `VALIDATION_TYPE_CONSTRAINT`, `VALIDATION_READONLY_CELL`, `VALIDATION_CIRCULAR_DEP`
  - `STATE_*`（400/409）：`STATE_NOT_FOUND`, `STATE_PREVIEW_EXPIRED`, `STATE_STAGE_CORRUPTED`, `STATE_SOURCE_INCOMPLETE`, `STATE_SOURCE_NOT_QUALIFIED`
  - `EXT_*`（502/400）：`EXT_FETCH_FAILED`, `EXT_FETCH_INCOMPLETE`, `EXT_LIMIT_EXCEEDED`
  - 兼容过渡期可保留旧 `code` 字符串作为序列化值或提供映射表，保证 39 个现有测试断言平滑过渡。
- **统一响应体**：沿用 `ApiResponse<T>(code, message, data, issues, retryable)`，所有 Controller 方法签名改为强类型 `ApiResponse<XxxResponse>`（禁止新增裸 `Map<String, Object>`）。
- **大数/金额序列化红线**：
  1. 废弃 `JsonUtils` 内独立创建的静态 `ObjectMapper`，将 Spring 托管的统一 `ObjectMapper`（同时注册 `Long/long -> ToStringSerializer`、`BigDecimal -> ToPlainString` 可选策略、以及 `USE_BIG_DECIMAL_FOR_FLOATS`）注入为 `JsonCodec` Bean；
  2. 金额与数值字段在 JSONB（`DATA_JSON`）与前后端契约中一律以**规范十进制字符串**传输；前端 `cellPolicy.ts#formatDecimalString` 使用**纯字符串分组/小数位舍入函数**替代 `Number(val)`（彻底消除 16 位以上大金额舍入误差）；
  3. 仅在 POI 写 Excel 单元格时，对有效数字 `<= 15` 位的金额写入原生数值格式，超 15 位写文本并标注格式提示，杜绝静默截断。

#### 2. `WriteGuardService` 与审批/资料状态机收口设计
- 将 `WriteGuardService` 移至 `kernel.guard`，其加载的 `InstanceContext` 作为只读投影，**审批可写节点集合统一从 `ApprovalStateMachine.WRITABLE_NODES` 获取**（不再在 `WriteGuardService` 硬编码）。
- **审批状态机收口**：在 `module.approval.domain.ApprovalStateMachine` 集中声明全部合法转移矩阵：
  - `DRAFT -> MGMT_AUDIT | LEGAL_AUDIT`
  - `MGMT_FILL -> MGMT_AUDIT`；`MGMT_AUDIT -> MGMT_REVIEW | MGMT_FILL(RETURN) | DRAFT/MGMT_FILL(WITHDRAW)`
  - `MGMT_REVIEW -> LEGAL_FILL | MGMT_FILL(RETURN)`
  - `LEGAL_FILL -> LEGAL_AUDIT`；`LEGAL_AUDIT -> LEGAL_REVIEW | LEGAL_FILL(RETURN) | DRAFT/LEGAL_FILL(WITHDRAW)`
  - `LEGAL_REVIEW -> COMPLETED | LEGAL_FILL(RETURN)`
  - `COMPLETED -> DRAFT(REOPEN_RESET)` —— 原 `MaterialFillService#reopenCompleted` 迁移至 `ApprovalFacade#reopenCompleted` 执行轮次作废与新建，再通过 `FillInstanceFacade#applyReopenFreezeOverride` 同步实例冻结豁免，彻底消除 `fill` 直接写审批表。
- **`BLOCK_STATE_JSON` 更新收口**：在 `module.fill.facade.FillInstanceFacade` 提供唯一的 `updateBlockStateAtomic(relUnitGid, blockKey, periodKey, UnaryOperator<BlockStatePatch> updater)`，内置 `SELECT ... FOR UPDATE` 行锁与并发合并，**严禁 `calc`、`aggregate`、`task` 直接手写 SQL 更新 `OOS_PC_SOURCE_IND_REL_UNIT`**。

#### 3. 事务边界规范与 `job` 统一异步任务抽象
- **事务边界 4 条铁律**：
  1. 外部 HTTP/接口拉取（`fetch`）、Apache POI 文件解析/渲染（`excel`）、内存大矩阵计算（`calc`）与只读汇总预拉取（`aggregate`）**严禁包裹在 `@Transactional` 内**；
  2. 统一采用“**无事务预加载/解析/计算 → `TransactionTemplate` 短事务（乐观锁复核 + 批量落库 + 审计日志）**”两段式结构；
  3. `saveBlockData` / `commitFetch` / `commitImport` / `executeAggregate` 的落库事务中，统一按 `REL_UNIT_GID` 升序加行锁，杜绝死锁；
  4. 大明细批量写入采用 `JdbcTemplate#batchUpdate`（每批 500 行）。
- **统一同步/异步执行抽象（消除双轨维护）**：
  ```java
  public interface AsyncTaskHandler<P, R> {
      String jobType();                        // FETCH_COMMIT / EXCEL_IMPORT_COMMIT / UNIT_AGGREGATE / VERSION_COPY
      R execute(P payload, ProgressReporter reporter);
  }
  ```
  - 由 `kernel.asyncjob.AsyncTaskDispatcher` 读取 `@Value("${report.async-threshold-rows:5000}")` 统一决策：当 `estimatedRows <= threshold` 时同步执行 `handler.execute(payload, ProgressReporter.NOOP)`；当 `estimatedRows > threshold` 时创建 `OOS_PC_RPT_ASYNC_JOB` 并投递到有界 `taskExecutor`，通过 `ProgressReporter#report(processed, total)` 分批节流更新真实进度（如每 500 行更新一次，取代写死的 `10% -> 100%`）。
  - 服务启动时由 `AsyncJobRecoveryRunner` 将历史滞留的 `RUNNING` 作业标记为 `FAILED（服务重启中断）`，防止僵尸任务永久卡死。

#### 4. `adapter/` 外部解耦与 Mock Profile 隔离规范
- 所有外部交互端口移入 `adapter.port`（`OrgPort`、`MenuAuthPort`、`ExternalFetchPort`），三个 Mock 实现移入 `adapter.mock` 并强制标注 `@Profile({"local", "demo"})`。
- 生产环境（`gaussdb` Profile）未提供真实实现时，Spring 启动期直接 `NoSuchBeanDefinitionException` 快速失败（Fail-Fast），绝不允许静默降级到 Mock 数据。
- 彻底清除 `TaskAndVersionService.java:L52`、`TaskBindingService.java:L477,L481` 中对 `SYS_MOCK_ORG` 的 SQL JOIN，改为先查任务/资料范围 `compId` 列表，再调用 `OrgPort#listByCompIds` 在内存中补齐机构名称与层级。

#### 5. openGauss 与 H2 单一事实源迁移治理与 SQL 方言隔离
- **单一事实源治理**：
  1. 以 `backend/src/main/resources/db/gaussdb/` 为**唯一权威 DDL 源**；`database/gaussdb/` 改为由构建/发布脚本（`tools/db/sync_ddl.py`）自动镜像拷贝并校验 SHA-256，禁止手工编辑 `database/gaussdb/`；
  2. `backend/src/main/resources/db/h2/` 保留用于本地 H2 快速测试，但通过扩展 `tools/index/check_index.py` 实现 **GaussDB vs H2 vs `database/ddl/` 三方表名/列名/约束结构等价校验**（不再靠 `check_exceptions.json` 盲跳过 V16/V18）；
  3. 规范新表数据类型：后续迁移一律使用 `NUMERIC(19)` 主键与 `NUMERIC(2)` 标志位，补正 `OOS_PC_RPT_CUSTOM_TYPE` 主键约束；
  4. 增强 `GaussDbSchemaMigrator`：增加脚本 SHA-256 checksum 校验（防已执行脚本被篡改）与 `pg_advisory_lock` 启动排他锁（防多实例并发迁移冲突）。
- **SQL 方言隔离**：在 `shared.db` 引入轻量 `SqlDialect` 接口（`GaussDbDialect` / `H2Dialect`，由 `report.db-dialect` 驱动生效），收口 `INFORMATION_SCHEMA` 大小写过滤、JSONB 读写转换、行锁语法与日期函数差异。

---

## 4. 关键核心模块重构拆解样板

### 4.1 后端样板一：`module.template`（4,114 行上帝类拆解）

#### 重构前痛点
- `TemplateService.java`（4,114 行）承担 7 类毫无内聚的职责，包含 426 行的 `checkDraft`、276 行的 `evaluateOrApplyBundle`、255 行的 `convertSingleT1Block`、159 行的 `getSampleConfigBundle`，以及启动期硬编码补齐特定调查表的 `ensureTable49PresetStructure`（L418-L450）。
- `TemplateRebuildService.java`（548 行）反向依赖 `TaskBindingService` 并直删 12 张表，破坏模块边界与审计日志不可变性。

#### 重构后类图与拆分方案

```mermaid
classDiagram
    class TemplateController {
      +list() / create() / delete()
      +saveDraft() / checkDraft() / publish()
      +exportBundle() / importBundle()
    }
    class TemplateCatalogService {
      <<application>>
      +listTemplates()
      +createTemplate()
      +deleteTemplate()
      +listCustomTypes()
    }
    class TemplateDraftService {
      <<application>>
      +createDraftFromPublished()
      +getVersionDetail()
      +saveDraft()
    }
    class TemplatePublishService {
      <<application>>
      +getPublishOverview()
      +publishDraft()
    }
    class TemplateCheckEngine {
      <<domain>>
      +check(TemplateVersionModel): List~ValidationIssue~
    }
    class TemplateBundleService {
      <<application>>
      +exportBundle()
      +previewBundle()
      +importBundleToDraft()
    }
    class TemplateT1ImportService {
      <<application>>
      +importT1Templates()
    }
    class EntityCatalogRegistry {
      <<domain/infra>>
      +listCatalogs()
      +findByGid() / findByTable()
    }
    class TemplateQueryFacade {
      <<facade>>
      +getVersionDetail(verGid)
      +isQueryOnlyVersion(verGid)
      +listEntityCatalogs()
    }
    class TemplateStructureRepository {
      <<infra>>
      +loadFullVersion()
      +replaceVersionStructure()
    }

    TemplateController --> TemplateCatalogService
    TemplateController --> TemplateDraftService
    TemplateController --> TemplatePublishService
    TemplateController --> TemplateBundleService
    TemplateController --> TemplateT1ImportService
    TemplateDraftService --> TemplateStructureRepository
    TemplatePublishService --> TemplateCheckEngine
    TemplatePublishService --> TemplateStructureRepository
    TemplateCheckEngine --> FormulaExpressionEngine
    TemplateCheckEngine --> RuleDependencyGraph
    TemplateQueryFacade --> TemplateStructureRepository
    TemplateQueryFacade --> EntityCatalogRegistry
```

- **新类职责与预估规模**（单类控制在 250~500 行，单方法 ≤ 80 行）：
  1. `TemplateCatalogService`（~350 行）：模板主档 CRUD、删除引用守卫、自定义报表类型管理；
  2. `TemplateDraftService`（~400 行）：基于已发布版建新草稿、草稿全量保存（原子替换块/字段/项目/规则/取数方案）；
  3. `TemplateCheckEngine`（~450 行，拆分为 `StructureValidator`、`FormulaRuleValidator`、`FetchPlanValidator`、`EntityBindingValidator` 4 个策略检查器）：纯领域校验，取代 426 行单体 `checkDraft`；
  4. `TemplatePublishService`（~250 行）：发布概览、幂等发布、版本冻结与快照哈希生成；
  5. `TemplateBundleService`（~450 行）：配置包导出、预检、导入草稿，规范哈希改用 `BigDecimal` 精确规范化（消除 `L4027` `double`）；
  6. `TemplateT1ImportService`（~350 行）+ `TemplateExcelImportService`（拆出 `ExcelTemplateParser`、`ExcelTemplateWriter`）：外部导入逻辑彻底脱离主 Service；
  7. `EntityCatalogRegistry` + `EntityCatalogSyncService`：收口实体目录内存缓存与启动同步；
  8. `TemplateRebuildService` 迁移至 `module.ops` 并加 `@Profile("ops")`，**禁止删除 `OOS_PC_RPT_CHANGE_LOG`**（改为保留审计记录并追加一条 `TEMPLATE_REBUILD` 事件）。
- **事务落点**：
  - `TemplateBundleService#importBundleToDraft`、`TemplateT1ImportService#importT1Templates`：JSON/Excel 文件解析与结构校验全部在事务外执行，仅批量入库阶段开启 `TransactionTemplate` 短事务；
  - `TemplatePublishService#publishDraft`：先在事务外执行 `TemplateCheckEngine#check`，通过后再开短事务做乐观锁更新 `VERSION_STATE='PUBLISHED'` 与写审计日志。

---

### 4.2 后端样板二：`module.fill`（377 行胖 Controller + 2,627 行上帝 Service 拆解）

#### 重构前痛点
- `MaterialController.java`（377 行）把查询、填报、取数、计算、校验、汇总、审批 7 个域的 27 个端点全堆在一起，且直接写 5000 行异步分发（L190）和批量提报/审核/取数循环（L279-L376）。
- `MaterialFillService.java`（2,627 行，73 个方法）同时承担列表聚合查询、详情拼装、多单位读写、单元格约束校验、公式覆盖失效、实体表动态 SQL、单表冻结以及越权操作审批表的 `reopenCompleted`。

#### 重构后拆分方案与调用链

```mermaid
flowchart LR
    subgraph API["module.fill.api (按读写/批量分离)"]
        C1["MaterialQueryController"]
        C2["MaterialFillController"]
        C3["MaterialBatchController"]
    end
    subgraph App["module.fill.application"]
        S1["MaterialQueryService (只读)"]
        S2["BlockSaveApplicationService"]
        S3["MultiOrgFillService"]
        S4["MaterialLifecycleService"]
        S5["MaterialBatchOrchestrator"]
    end
    subgraph Domain["module.fill.domain"]
        D1["CellConstraintValidator"]
        D2["RowMergeAndOverridePolicy"]
        D3["BlockCompletenessEvaluator"]
    end
    subgraph Infra["module.fill.infra"]
        R1["MaterialInstanceRepository"]
        R2["DimDataRepository"]
        R3["DtlDataRepository"]
        R4["EntityDataRepository"]
    end
    subgraph Facade["对外 Facade / 依赖其他 Facade"]
        F_OUT["FillDataFacade / FillInstanceFacade"]
        F_APPR["ApprovalFacade (module.approval)"]
    end

    C1 --> S1
    C2 --> S2 & S3 & S4
    C3 --> S5
    S2 --> D1 & D2 --> R1 & R2 & R3 & R4
    S3 --> S2
    S4 --> R1 & F_APPR
    S5 --> F_APPR
    F_OUT --> R1 & R2 & R3 & R4
```

- **职责与事务落点**：
  1. **Controller 拆分与瘦身**：
     - 审批相关端点（`/submit`, `/review`, `/withdraw`, `/approval-history`, `/batch-review`, `/batch-submit`）归位 `module.approval.api.ApprovalController`；
     - 取数/计算/汇总端点分别归位 `FetchController`、`CalcController`、`AggregateController`（保持原 URL 路径 `/api/v1/materials/{relUnitGid}/...` **100% 不变**，对外契约零破坏）；
     - `MaterialFillController` 仅保留资料查询、块保存、多单位保存、无业务声明、冻结与重开入口，全部使用强类型 Request/Response Record DTO。
  2. **Service 拆分**：
     - `MaterialQueryService`（~400 行，无事务）：`listMaterials`、`getMaterialDetail`、`getAllBlocksPreview`、`getMultiOrgBlockData`；
     - `BlockSaveApplicationService`（~350 行）：接收手填保存或 `FillDataFacade#saveGeneratedBlockData`（供 `calc`/`fetch`/`excel`/`aggregate` 复用）；**事务边界**：事务外完成 `WriteGuard` 初检、模板读取与 `CellConstraintValidator` 全量单元格约束校验；进入 `TransactionTemplate` 后仅执行行锁校验、批量写表、`bumpInstanceRevision`、标记上级 `dependencyStale` 与写审计日志；
     - `CellConstraintValidator` + `RowMergeAndOverridePolicy`（~400 行，纯 Java 领域类）：把 `normalizeRowValues`、`validateRowConstraints`、`mergeRowData`、`invalidateStaleManualOverrides`、`enforceCellWriteProtection` 彻底剥离 SQL，支持纯内存单元测试；
     - `MaterialLifecycleService`（~220 行）：处理 `setBusinessState`、`setSingleFreeze`、`reviewCopiedAggregation`；原 `reopenCompleted` 改为编排调用 `ApprovalFacade#invalidateAndResetToDraft` + `MaterialInstanceRepository#clearFreezeWithOverride`（同一事务），不再触碰审批表 SQL；
     - `EntityDataRepository`（~280 行）：唯一合法的动态实体表读写口，封装白名单表名校验、列类型转换（`convertEntityColumnValue`）与统一复制/迁移方法，供 `task` 经 `FillDataFacade#copyEntityData` / `migrateEntityData` 调用。

---

### 4.3 前端样板：`MaterialWorkspaceView.vue`（2,180 行）+ `DynamicReportTable` 引擎拆解

#### 重构前痛点
- `MaterialWorkspaceView.vue` 单文件 2,180 行（`template` 746 行 + `script` 1,207 行），内部堆积 113 个响应式变量/计算属性、25 处直连 `api.*`、6 个 `<el-dialog>` + 1 个 `<el-drawer>`（校验结果、来源预览抽屉、提报、取数、汇总、Excel 回导、审批历史），以及单单位/多单位切换、权限矩阵、草稿脏检查全部缠绕在一起。
- `DynamicReportTable.vue`（269 行）+ `HeaderColumnNode.vue`（426 行）直接突变 `props.rows` 内部对象（`row.values[field.fieldCode] = val`），且 `headerTree.ts#formatCellDisplay` 用 `Number(val)` 格式化数字存在大数精度丢失风险。

#### 重构后组件与 Composable 拆分结构

```mermaid
flowchart TD
    VIEW["MaterialWorkspaceView.vue (~280行 布局壳与路由协调)"]
    subgraph Composables["domains/fill/composables/"]
        U1["useMaterialWorkspace.ts (详情加载/切块/切期/乐观锁)"]
        U2["useMultiOrgMode.ts (单/多单位模式切换与行级代填权限)"]
        U3["useDetailFilter.ts (明细筛选与分页)"]
        U4["useWorkspaceDirty.ts (脏行追踪/快捷键保存/离开拦截)"]
    end
    subgraph SubComps["domains/fill/components/"]
        B1["WorkspaceToolbar.vue (状态栏与动作按钮权限收口)"]
        B2["ValidationResultDialog.vue + ValidationSourceDrawer.vue"]
        B3["FetchPreviewDialog.vue (接入异步作业轮询)"]
        B4["AggregateWizardDialog.vue"]
        B5["ExcelImportDialog.vue"]
        B6["SubmitApprovalDialog.vue + ApprovalHistoryDialog.vue"]
    end
    subgraph Engine["components/report-table/ (纯受控通用表格)"]
        T1["DynamicReportTable.vue (派发 cell-patch/bulk-patch，不改 props)"]
        T2["HeaderColumnNode.vue (递归表头外壳)"]
        T3["CellEditor.vue (5类输入控件)"]
        T4["cellPolicy.ts (纯字符串 BigDecimal 格式化)"]
    end
    API["domains/fill/api.ts + types.ts (强类型 API 客户端)"]

    VIEW --> Composables & SubComps & T1
    Composables --> API
    SubComps --> API
    T1 --> T2 --> T3
    T1 --> T4
```

- **关键改造点**：
  1. **受控单向数据流**：`HeaderColumnNode.vue` 与 `DynamicReportTable.vue` 彻底移除 `row.values[field.fieldCode] = val` 原地写入，改为派发不可变补丁事件 `emit('cell-patch', { rowId, fieldCode, value })` / `emit('bulk-patch', CellPatch[])`，由上层 `useWorkspaceDirty` 统一更新本地编辑态并记录脏行键；
  2. **高精度展示格式化**：`cellPolicy.ts` 引入纯字符串十进制格式化器（`formatDecimalString(raw, format, scale)`），对整数部分直接正则加千分位、对 `PERCENT` 用小数点右移两位 + 字符串四舍五入，彻底告别 `Number(val)`；
  3. **工作台弹窗全拆分为按需挂载子组件**：6 个弹窗 + 1 个抽屉仅在 `v-if="visible"` 时挂载并自治其内部状态和 API 请求，将主视图从 2,180 行压降至 **~280 行**、响应式状态从 113 个降至 **< 20 个**；
  4. **同类治理延伸**：`TemplateDesignerDialog.vue`（3,877 行）按相同范式拆分为 10 个 Tab 子组件（`BlockListPane`, `ReportInfoPane`, `FieldDefPane`, `GridCellConfigPane`, `RuleEditorPane`, `FetchPlanPane` 等）+ `useTemplateDesigner.ts`。

---

## 5. 自动化架构守护与工程门禁

重构若无自动化门禁，3 个月内必然劣化回原状。基于现有技术栈建立三层低成本门禁：

### 5.1 后端 ArchUnit 架构规则（引入 `com.tngtech.archunit:archunit-junit5`，`test` scope）

在 `backend/src/test/java/com/pipeline/report/architecture/ArchitectureGuardTest.java` 中固化至少 **7 条可编码硬规则**，随 `mvn test` 强制运行：

| 规则编号 | 架构红线 | ArchUnit 断言核心定义 |
|---|---|---|
| **ARCH-01** | `shared` 绝对纯粹 | `noClasses().that().resideInAPackage("..shared..").should().dependOnClassesThat().resideInAnyPackage("..adapter..", "..kernel..", "..engine..", "..module..")` |
| **ARCH-02** | `engine` 零 Spring/JDBC 依赖 | `noClasses().that().resideInAPackage("..engine..").should().dependOnClassesThat().resideInAnyPackage("org.springframework.jdbc..", "org.springframework.web..", "javax.sql..", "..module..", "..kernel..")` |
| **ARCH-03** | Mock 适配器必须受 Profile 隔离 | `classes().that().resideInAPackage("..adapter.mock..").should().beAnnotatedWith(Profile.class)` |
| **ARCH-04** | 模块间无循环依赖 | `slices().matching("com.pipeline.report.module.(*)..").should().beFreeOfCycles()` |
| **ARCH-05** | 跨模块仅允许访问 `facade` 与公开 DTO | `noClasses().that().resideInAPackage("..module.(*)..").should().dependOnClassesThat().resideInAnyPackage("..module..infra..", "..module..application..", "..module..domain..")`（仅排除本模块内部） |
| **ARCH-06** | SQL 严禁出现在 Controller 与 Domain 层 | `noClasses().that().resideInAnyPackage("..api..", "..domain..").should().dependOnClassesThat().areAssignableTo(JdbcTemplate.class)` |
| **ARCH-07** | 业务层严禁使用 `double`/`Double` 算金额，且外部拉取/POI 解析类禁止方法级 `@Transactional` | 自定义 `ArchCondition`：校验 `module.fetch` 中调用 `ExternalFetchPort` 的方法、以及 `module.excel` 中调用 `XSSFWorkbook` 的方法不得标注 `@Transactional`。 |

### 5.2 前端类型与边界门禁

1. **接入 `vue-tsc --noEmit`**：在 `frontend/package.json` 增加 `"typecheck": "vue-tsc --noEmit"`，并将 `"build"` 升级为 `"vue-tsc --noEmit && vite build"`；按域阶梯开启 `tsconfig.json` 严格选项（先开 `noImplicitAny`、`strictNullChecks`，Wave 4 结束前全量开启 `"strict": true`）。
2. **引入轻量 ESLint 边界规则**（`eslint` + `typescript-eslint` + `eslint-plugin-vue`）：
   - `no-restricted-imports`：
     - 严禁 `src/views/**`、`src/domains/*/components/**`、`src/domains/*/views/**` 直接 `import { api } from '.../api/http'`（只允许各域 `domains/*/api.ts` 引用 `http.ts`）；
     - 严禁 `src/components/report-table/**` 引用 `src/domains/**`、`src/stores/**`、`src/api/**`；
     - 严禁域 A 的内部文件引用域 B 的 `components/` 或 `composables/`（仅允许引用 `domains/B/api` 或 `domains/B/types`）。
   - `@typescript-eslint/no-explicit-any`：新建与重构完成的域设为 `error`，历史未迁文件通过 overrides 暂设为 `warn` 并设阈值逐波归零。
3. **`node --test` 覆盖重点**（零额外测试框架，直接扩展现有 `npm test`）：
   - `cellPolicy.test.ts`：覆盖 18~20 位大金额千分位/百分比字符串格式化、只读与人工覆盖策略优先级；
   - `headerTree.test.ts`：补齐转义斜杠、跨块同名不误合并、引号换行 TSV 矩阵粘贴；
   - `fetchMapping.test.ts` / `aggregatePreview.test.ts`：保留并补充受控 `CellPatch` 脏追踪合并单测。

### 5.3 扩展现有 `tools/index/` 工程治理脚本

复用已有 Python 工具链（`tools/index/check_index.py`、`indexlib.py`），在现有卡片/锚点检查基础上新增 3 个检查函数，接入 `.githooks/pre-commit` 与 CI `--strict`：

1. **`check_table_ownership(rep)`（表归属静态审计）**：
   - 新增配置文件 `tools/index/table_ownership.json` 登记第 3.1 节的 37+1 张表唯一 `owner` 包路径；
   - 扫描 `backend/src/main/java` 中所有 `INSERT INTO / UPDATE / DELETE FROM / MERGE INTO` SQL，凡非 Owner 包写表（以及任何非 `adapter.mock` 类读取 `SYS_MOCK_*`）直接报 `ERROR` 阻断提交。
2. **`check_ddl_consistency(rep)`（三处 DDL + `database/ddl` 一致性校验）**：
   - 校验 `backend/src/main/resources/db/gaussdb` 与 `database/gaussdb` 字节级 100% 一致；
   - 对 `h2` vs `gaussdb + database/ddl` 解析合并后的最终表集合与列名集合（`CREATE TABLE` + `ALTER TABLE ADD COLUMN`），确保两边表名、列名完全对称（堵住 `check_exceptions.json` 盲跳过 V16/V18 的漏洞）。
3. **`check_api_and_config_hygiene(rep)`**：
   - 检查 `application.yml` 自定义 `report.*` 配置键是否在 Java 代码中至少有一处 `@Value`/`@ConfigurationProperties` 引用（杜绝 `async-threshold-rows`、`db-dialect` 再次沦为死配置）；
   - 检查所有 Controller 路由是否登记至功能卡片，且不再新增返回裸 `Map<String, Object>` 的新端点（逐步收口）。

---

## 6. 分波次重构路线图与验收门禁

基于现有 **39 个后端验收测试（11,968 行）** 与 **前端工具单测 + 构建** 形成“安全网”，分 5 个波次渐进交付，每波次结束后主干可编译、可启动、全量测试绿灯：

| 波次 | 核心目标 | 涉及模块 / 文件范围 | 前置依赖 | 主要风险与回滚点 | 强制验收命令 |
|---|---|---|---|---|---|
| **Wave 0**<br>规范与门禁基线 | 1) 建立 `ErrorCode` 分段规范与 `table_ownership.json`；<br>2) 引入 ArchUnit（先以冻结基线/仅守新规模式启用）；<br>3) 扩展 `tools/index/check_index.py` 三项校验；<br>4) 前端补齐 `vue-tsc` 脚本与 ESLint 配置。 | `backend/pom.xml`（仅加 `archunit` test 依赖）、`backend/src/test/.../architecture/`、`tools/index/`、`frontend/package.json` | 无 | **风险**：门禁一次过严阻塞开发。<br>**回滚点**：纯增测试与脚本，零业务改动，随时单提交回退。 | `cd backend && mvn test`<br>`cd frontend && npm test && npm run build`<br>`python3 tools/index/check_index.py -v` |
| **Wave 1**<br>底座、适配器与业务内核收口 | 1) 建 `shared/`、`adapter/port`、`adapter/mock(@Profile)`、`kernel/`；<br>2) 统一 `JsonCodec` 解决大数/BigDecimal 漏网点；<br>3) 清除 `TaskAndVersionService`/`TaskBindingService` 对 `SYS_MOCK_ORG` 直连；<br>4) 迁移 `WriteGuard`、`PeriodResolver`、`AuditLogService` 至 `kernel/`；<br>5) 落地 `AsyncTaskDispatcher` 接入 `async-threshold-rows` 与重启恢复；<br>6) 增强 `GaussDbSchemaMigrator`（checksum + 锁）与 `SqlDialect`。 | `common/`、`adapter/`、`module/job/`、`module/task/PeriodResolver.java`、`TaskAndVersionService.java`、`TaskBindingService.java`、`db/` 同步脚本 | Wave 0 | **风险**：包路径移动引发测试 import 变动与 Bean 注入冲突。<br>**回滚点**：按子任务拆提交（先 Adapter 隔离、再 JsonCodec、再 Kernel），每步绿灯可独立回滚。 | `cd backend && mvn test`<br>openGauss Docker 启动冒烟（`SPRING_PROFILES_ACTIVE=gaussdb` 校验真实迁移与 Mock 隔离）<br>`python3 tools/index/gen_index.py && python3 tools/index/check_index.py -v` |
| **Wave 2**<br>标杆模块拆解与纯引擎抽离 | 1) 抽离无状态 `engine/{formula,dag,header}`；<br>2) 拆解 **`module.template`**（4,114 行上帝类拆为 7 服务 + 校验引擎 + Facade；剥离 `TemplateRebuildService` 至 `module.ops` 并禁删审计日志）；<br>3) 收口 **`module.approval`** 状态机（承接 `reopenCompleted`）；<br>4) 拆解 **`module.fill`**（Controller 按域归位且保持 URL 不变；服务/领域/Repository 拆分；`FillInstanceFacade` 收口 `BLOCK_STATE_JSON`）。 | `module/template/`、`module/approval/`、`module/fill/`、`module/calc/FormulaExpressionEngine.java`、`module/excel/DynamicHeaderExportResolver.java` | Wave 1 | **风险**：`fill` 与 `approval` 联合事务语义、乐观锁 CAS、实体表动态 SQL 回归。<br>**回滚点**：保留原公开 HTTP URL 与返回 JSON 字段兼容；依靠 `ApprovalSeamTest`、`RouteAHardeningTest`、`Cr016*`、`Cr012*` 全套回归验证。 | `cd backend && mvn test`（重点核验全部 39 个测试类 0 失败 + ArchUnit 规则 ARCH-01~06 绿灯）<br>`python3 tools/index/gen_index.py && python3 tools/index/check_index.py --strict` |
| **Wave 3**<br>全量后端迁移与事务纯化 | 1) 重构 `module.calc`（拆出 `CalcOrchestrator`、`ValidationService`、`SourcePreviewService`；拆分事务外计算与短事务落库）；<br>2) 重构 `module.excel`（POI 解析移出 `@Transactional`；拆分导出布局/导入预检/提交）；<br>3) 重构 `module.fetch`、`module.aggregate`、`module.task`、`module.query`（承接 `SystemMetaController` 与 `query-reports`）；<br>4) 全量消除跨表写与核心端点裸 `Map` DTO，接入统一 `AsyncTaskDispatcher`。 | `module/calc/`、`module/excel/`、`module/fetch/`、`module/aggregate/`、`module/task/`、`module/query/` | Wave 2 | **风险**：拆分 `calc`/`excel`/`aggregate` 事务边界时可能改变并发锁顺序或局部失败回滚语义。<br>**回滚点**：逐模块独立 PR 与验收；重点回归 `CalcAndValidateSeamTest`、`Excel*Test`、`UnitAggregationSeamTest`、`FetchExecutionSeamTest`。 | `cd backend && mvn test && mvn package`<br>openGauss Docker 完整端到端冒烟（模板导入→绑定→取数→计算→校验→汇总→导出/回导→审批）<br>`python3 tools/index/check_index.py --strict` |
| **Wave 4**<br>前端模块化与契约对齐 | 1) 重构 `components/report-table/` 为纯受控引擎 + 纯字符串高精度数字格式化；<br>2) 拆分 Pinia 为 `auth`/`context`/`meta` 三个强类型 Store；<br>3) 拆解 `MaterialWorkspaceView.vue`（2,180 行）与 `TemplateDesignerDialog.vue`（3,877 行）；<br>4) 其余视图（`TemplateCenterView`、`DataCompileView`、`BindingSettingView` 等）迁入 `domains/*`；<br>5) 全量开启 `tsconfig` `strict: true` 与 ESLint 边界门禁 `error`。 | `frontend/src/**`、`frontend/tsconfig.json`、`frontend/package.json` | Wave 2（契约稳定后可与 Wave 3 并行启动） | **风险**：受控表格改造影响键盘导航、IME 合成态、多格矩阵粘贴与多单位脏追踪。<br>**回滚点**：按“表格引擎 → 工作台 → 设计器 → 其余页”分 4 个子里程碑验证。 | `cd frontend && npm test && npm run typecheck && npm run build`<br>ESLint 0 error<br>关键交互冒烟（填报/粘贴/多单位/设计器/审批）<br>`python3 tools/index/gen_index.py && python3 tools/index/check_index.py --strict` |

---

## 7. 关键架构决策记录（ADR）与反过度设计说明

### 7.1 关键架构决策记录（5 项核心取舍）

#### ADR-0002：采用“单 Maven 工程模块化分包 + ArchUnit”，不拆分为多 Maven 子模块或微服务
- **备选方案**：A. 拆分为 10+ 个 Maven 子模块；B. 拆分为模板/填报/审批/计算微服务；C. 单工程标准分包 + ArchUnit 强制校验。
- **最终选择**：**方案 C**。
- **理由**：当前后端主代码仅 21,627 行，属于中小规模高内聚领域系统；报表的填报、计算、校验、审批、汇总强依赖同一数据库的 ACID 事务（如退回失效旧轮次并重置实例状态、保存后同事务写 `CHANGE_LOG`）。多 Maven 模块在当前体量下会显著增加构建与 DTO 透传成本，而单工程 + `module.<domain>.facade` + ArchUnit 即可获得 90% 以上的物理边界收益。

#### ADR-0003：坚持 Spring JDBC + 薄 Repository 封装，不引入 MyBatis-Plus / JPA
- **备选方案**：A. 迁移至 MyBatis-Plus 或 Spring Data JPA；B. 保留 Spring `JdbcTemplate` / `NamedParameterJdbcTemplate`，按表归属抽象薄 Repository + `SqlDialect`。
- **最终选择**：**方案 B**。
- **理由**：本系统大量依赖 openGauss JSONB 读写、部分唯一索引 CAS 更新、`FOR UPDATE` 精确行锁以及 `ADR 0001` 定义的动态实体物理表（列集合来自 `entity-catalogs.json` 与 `INFORMATION_SCHEMA`），JPA/ORM 对动态表名和 JSONB 局部更新反而是阻力。只需将散落在 Service 中的 SQL 下沉到按 Owner 划分的 Repository，即可兼顾透明性能与可测试性。

#### ADR-0004：纯化 `engine` 层（公式/DAG/表头），与 Spring/JDBC 彻底解耦
- **备选方案**：A. 继续将 DAG 与 AST 逻辑留在 `CalcAndValidateService` 中；B. 抽离零框架依赖的 `engine` 包。
- **最终选择**：**方案 B**。
- **理由**：公式解析、空值策略、跨期循环依赖检测、动态多级表头展开是整个报表系统算法复杂度最高、回归成本最贵的部分。将其纯化为纯 Java 无状态引擎，能把单元测试从秒级 Spring Boot 启动降至毫秒级纯单测，并被 `template`（发布前校验）、`calc`（运行时求值）、`excel`（动态表头导出）共同复用。

#### ADR-0005：同步与异步复用同一 `AsyncTaskHandler`，以数据库轻量作业表取代引入外部 MQ/调度中间件
- **备选方案**：A. 引入 RabbitMQ/Kafka + XXL-JOB 处理大明细异步任务；B. 保留 `OOS_PC_RPT_ASYNC_JOB` 表 + Spring 有界线程池，建立统一 `AsyncTaskDispatcher` + `AsyncTaskHandler` 接口。
- **最终选择**：**方案 B**。
- **理由**：监审报表属于企业内部低并发、单批次中大数据量（5,000~100,000 行）的批处理场景，核心痛点是“同一套业务既要支持小表同步返回、又要支持大表异步追踪，且不能写两份逻辑”。通过统一 `AsyncTaskHandler` 接口与启动期孤儿任务恢复，零新增运维中间件即可完整解决同步/异步一致性与可观测性问题。

#### ADR-0006：前端采用“按域垂直分目录 + 受控表格引擎 + 3 个薄 Pinia Store”，不引入重型状态机或第三方商业表格
- **备选方案**：A. 引入 XState / 重型全局 Pinia Store 接管工作台所有状态，或替换 `el-table` 为 AG-Grid/VxeTable；B. 保留 Element Plus + Pinia，将 `DynamicReportTable` 改造为严格受控组件，用域级 `composables` 拆解巨型视图。
- **最终选择**：**方案 B**。
- **理由**：现有 `DynamicReportTable` 已针对业务定制了多级表头、单元格级策略覆盖、IME 防误触导航、Excel TSV 矩阵粘贴与按需单格挂载编辑器（性能已做过按列缓存优化）。其真正痛点仅在于“原地突变 props”和“未从巨型视图中剥离业务状态”。做受控化与组件拆分即可解决 95% 的维护难题，避免推倒重做带来的交互回归。

---

### 7.2 本次“明确不做”的事项清单（反过度设计边界）

为确保重构在未上线窗口期内高确定性落地，以下事项**明确列入 Out of Scope**：

1. **不做微服务拆分与服务治理引入**（无 Nacos/Gateway/OpenFeign/分布式事务 Seata）。
2. **不更换核心技术栈**（不换 MyBatis-Plus/JPA，不引入 Redis 分布式缓存，不引入 MQ，不替换 Element Plus 表格底座）。
3. **不推倒重做现有 REST URL 路径与前端路由结构**（保持 `/api/v1/...` 路径语义稳定，重点升级内部 DTO 强类型与后端代码分层，降低联调与 39 个现有验收测试的迁移成本）。
4. **不做过度抽象的通用 DDD 聚合根/事件总线/CQRS 读写分离库**（同库同事务的 `Facade + Repository + 领域服务` 足够清晰，禁止为简单 CRUD 强行套多层 Factory/Assembler/Converter 样板代码）。
5. **不修改已冻结的业务口径与需求规则**（如 4 写 3 空策略、三岗互斥规则、AT64 标记待更新不改上级修订、AT66 单表重开冻结豁免均严格保持原语义，仅理顺代码归属与实现清晰度）。
6. **不合并或重写 V1~V18 历史迁移脚本的内容语义**（在未上线阶段仅做三处同步治理与新增规范迁移；若团队决定在正式上线前做一次基线 Squash，应作为独立 DBA 专项评审执行，不与代码架构重构耦合）。
