# 天然气管输定价成本监审报表系统 · 终版架构优化与代码重构实施蓝图

- **文档状态**：架构评审委员会终审定稿（可直接作为 Wave 0～Wave 4 编码与验收依据）
- **定稿日期**：2026-12-23
- **代码基线**：`HEAD (75a21cf)`
- **融合来源**：以 **方案 A（Codex）** 的源码实证、并发锁序协议与安全边界为底稿，深度融合 **方案 B（Antigravity）** 的五层职责切分、显式状态机、异步进度追踪、大组件拆解与三层门禁设计，并修正评审查实的全部偏差。
- **核心原则**：**先封堵错误数据交付与并发穿透风险，再按业务域小步迁移**。严格保留现有核心技术栈（Java 17 + Spring Boot 3.3.5 + Spring JDBC + POI 5.3.0 + openGauss/H2；Vue 3 + TypeScript + Element Plus + Pinia + Vite），保持对外 `/api/v1/...` 路由路径与冻结业务口径（`docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md`）零破坏，未决业务项（`Q07` 舍入、`Q15` 批量与性能、`Q17` 日志留存期）不擅自篡改业务语义。

---

## 1. 全量扫描摘要与现状架构诊断

### 1.1 后端代码规模、超长热点与双向耦合（经源码 AST 实证校准）

全后端共 **48 个主 Java 文件（21,627 行）**、**39 个集成/验收测试文件**、**88 个 HTTP 端点**、**49 处 `@Transactional`** 与 **404 处 `jdbcTemplate.` 直接调用**，当前 **0 个独立 Repository 类**：

| 现有包 | 文件数 | 物理行数 | `@Transactional` | `jdbcTemplate.` | 直接导入的其他业务包 / 关键问题 |
|---|---:|---:|---:|---:|---|
| 根包 | 1 | 13 | 0 | 0 | `ReportSystemApplication`（已开启 `@EnableAsync`） |
| `adapter` | 6 | 596 | 0 | 4 | 反向导入 `common`；3 个 `Mock*Adapter` 均无 `@Profile` 隔离 |
| `common` | 14 | 1,012 | 0 | 10 | 导入 `adapter`；`WriteGuardService` 直查 8 张业务表，`SystemMetaController` 直查资源表 |
| `module.template` | 7 | 6,770 | 12 | 151 | 导入 `calc`、`job`、`task`（`TemplateRebuildService` 反向耦合 `task` 并物理删 12 表） |
| `module.fill` | 2 | 3,004 | 7 | 51 | 导入 `aggregate`、`approval`、`calc`、`fetch`、`job`、`query`、`task`、`template` 全家桶 |
| `module.calc` | 2 | 2,598 | 3 | 17 | 导入 `approval`、`fill`、`task`、`template` |
| `module.task` | 4 | 2,207 | 15 | 96 | 导入 `fetch`、`job`、`template`；2 个 Service 直接 SQL 查询 `SYS_MOCK_ORG` |
| `module.excel` | 3 | 2,180 | 4 | 6 | 导入 `fill`、`job`、`query`、`task`、`template` |
| `module.fetch` | 3 | 1,440 | 4 | 30 | 导入 `fill`、`job`、`task`、`template`（另含 1 处 `TransactionTemplate` 正向样板） |
| `module.approval` | 1 | 507 | 3 | 23 | 导入 `job`、`task` |
| `module.aggregate` | 1 | 494 | 1 | 6 | 导入 `approval`、`calc`、`fill`、`job`、`task`、`template` |
| `module.job` | 3 | 466 | 0 | 9 | `JobAndAuditController` 反向混入 `query` 与 `ExternalFetchAdapter` |
| `module.query` | 1 | 340 | 0 | 1 | 导入 `template`（只读查询） |

#### 超长类 Top 10 与超长方法 Top 10（`indexlib.py#parse_java` 精确口径）

| 排名 | 超长类（占全后端主代码 **72.8% / 15,749 行**） | 行数 | 超长方法（`类#方法` 及精确起止行） | 行数 |
|---:|---|---:|---|---:|
| 1 | `module/template/TemplateService.java` | 4,114 | `ExcelService#previewImport` (`L901-L1560`) | 660 |
| 2 | `module/fill/MaterialFillService.java` | 2,627 | `TemplateExcelImportService#previewExcel` (`L172-L658`) | 487 |
| 3 | `module/calc/CalcAndValidateService.java` | 2,086 | `TemplateService#checkDraft` (`L1398-L1823`) | 426 |
| 4 | `module/excel/ExcelService.java` | 1,932 | `FetchExecutionService#previewFetch` (`L79-L492`) | 414 |
| 5 | `module/task/TaskBindingService.java` | 1,330 | `MaterialFillService#saveBlockData` (`L851-L1149`) | 299 |
| 6 | `module/template/TemplateExcelImportService.java` | 1,048 | `ExcelService#renderMaterialSheet` (`L589-L880`) | 292 |
| 7 | `module/fetch/FetchExecutionService.java` | 779 | `CalcAndValidateService#evalAst` (`L979-L1264`) | 286 |
| 8 | `module/template/EntityCatalogSyncService.java` | 681 | `TemplateService#evaluateOrApplyBundle` (`L3464-L3739`) | 276 |
| 9 | `module/fetch/FetchProfileService.java` | 604 | `MaterialFillService#listMaterials` (`L49-L320`) | 272 |
| 10 | `module/template/TemplateRebuildService.java` | 548 | `TemplateService#convertSingleT1Block` (`L2040-L2294`) | 255 |

#### 7 对包级直接双向依赖与跨表写热点
- **7 对包级直接双向边**：
  1. `common ↔ adapter`：`WriteGuardService:3-4` ↔ `MenuAuthAdapter:3`、`MockMenuAuthAdapter:3-5`；
  2. `fill ↔ aggregate`：`MaterialController:7` ↔ `UnitAggregationService:8`；
  3. `fill ↔ calc`：`MaterialController:9` ↔ `CalcAndValidateService:6`；
  4. `fill ↔ fetch`：`MaterialController:10`、`MaterialFillService:8` ↔ `FetchExecutionService:7`；
  5. `calc ↔ template`：`CalcAndValidateService:8` ↔ `TemplateService:6`；
  6. `task ↔ fetch`：`TaskAndVersionService:5` ↔ `FetchExecutionService:9`；
  7. `task ↔ template`：`TaskBindingService:7` ↔ `TemplateRebuildService:8`。
- **跨表越权写热点**：`OOS_PC_SOURCE_IND_REL_UNIT` 被 **7 个服务**直接 `UPDATE`；`OOS_PC_RPT_APPROVAL_ROUND` 被 **5 个服务**直接写；`OOS_PC_RPT_EXECUTION` 被 **5 个服务**直接写；`OOS_PC_RPT_APPROVAL_ACTION` 与 `OOS_PC_RPT_EXEC_STAGE` 各被 **3 个服务**直接写。

### 1.2 前端规模与复杂度分布

`frontend/src/` 下共 31 个文件（`.vue/.ts/.css`），剔除 3 个 `.test.ts` 后共 **28 个非测试源码文件（14,686 行，其中 24 个 `.vue/.ts` 业务文件 14,047 行、`vue-shim.d.ts` 6 行、3 个 `.css` 633 行）**。全文 `\bany\b` 命中 **511 次**，直调 `api.(get|post|put|patch|delete|request)` **107 处**（视图 96 处 + `stores/session.ts` 11 处）；`tsconfig.json` 中 `"strict": false`，无 `vue-tsc` 构建门禁与 ESLint 约束：

| 排名 | 巨型视图组件（相对 `frontend/src/views/`） | 总行数 | `any` 词次 | `api.*` 调用 | `ref`/`reactive` / `computed` | 主要职责混杂现象 |
|---:|---|---:|---:|---:|---|
| 1 | `template/TemplateDesignerDialog.vue` | 3,877 | 163 | 10 | 39 / 34 | 10 个配置页签 + 8 个子弹窗、版本装载/草稿保存/校验/发布全堆单文件 |
| 2 | `fill/MaterialWorkspaceView.vue` | 2,180 | 68 | 26 | 54 / 57 | 期间/多单位切换、草稿引用脏追踪、取数/汇总/回导/导出/审批 6 弹窗 + 1 抽屉 |
| 3 | `template/TemplateCenterView.vue` | 1,470 | 40 | 16 | 46 / 11 | Excel 导模、配置包导入导出、T1 导入、自定义报表类型、版本历史 |
| 4 | `fill/DataCompileView.vue` | 826 | 30 | 8 | 21 / 13 | 筛选列表、导出、冻结、批量提报/批审/批量取数（漏传分份期间） |
| 5 | `task/BindingSettingView.vue` | 777 | 18 | 11 | 23 / 10 | 目录登记、首次绑定、校验/代填开关、换版预检与迁移范围 |

### 1.3 分级问题诊断清单（P0 / P1 / P2）

#### P0 — 数据交付错误、并发穿透与生产安全红线（Wave 0～Wave 1 必须封堵）

| 编号 | 类别 | 精确源码证据 | 风险后果与根治要求 |
|---|---|---|---|
| **P0-01** | 分份明细全量 CSV 错期交付 | `MaterialWorkspaceView.vue:1094-1101` 读详情带 `periodKey`，但 `L1800-L1802` `exportCsv()` 跨页拉取仅传 `{ blockKey, pageNum, pageSize: 5000 }` 未传 `periodKey`；后端 `MaterialController:64-74 -> PeriodResolver:112-119,136` 对空 `periodKey` 回退任务末年。 | 用户在分份资料非末年（如 2023/2024 年）导出多页明细 CSV 时，**实际导出的是末年（2025 年）数据**。必须透传当前 `activePeriodKey` 并校验每页返回期别与 `dataRev` 一致。 |
| **P0-02** | 查询资料全量 CSV 静默少行 | `QueryMaterialPanel.vue:327-328` 请求 `POST /materials/{relUnitGid}/query?includeAllRows=true` 并取 `full.allMatchedRows ?? full.rows`；但 `MaterialController:60-61` 硬编码传 `false`，`QueryReportService:281,294` 不生成 `allMatchedRows`。 | 超过 1 页（默认 20 行）时静默退回当前页数据并提示“已导出 20 条记录”。必须提供受控服务端流式/限量全量 CSV 导出或分页完整性校验，禁止残缺数据冒充全量成功。 |
| **P0-03** | 保存与提报/冻结 MVCC 并发写穿透 | `MaterialController:260,328` 在事务外计算 `hasData`；`ApprovalService:225-244` 更新轮次 `ROUND_REV` 后按主键 `WHERE REL_UNIT_GID = ?` 更新实例且不改 `DATA_REV`；`MaterialFillService:1358,1372` 末尾才 `FOR UPDATE` 实例并仅比对 `DATA_REV`。 | 保存先过 `WriteGuard` 初检，提报或单表冻结先提交后，滞后的保存因 `DATA_REV` 未变仍可命中更新，**将已处于只读审核态/冻结态的报表静默改写**。必须统一按 `REL_UNIT_GID` 升序加行锁并在锁后二次复核节点、冻结、`hasData` 与修订。 |
| **P0-04** | 生产环境身份伪造与 Mock 泄露 | `MockOrgAdapter:10`、`MockMenuAuthAdapter:12`、`MockExternalFetchAdapter:12` 均无 `@Profile`；`TaskAndVersionService:52`、`TaskBindingService:477,481` 直查 `SYS_MOCK_ORG`；`frontend/src/api/client.ts:9-12` 默认发 `X-User: admin`。 | 切生产 `gaussdb` 时仍装配 Mock Bean 且直查不存在的 `SYS_MOCK_ORG` 崩溃。必须实施 `gaussdb`（生产禁 Mock，缺真实实现 Fail-Fast）与 `gaussdb,demo`（高斯演示）正交 Profile 隔离，彻底清零业务 SQL 中的 `SYS_MOCK_*`。 |
| **P0-05** | 在线暴露全库删除入口且物理删审计日志 | `TemplateController:85-89` 在线暴露 `/templates/rebuild-entity-templates`；`TemplateRebuildService:324-362` 直接物理 `DELETE` 含 `OOS_PC_RPT_CHANGE_LOG`（`L341,L360`）、`OOS_PC_RPT_APPROVAL_ACTION`（`L333,L347`）在内的 12+ 张表，并反向依赖 `TaskBindingService`。 | 违反监审审计日志不可篡改底线，且在线暴露高危毁灭性路由。必须迁入 `@Profile("ops") module.ops`（在线环境零注册），并确立业务期 `CHANGE_LOG` 严格 `Append-Only` 红线。 |
| **P0-06** | 19 位 GID 与高精度数值边界失真 | 1) `WebConfig:49-52` 仅注册 `Long -> String`，而 `TaskBindingService:445-447` `frozenBlockers` 等直接把 JDBC `NUMERIC(19)` 返回的 `BigDecimal` 放入响应 Map 输出裸数字；<br>2) `JsonUtils:18-21` 维护独立静态 `ObjectMapper`（无 `Long -> String`，且 `TaskBindingService:754` 换版迁移误调普通 `parseMap` 而非 `parseMapExact`）；<br>3) `TemplateService:4027` 哈希规范化经 `double`；前端 `headerTree.ts:166-176` `formatCellDisplay` 经 `Number(val)` 格式化。 | 19 位 Snowflake GID 在 openGauss 驱动下返回 `BigDecimal` 导致前端 `JSON.parse` 截断；超 15~16 位大金额在换版迁移或前端千分位/百分比渲染时精度丢失。必须统一 `JsonCodec`、强类型转换 GID 为字符串、前端改用纯字符串十进制格式化。 |

#### P1 — 架构高耦合、长事务与双库漂移（Wave 1～Wave 4 核心治理项）

| 编号 | 影响域 | 精确源码证据与治理要点 |
|---|---|---|
| **P1-01** | `common/` 污染与跨表多写 | `WriteGuardService`（`common/`）直查 8 表并硬编码 `WRITABLE_NODES`；`SystemMetaController`（`common/`）直查 `OOS_PC_RPT_RESOURCE`；`MaterialFillService#reopenCompleted`（`L1256-1324`）越权直写审批轮次与动作表；`BLOCK_STATE_JSON` 被 3 个服务各自拼接。须下沉 `kernel.guard`、归还审批状态机至 `module.approval`、收口实例更新至 `FillInstanceFacade`。 |
| **P1-02** | 长事务包裹重 I/O 与内存计算 | `ExcelService#previewImport`（`L899`）在 `@Transactional` 内解压解析最大 20MB `XSSFWorkbook`；`CalcAndValidateService`（`L60,L389`）全表跨期求值与落库同处单事务。须改为“事务外解析/快照求值 → `TransactionTemplate` 短事务持锁复核落库”。 |
| **P1-03** | 批量取数期间缺失与异步能力割裂 | `application.yml:20` `async-threshold-rows: 5000` 从未读取；`DataCompileView.vue:655` 与 `MaterialController:358` `batchFetch` 硬编码 `periodKey=null` 导致分份批取报错且大表同步阻塞；`AsyncJobService:59-67` 进度写死 `10% -> 100%` 且无重启孤儿任务对账恢复。 |
| **P1-04** | 幂等回放早于权限守卫 | `FetchExecutionService:509-511` 与 `ExcelService:1591-1593` 对 `COMMITTED` 状态的幂等返回均早于 `writeGuard`，须统一先鉴权（校验菜单与管辖单位）再处理幂等回放。 |
| **P1-05** | Controller 编排与裸 `Map` 泛滥 | `MaterialController`（377 行）堆积 7 个域 27 个端点与批量循环；`JobAndAuditController:61-89` 混入查询报表与单位过滤；全后端除 `ExcelController.MergedExportRequest` 外入参几乎全为裸 `Map<String, Object>`。 |
| **P1-06** | 双库唯一约束退化与迁移器薄弱 | 高斯 `UK_REL_UNIT_NEW_LINK`（`V2:79`）、`UK_RPT_TMPL_COMMON_CODE`（`V3:777`）、`UK_RPT_ROUND_OPEN`（`V3:837`）为部分唯一索引，H2 中退化为非唯一普通 `INDEX`；`h2/V16,V18` 与 `database/ddl/V16,V18` 存在差异；`GaussDbSchemaMigrator:58-66` 执行连接与记账连接分离且无脚本 Checksum 校验；`report.db-dialect` 与 `SYS_MOCK_ORG_TRANSFER` 悬空未用。 |
| **P1-07** | 前端表格原地改 `props` 与状态膨胀 | `DynamicReportTable.vue:200-201` 与 `HeaderColumnNode.vue:315-318` 直接执行 `row.values[field.fieldCode] = val` 原地突变 `props.rows`；`stores/session.ts` 混放会话上下文与设计器缓存；`TemplateDesignerDialog`（3,877 行）与 `MaterialWorkspaceView`（2,180 行）严重超载。 |

#### P2 — 规范一致性与工具链盲区（随波次同步清零）

- **P2-01（启动期特定报表硬编码）**：`TemplateService#ensureTable49PresetStructure`（`L418-L470`）在 `ApplicationReadyEvent` 中硬编码匹配 `COST_0e182f78_S25`/`S19`/`%4-9%社会保险%` 修改草稿表，应剥离为一次性数据迁移或独立维护命令，保持通用模板引擎纯净。
- **P2-02（散落错误码字符串）**：全后端散落 50+ 处手写错误码字符串（如 `EXPIRED` vs `PREVIEW_EXPIRED`、`DUPLICATE_KEY` vs `DUPLICATE_CODE`），`GlobalExceptionHandler:16-22` 仅硬编码分派 10 个码。
- **P2-03（静态门禁与索引脚本盲区）**：后端缺 ArchUnit 守护；前端缺 `vue-tsc`/`eslint` 且 `npm test` 仅匹配 `src/utils/*.test.ts`；`tools/index/indexlib.py:294-319,417-423,448-453` 未识别变量 URL、列内联 `PRIMARY KEY` 与 `DROP INDEX`（导致 `db.md` 漏标 `OOS_PC_RPT_CUSTOM_TYPE` 主键并重复列出旧版 `UK_ACC_ENT_RECORD`）。

### 1.4 现状正向设计资产（重构必须保留，严禁误伤）

1. **取数预览短事务样板**：`FetchExecutionService:193-234,463-477` 已在事务外完成分页拉取与完整性校验，仅用 `TransactionTemplate` 分批（500 行）写暂存表。
2. **核心计算精确十进制与 Excel 导出 15 位保护**：`DecimalUtils`、`FormulaExpressionEngine`、`CalcAndValidateService` 全程采用 `BigDecimal`；`ExcelService:1762-1768` **已具备 `bd.precision() > 15` 自动转 `toPlainString()` 文本无损导出的保护逻辑**，重构迁类时原样保留并补单测守护。
3. **基于动作快照的取数资格派生**：`ApprovalService:73-127` 严格依据本轮真实 `PASS` 动作快照比对 `tmplVersionGid`、`bindingRev`、`dataRev` 与 `businessState`，不盲信摘要布尔列，以及三岗互斥（填报与初审可兼任，复核人排除本轮全部提报人与通过审核人，`L297-L307`）语义完全准确，必须完整继承。

---

## 2. 目标标准架构蓝图

### 2.1 后端单工程模块化分层目录树

保持 `backend/pom.xml` 单一 Maven 工程，废除扁平混杂的 `common/`，建立职责单向、无概念重叠的六层顶层结构：

```text
backend/src/main/java/com/pipeline/report/
├── ReportSystemApplication.java
├── bootstrap/                           # 【应用装配层】Spring 配置、拦截器、线程池、迁移器、JobHandler 注册
│   ├── WebMvcAndSecurityConfig.java     # CORS、X-User/受信主体拦截器、POI 安全阈值
│   ├── JacksonAndAsyncConfig.java       # 统一 ObjectMapper 定制、有界线程池 taskExecutor
│   └── GaussDbSchemaMigrator.java       # @Profile("gaussdb") 同连接迁移 + SHA-256 Checksum 校验
├── shared/                              # 【纯技术共享层】零业务表、零 adapter/kernel/module 依赖
│   ├── api/                             # ApiResponse<T>, PageResult<T>, ValidationIssue
│   ├── error/                           # ErrorCode(带号段/HttpStatus/retryable枚举), BizException, GlobalExceptionHandler
│   ├── identity/                        # CurrentUser, UserContext (纯值对象与 ThreadLocal)
│   ├── value/                           # DecimalUtils, SnowflakeIdGenerator, GidCodec
│   └── jdbc/                            # JsonCodec(统一 ObjectMapper), BatchQuery, JdbcDialectHelper
├── adapter/                             # 【外部系统防腐层】Port 接口 + 按 Profile 隔离的 Adapter 实现
│   ├── port/                            # OrgPort, MenuAuthPort, ExternalFetchPort (仅依赖 shared)
│   ├── mock/                            # @Profile({"local","demo"}) MockOrgAdapter, MockMenuAuthAdapter, MockExternalFetchAdapter
│   └── real/                            # @Profile("prod") 真实外部系统适配器接入位
├── engine/                              # 【无状态纯领域算法引擎】零 Spring/JDBC/POI/UserContext 依赖，毫秒级纯单测
│   ├── formula/                         # FormulaExpressionEngine, AstEvaluator, RuleDependencyGraph
│   ├── period/                          # PeriodRuleCalculator (纯期间计算、跨期相对偏移解析)
│   └── grid/                            # HeaderAssembler, DynamicHeaderExportResolver, CellPolicyEvaluator
├── kernel/                              # 【业务横切内核层】跨业务域共享的守卫、周期解析、执行台账、异步作业与审计
│   ├── guard/                           # WriteGuardService, MaterialContextReader(只读投影), WritePolicy, ChangeOrigin
│   ├── period/                          # PeriodResolver, MaterialPeriod (基于只读任务/目录元数据解析)
│   ├── execution/                       # ExecutionLedgerService, ExecutionRepository (统一管 EXECUTION/STAGE/SOURCE)
│   ├── asyncjob/                        # AsyncTaskDispatcher, AsyncTaskHandler, ProgressReporter, AsyncJobRecoveryRunner
│   └── audit/                           # AuditLogService, AuditLogRepository (严格 Append-Only 写 CHANGE_LOG)
└── module/                              # 【业务域模块层】按 37 张表唯一 Owner 垂直高内聚，跨模块仅走 facade/
    ├── template/                        # 模板主档、版本草稿、校验、发布、T1/Excel 导模、配置包、实体目录同步
    ├── task/                            # 监审任务、任务范围、数据版本、资料目录、绑定、编报范围、换版迁移
    ├── approval/                        # 整表审批状态机、轮次、动作事实、取数资格评估、已办结重开
    ├── fill/                            # 资料实例主表(含修订/冻结/块状态原子更新)、维度/JSON明细/实体物理表读写
    ├── fetch/                           # 取数方案主档与锁定路由、外部取数预检与原子提交
    ├── calc/                            # 快照加载、公式计算与整表校验编排、不通过来源分页联查
    ├── aggregate/                       # 跨单位维度汇总候选预检、执行与联动重算
    ├── excel/                           # 标准/展示/合并/查询工作簿流式导出、标准 Excel 预检与回导提交
    ├── query/                           # 工作台列表/详情受控只读投影、查询类资料、动态查询报表、系统元数据查询
    └── ops/                             # @Profile("ops") 离线受限运维工具（隔离原 TemplateRebuildService，不删除审计日志）
```

#### 单模块内部标准结构与“反样板接口”克制准则
以核心复杂模块 `module/fill/` 为例：
```text
module/fill/
├── facade/          # 跨模块唯一公开 Java 接口与不可变契约 DTO（如 FillInstanceFacade, FillDataFacade）
├── web/             # REST Controller + 强类型 Request/Response Record（仅做参数校验、转换与调 application）
├── application/     # 用例编排服务（控制“事务外准备 + TransactionTemplate 短事务持锁落库”）
├── domain/          # 纯业务规则与策略（如 CellConstraintValidator, RowChangePlanner，不注入 JdbcTemplate）
└── infra/           # 具体 JDBC 数据访问类（如 MaterialInstanceRepository, DimDataRepository, EntityDataRepository）
```
- **三条克制铁律**：
  1. **拒绝 `IXxxRepository + XxxRepositoryImpl` 双文件样板**：`infra/` 下直接定义具体类供本模块 `application/` 注入；全工程仅在 `adapter/port/`、`module/*/facade/`、`kernel/asyncjob/AsyncTaskHandler` 及确有多实现策略处定义 `interface`；
  2. **轻量模块按需建包**：如 `module/query/` 无领域写状态则仅保留 `web / application / infra`，`module/ops/` 仅保留 `web / application`，严禁为凑齐 5 层创建空目录；
  3. **禁止同一领域双包分裂**：审批领域完整归属 `module.approval`，资料实例完整归属 `module.fill`，`kernel/` 绝不复制第二套 `approval` 或 `material` 领域服务。

### 2.2 编译期允许依赖矩阵与解环顺序

```mermaid
flowchart TD
    BOOT["bootstrap (装配 / 拦截器 / 迁移器)"]
    subgraph WebAndModules["业务模块层 (module.* — 跨模块仅允许依赖对方 facade)"]
        QUERY["query (受控只读投影 / 查询报表 / 元数据)"]
        EXCEL["excel"]
        AGG["aggregate"]
        CALC["calc"]
        FETCH["fetch"]
        TASK["task"]
        FILL["fill (实例主表 + 三种业务行存储)"]
        APPR["approval (审批状态机 + 轮次/动作 + 资格)"]
        TMPL["template (模板定义 + 实体目录)"]
        OPS["ops (@Profile ops 离线维护)"]
    end
    subgraph Core["横切内核与纯算法引擎"]
        KERNEL["kernel.* (guard / period / execution / asyncjob / audit)"]
        ENGINE["engine.* (formula / period / grid 纯函数)"]
    end
    subgraph Base["防腐端口与技术底座"]
        PORT["adapter.port (OrgPort / MenuAuthPort / ExternalFetchPort)"]
        ADAPTER_IMPL["adapter.mock (@Profile local,demo) / adapter.real"]
        SHARED["shared.* (api / error / identity / value / jdbc)"]
    end

    BOOT --> WebAndModules & KERNEL & ADAPTER_IMPL & SHARED
    QUERY --> TMPL & FETCH & PORT & KERNEL & ENGINE & SHARED
    EXCEL --> FILL & TMPL & QUERY & KERNEL & ENGINE & SHARED
    AGG --> FILL & CALC & APPR & TMPL & KERNEL & ENGINE & PORT & SHARED
    CALC --> FILL & APPR & TMPL & KERNEL & ENGINE & PORT & SHARED
    FETCH --> FILL & TMPL & KERNEL & ENGINE & PORT & SHARED
    TASK --> FILL & APPR & FETCH & TMPL & KERNEL & PORT & SHARED
    FILL --> APPR & TMPL & KERNEL & ENGINE & PORT & SHARED
    APPR --> KERNEL & PORT & SHARED
    TMPL --> KERNEL & ENGINE & SHARED
    OPS --> TMPL & TASK & KERNEL & SHARED
    KERNEL --> ENGINE & PORT & SHARED
    ENGINE --> SHARED
    PORT --> SHARED
    ADAPTER_IMPL -.实现.-> PORT
```

| 层 / 模块 | 允许依赖的业务模块 `facade`（除 `shared`、`engine`、`adapter.port`、`kernel` 外） | 严禁依赖（编译期 ArchUnit 红线） |
|---|---|---|
| `shared.*` | 无 | `adapter.*`、`engine.*`、`kernel.*`、`module.*`、任何业务表 SQL |
| `adapter.port` | 无（仅 `shared.identity/value/error`） | `adapter.mock/real`、`kernel.*`、`module.*` |
| `adapter.mock` | `adapter.port`、`shared.*`（仅允许访问 `SYS_MOCK_*` 三表） | 任何 `module.*`；严禁无 `@Profile({"local","demo"})` |
| `engine.*` | 无（仅 JDK 与 `shared.value/error`） | Spring、JDBC、POI、`UserContext`、`adapter.*`、`kernel.*`、`module.*` |
| `kernel.*` | 无（`guard` 通过内部只读 SQL 投影装入实例上下文，可写节点常量由 `guard` 契约枚举定义并与 `approval` 对齐） | 任何 `module.*` 具体实现、任何业务表写操作（`execution`/`asyncjob`/`audit` 仅写各自横切台账表） |
| `module.template` | 无（零下游业务域依赖） | `task`、`approval`、`fill`、`fetch`、`calc`、`aggregate`、`excel`、`query` |
| `module.approval` | 无（纯底层审批状态机与资格计算域） | `fill`、`task`、`calc`、`aggregate`、`fetch`、`excel` |
| `module.fill` | `template.facade`、`approval.facade` | `task`、`fetch`、`calc`、`aggregate`、`excel`、`query`；禁止直写 `APPROVAL_*` 表 |
| `module.fetch` | `template.facade`、`fill.facade` | `task`（版本兼容检查改由 `task` 调 `fetch.facade` 或传入快照）、`calc`、`aggregate` |
| `module.task` | `template.facade`、`fetch.facade`、`fill.facade`、`approval.facade` | 直查 `SYS_MOCK_ORG`；直写业务数据表、实例表或审批轮次表 |
| `module.calc` | `template.facade`、`fill.facade`、`approval.facade` | `aggregate`、`excel`、`fetch`；禁止直接 `UPDATE OOS_PC_SOURCE_IND_REL_UNIT` |
| `module.aggregate` | `template.facade`、`fill.facade`、`approval.facade`、`calc.facade` | 直接修改实例表或复制下级明细行 |
| `module.excel` | `template.facade`、`fill.facade`、`query.facade` | 其他域反向依赖 POI 类；绕过 `WriteGuard` 提交导入 |
| `module.query` | `template.facade`、`fetch.facade` 及已登记的受控只读 SQL 投影 | **任何 `INSERT / UPDATE / DELETE / MERGE` DML 语句** |

- **无痛解环顺序**：
  1. 下沉 `CurrentUser`/`UserContext` 至 `shared.identity`，`WriteGuardService` 迁入 `kernel.guard`，断开 `common ↔ adapter`；
  2. 抽离 `FormulaExpressionEngine` 与 DAG 图算法至 `engine.formula`，`PeriodResolver` 下沉至 `kernel.period`，`TemplateRebuildService` 迁入 `module.ops`，一举断开 `calc ↔ template`、`task ↔ fetch`、`task ↔ template` 三条环；
  3. 将 `MaterialController` 按端点职责拆归 `query`、`fill`、`fetch`、`calc`、`aggregate`、`approval` 六个 Controller（**保留原 `/api/v1/materials/...` URL 一字不变**），并将 `listMaterials/getMaterialDetail` 只读组装迁入 `module.query`，彻底断开 `fill ↔ {aggregate, calc, fetch}` 三条环。

### 2.3 前端垂直领域架构与状态收口

```text
frontend/src/
├── main.ts / App.vue / router/index.ts / styles/
├── shared/
│   ├── http/                            # http.ts(唯一 Axios 实例), download.ts(Blob 解包与错误还原), types.ts
│   ├── types/                           # Gid(string), DecimalText(string), PageResult<T>, ValidationIssue
│   ├── utils/                           # decimalFormat.ts(纯字符串十进制格式化), confirmAction.ts, labels.ts
│   ├── ui/                              # StatusBadge.vue, JobProgressBar.vue
│   └── report-grid/                     # 【纯受控动态表格引擎】零业务 API、零 Pinia、严禁原地修改 props
│       ├── ReportGrid.vue               # 容器（键盘导航、IME 保护、矩阵粘贴解析、错误单元格闪烁定位）
│       ├── HeaderColumnNode.vue         # 递归多级表头与单元格展示外壳
│       ├── CellEditor.vue               # 按类型拆出的单格受控输入控件（TEXT/NUMBER/DATE/ENUM/BOOLEAN）
│       ├── headerTree.ts                # 纯函数：表头树构建、叶列提取、TSV 剪贴板解析
│       ├── cellPolicy.ts                # 纯函数：单元格策略合成、只读判定、高精度字符串格式化
│       ├── csvExport.ts                 # 浏览器 CSV 生成与下载（与纯算法分离）
│       └── types.ts                     # GridRow, GridColumn, CellPolicy, CellPatch
├── stores/                              # 【Pinia 严格收口为 3 个薄全局 Store，清零 any】
│   ├── auth.store.ts                    # 当前登录身份、所属单位、可管辖组织树、演示环境账号切换
│   ├── context.store.ts                 # 当前激活 Task、DataVersion、全局路由离开未保存脏拦截钩子
│   └── meta.store.ts                    # 枚举字典、内置系统字段、资源目录按需只读缓存
└── domains/                             # 【按业务域垂直自治】api.ts + types.ts + composables/ + components/ + views/
    ├── template/                        # 模板中心、10 子面板拆分后的设计器、Excel 导模、配置包弹窗
    ├── task/                            # 任务与组织范围、数据版本管理、报送绑定与换版预检页
    ├── fetch/                           # 取数方案配置与映射校验工具
    ├── fill/                            # 数据编制列表、填报工作台（含计算/汇总/回导/取数子弹窗与草稿 Composable）
    ├── approval/                        # 审批中心与审批历史时间线组件
    ├── query/                           # 查询资料面板、动态查询报表页
    └── job/                             # 异步作业轮询 Composable (useJobPoller.ts) 与审计日志页
```

---

## 3. 核心契约、数据表归属与架构红线

### 3.1 37 张核心表（及 2 张独立/运行期表）唯一归属矩阵

依据 `db/gaussdb/`（V1 十张、V3 二十三张、V5 两张、V9 两张，合计 **37 张核心表**；V12 临时创建并立即 `DROP` 的 `TMP_V12_DEFAULT_PLAN` 不计入），确立 **DML 唯一单写 Owner 红线**。跨模块写操作必须调用 Owner 模块的 `Facade` 加入当前事务，严禁跨包直写 SQL：

| # | 表名 | 引入版本 | 唯一 Owner 模块 | 唯一允许执行 DML 的仓储类 | 跨模块合法读取方式 | 当前需清理的越权写/读点 |
|---:|---|---|---|---|---|---|
| 1 | `OOS_PC_AUDIT_TASKS` | V1 | `module.task` | `TaskRepository`（当前应用只读上游主数据） | `TaskFacade` / `kernel.guard` & `period` | 无 |
| 2 | `OOS_PC_AUDIT_TASK_SCOPE` | V1 | `module.task` | `TaskScopeRepository` | `TaskFacade` / `kernel.guard` / `query` | 无 |
| 3 | `OOS_PC_AUDIT_DATA_VERSION` | V1 | `module.task` | `DataVersionRepository` | `TaskFacade` / `query` | 无 |
| 4 | `OOS_PC_RPT_VERSION_EXT` | V3 | `module.task` | `DataVersionRepository` | `TaskFacade` / `kernel.guard` / `query` | 无 |
| 5 | `OOS_PC_SOURCE_INDEX` | V1 | `module.task` | `MaterialCatalogRepository` | `TaskFacade` / `kernel.period` / `query` | `TemplateRebuildService:362,398` 迁入 `ops` |
| 6 | `OOS_PC_RPT_TASK_BINDING` | V3 | `module.task` | `TaskBindingRepository` | `TaskFacade` / `kernel.guard` / `query` | `TemplateRebuildService:355,404` 迁入 `ops` |
| 7 | `OOS_PC_RPT_MATERIAL_SCOPE` | V3 | `module.task` | `MaterialScopeRepository` | `TaskFacade` / `kernel.guard` / `query` | `TemplateRebuildService:353,410` 迁入 `ops` |
| 8 | `OOS_PC_RPT_MIGRATION` | V3 | `module.task` | `MigrationRepository` | `module.task` 内部 | `TemplateRebuildService:351` 迁入 `ops` |
| 9 | `OOS_PC_SOURCE_IND_REL_UNIT` | V1 | `module.fill` | `MaterialInstanceRepository`（经 `FillInstanceFacade`） | `FillInstanceFacade` / `kernel.guard` / `query` | **7 方直写收口**：`ApprovalService`、`CalcAndValidateService`、`UnitAggregationService`、`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 全部改调 `FillInstanceFacade` |
| 10 | `OOS_PC_RPT_DIM_DATA` | V3 | `module.fill` | `DimDataRepository` | `FillDataFacade` | `TaskAndVersionService:381`、`TaskBindingService:669,766,936`、`TemplateRebuildService:338` 改调 `FillDataFacade` |
| 11 | `OOS_PC_RPT_DTL_DATA` | V3 | `module.fill` | `DtlDataRepository` | `FillDataFacade` | `TaskAndVersionService:397`、`TaskBindingService:671,766,936`、`TemplateRebuildService:338` 改调 `FillDataFacade` |
| 12 | `OOS_PC_ACCOUNT_ENTITY_REL` | V1 | `module.fill`（DDL 归 DBA） | `EntityDataRepository`（目录白名单） | `FillDataFacade` | `TaskAndVersionService:445`、`TaskBindingService:676,889,936` 动态复制/迁移改调 `FillDataFacade` |
| 13 | `OOS_PC_AUDIT_SPEC_CERTS` | V1 | `module.fill`（DDL 归 DBA） | `EntityDataRepository`（目录白名单） | `FillDataFacade` | 同 #12 |
| 14 | `OOS_PC_SPEC_ASSET_CARD` | V1 | `module.fill`（DDL 归 DBA） | `EntityDataRepository`（目录白名单） | `FillDataFacade` | 同 #12 |
| 15 | `OOS_PC_RPT_TEMPLATE` | V3 | `module.template` | `TemplateRepository` | `TemplateFacade` / `query` | 无 |
| 16 | `OOS_PC_RPT_TMPL_VERSION` | V3 | `module.template` | `TemplateVersionRepository` | `TemplateFacade` / `query` | 无 |
| 17 | `OOS_PC_RPT_TMPL_BLOCK` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade` / `kernel.guard` | 无 |
| 18 | `OOS_PC_RPT_DIM_FIELD` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade` | 无 |
| 19 | `OOS_PC_RPT_DIM_ITEM` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade` | 剥离 `TemplateService:459` 启动期表 4-9 硬编码插入 |
| 20 | `OOS_PC_RPT_DTL_FIELD` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade` | 无 |
| 21 | `OOS_PC_RPT_BOUND_FIELD` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade` | 无 |
| 22 | `OOS_PC_RPT_RULE` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade`（`calc` 只读消费快照） | 无 |
| 23 | `OOS_PC_RPT_FETCH_PLAN` | V3 | `module.template` | `TemplateDefinitionRepository` | `TemplateFacade`（`fetch` 只读消费快照） | 无 |
| 24 | `OOS_PC_RPT_CUSTOM_TYPE` | V5 | `module.template` | `CustomTypeRepository` | `TemplateFacade` | 收口 `TemplateService` 与 `EntityCatalogSyncService` 同包双写 |
| 25 | `OOS_PC_RPT_RESOURCE` | V3 | `module.template` | `CatalogResourceRepository` | `TemplateFacade`（承接原 `SystemMetaController` 读取） | 消除 `SystemMetaController:63,93` 越层直查 |
| 26 | `OOS_PC_RPT_FETCH_PROFILE` | V9 | `module.fetch` | `FetchProfileRepository` | `FetchProfileFacade` / `query` | 无 |
| 27 | `OOS_PC_RPT_FETCH_PROFILE_ITEM` | V9 | `module.fetch` | `FetchProfileRepository` | `FetchProfileFacade` / `query` | 消除 `TaskBindingService:457` 直连，改调 `FetchProfileFacade` |
| 28 | `OOS_PC_RPT_APPROVAL_ROUND` | V3 | `module.approval` | `ApprovalRoundRepository` | `ApprovalFacade` / `kernel.guard` / `query` | **5 方直写收口**：`MaterialFillService#reopenCompleted`、`TaskAndVersionService`、`TaskBindingService`、`TemplateRebuildService` 全部改调 `ApprovalFacade` |
| 29 | `OOS_PC_RPT_APPROVAL_ACTION` | V3 | `module.approval` | `ApprovalActionRepository`（**只追加**） | `ApprovalFacade` / `query` | **严禁删除**：消除 `MaterialFillService:1289` 直插与 `TemplateRebuildService:333,347` 物理删除 |
| 30 | `OOS_PC_RPT_EXECUTION` | V3 | `kernel.execution` | `ExecutionRepository` | `ExecutionLedgerService` / `query` | **5 方直写收口**：`fetch`、`excel`、`aggregate`、`task(版本复制)` 统一经 `ExecutionLedgerService` 写 |
| 31 | `OOS_PC_RPT_EXEC_STAGE` | V3 | `kernel.execution` | `ExecutionStageRepository` | `ExecutionLedgerService`（按 `execGid` 受限流式读） | 收口 `FetchExecutionService` 与 `ExcelService` 直写 |
| 32 | `OOS_PC_RPT_EXEC_SOURCE` | V3 | `kernel.execution` | `ExecutionRepository` | `ExecutionLedgerService`（含供 `fill` 查上级依赖实例） | 收口 `UnitAggregationService` 直写与 `MaterialFillService` 直读 |
| 33 | `OOS_PC_RPT_ASYNC_JOB` | V3 | `kernel.asyncjob` | `AsyncJobRepository` | `AsyncTaskDispatcher` / `AsyncJobQueryService` | 无业务跨写（`ops` 亦通过内核接口清理测试态作业） |
| 34 | `OOS_PC_RPT_CHANGE_LOG` | V3 | `kernel.audit` | `AuditLogRepository`（**严格 Append-Only**） | `AuditLogService` | **绝对红线**：废除 `TemplateRebuildService:341,360` 对 `CHANGE_LOG` 的 `DELETE`，任何代码不得对审计表执行 `UPDATE/DELETE` |
| 35 | `SYS_MOCK_ORG` | V1 | `adapter.mock` | 仅 V4 演示种子 | **严禁业务包访问**，仅经 `OrgPort` | **清零两处越权读**：清除 `TaskAndVersionService:52` 与 `TaskBindingService:477,481` 的 SQL JOIN/SELECT |
| 36 | `SYS_MOCK_ORG_TRANSFER` | V5 | `adapter.mock` | 无（预留未启用死表） | 冻结不接入业务，标注演示预留 | 全库 0 引用，禁止业务模块新增引用 |
| 37 | `SYS_MOCK_USER` | V1 | `adapter.mock` | 仅 V4 演示种子 | **严禁业务包访问**，仅经 `MenuAuthPort` | 无 |

- **另列 2 张独立/基础设施表（不挤占 37 表口径，同受门禁监管）**：
  - `OOS_PC_AUDIT_ADJ_CERTS`（`database/ddl/V16` & `V18`，见 `ADR 0001`）：DDL 由 DBA 独立交付（本地 H2 同步建表用于测试），业务 DML 唯一归属 `module.fill.infra.EntityDataRepository`；
  - `OOS_PC_RPT_SCHEMA_HISTORY`：唯一归属 `bootstrap.GaussDbSchemaMigrator`，仅启动迁移器读写，业务代码零访问。

### 3.2 HTTP 响应、错误码兼容号段与 GID / 金额精确序列化契约

1. **统一外壳与二进制契约**：
   - JSON 接口统一返回 `ApiResponse<T>(code, message, data, context, issues, retryable)`，成功 `code = "OK"`；所有重构后 Controller 必须声明具体 Record/DTO 泛型，**禁止新增 `ApiResponse<Map<String, Object>>`**。
   - 文件导出接口（`ExcelController` 等）保持原生 `ResponseEntity<StreamingResponseBody>` / `byte[]` 二进制流契约；前端 `shared/http/download.ts` 统一识别 `Content-Type: application/json` 错误响应体并还原为类型化 `ApiError`。
2. **错误码枚举收口（内部号段防重 + 对外字符串 100% 兼容）**：
   - 在 `shared.error.ErrorCode` 定义强类型枚举 `(int numericCode, String code, HttpStatus status, boolean retryable)`，`GlobalExceptionHandler` 直接取 `be.getErrorCode().status()`，彻底消灭硬编码 `switch`：
     - `1000–1999`（认证授权 401/403）：`UNAUTHORIZED`、`FORBIDDEN`、`PROXY_FILL_FORBIDDEN`；
     - `2000–2999`（参数与资源校验 400/404）：`VALIDATION_ERROR`、`NOT_FOUND`、`PERIOD_REQUIRED`、`PERIOD_NOT_ALLOWED`、`PERIOD_TYPE_UNSUPPORTED`、`CONFIG_REQUIRED`、`CONTEXT_MISMATCH`；
     - `3000–3999`（并发、节点与冻结冲突 409）：`REV_CONFLICT`(`retryable=true`)、`BINDING_CHANGED`(`retryable=true`)、`FROZEN`、`NODE_READONLY`、`IDEMPOTENT_CONFLICT`；
     - `4000–4999`（业务状态阻断 400/409）：`SOURCE_INCOMPLETE`、`SOURCE_NOT_QUALIFIED`、`CIRCULAR_DEPENDENCY`、`REBUILD_GUARD_FAILED`；
     - `5000–5999`（执行、暂存与外部接口 400/502）：`FETCH_FAILED`、`FETCH_INCOMPLETE`、`PREVIEW_EXPIRED`（兼容原 `EXPIRED` 别名）、`STAGE_CORRUPTED`、`IMPORT_FAILED`；
     - `9000–9999`（未预期故障 500）：`INTERNAL_ERROR`（对外隐藏堆栈，返回 `traceId`）。
3. **19 位 GID 与高精度十进制数往返铁律（封堵 P0-06）**：
   - **单一 `JsonCodec`**：废除 `JsonUtils` 内部自建的裸 `ObjectMapper`，全局统一使用开启了 `DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS`、`SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS` 及 `Long/long -> ToStringSerializer` 的 `JsonCodec`（保留静态门面委托以确保工具类易调）。换版迁移（`TaskBindingService:754`）与暂存解析一律走精确 `BigDecimal` 反序列化；`TemplateService#canonicalizeForHash`（`L4025`）改用 `BigDecimal#stripTrailingZeros()` 统一数值比较，**彻底清除 `.doubleValue()`**。
   - **GID 显式类型转换**：RowMapper 读取 `NUMERIC(19)` 主键/外键列时，统一使用 `rs.getLong(col)`（可空列用 `JdbcDialectHelper.getNullableLong(rs, col)` 精确调用 `BigDecimal#longValueExact()`），响应 DTO 中所有 `*Gid` 字段一律声明为 `Long`（经全局序列化器转 JSON 字符串）或 `String`，**严禁将 `jdbcTemplate.queryForList` 产出的 `BigDecimal` 主键原样透传至 HTTP JSON**。前端定义 `export type Gid = string`，路由、Map 键与请求载荷全程以字符串传递。
   - **金额传输与前端纯字符串格式化**：`DATA_JSON` 与 DTO 中金额原值统一存储/传输为规范十进制字符串（如 `"1234567890123456.78"`、`null`、`"0"` 严格区分）；前端新增 `shared/utils/decimalFormat.ts#formatDecimalString(raw, displayFormat, scale)`，通过正则拆分符号、整数部分与小数部分，在纯字符串层面执行小数位补零/四舍五入、`PERCENT` 小数点右移两位及千分位分组，**彻底替换 `headerTree.ts:167` 的 `Number(val)`**。Excel 导出继续保留 `ExcelService:1763` 的 `bd.precision() > 15` 写文本保护。

### 3.3 写入守卫、显式审批状态机与 MVCC 统一锁序协议（封堵 P0-03 / P1-01）

1. **`kernel.guard` 读写分离与 `ChangeOrigin`**：
   - `MaterialContextReader` 通过单条只读投影 SQL 加载任务、范围、绑定、版本冻结、实例状态、块类型与当前轮次快照为不可变 `InstanceSnapshot`；
   - 纯策略类 `WritePolicy#verifyWritable(InstanceSnapshot snap, CurrentUser actor, boolean isSelfOrDescendant, ChangeOrigin origin, Integer expectedDataRev, Integer expectedBindingRev)` 根据显式服务端来源枚举 `ChangeOrigin { MANUAL_FILL, EXCEL_IMPORT, EXTERNAL_FETCH, FORMULA_CALC, UNIT_AGGREGATE, SCHEMA_MIGRATION }` 执行校验——仅 `MANUAL_FILL / EXCEL_IMPORT / EXTERNAL_FETCH` 触发 `AT80`“禁止上级代填下级”拦截，`FORMULA_CALC / UNIT_AGGREGATE` 保持豁免（严禁从客户端请求体读取 `ChangeOrigin`）。
2. **`module.approval` 显式状态机与资格收口**：
   - `ApprovalStateMachine` 集中管理合法节点（可写节点集 `WRITABLE_NODES = {DRAFT, MGMT_FILL, LEGAL_FILL}`）与全部状态转移规则（含管理/法人口径分支、初审通过、复核三岗互斥检查、退回作废旧轮开新轮、未审前撤回、以及**从 `MaterialFillService#reopenCompleted` 迁回的 `COMPLETED -> DRAFT` 已办结重开**）；
   - `QualificationEvaluator` 唯一负责派生管理复核与法人初审取数资格（含撤回未改数恢复资格与换版/复制重置资格）。
3. **`FillInstanceFacade` 唯一写主表入口**：
   - `module.fill` 对外暴露 `FillInstanceFacade`，封装：`lockInstancesInOrder(Collection<Long> relUnitGids)`、`bumpRevisionAndMergeBlockState(...)`、`updateApprovalPointer(...)`、`applyReopenFreezeOverride(...)`、`markDependentParentsStale(...)`。其他模块**零直写 `OOS_PC_SOURCE_IND_REL_UNIT`**。
4. **MVCC 并发统一锁序与锁后二次复核协议（根治 P0-03）**：
   - **全局死锁免疫锁序**：凡涉及多表竞争的写事务，统一按 **① 任务范围/绑定共享或行校验 → ② `OOS_PC_SOURCE_IND_REL_UNIT`（多实例严格按 `REL_UNIT_GID` 升序 `SELECT ... FOR UPDATE`）→ ③ 当前 `OOS_PC_RPT_APPROVAL_ROUND` → ④ `OOS_PC_RPT_EXECUTION` → ⑤ 按 `(BLOCK_KEY, PERIOD_KEY, RECORD_KEY)` 排序的业务行** 顺序访问。
   - **锁后强制重验**：
     - **一切数据写入（手填、多单位保存、回导提交、取数提交、计算、汇总）**：在短事务内拿到 `OOS_PC_SOURCE_IND_REL_UNIT` 的 `FOR UPDATE` 行锁后，**必须重读最新 `CURRENT_ROUND_GID -> PROCESS_NODE`、`IS_FROZEN / VER_FROZEN / FREEZE_OVERRIDE`、`TMPL_VERSION_GID / BINDING_REV` 与 `DATA_REV` 并再次调用 `WritePolicy#verifyWritable`**！即使并发提报或单表冻结未递增 `DATA_REV`，滞后保存也会在锁后重读到 `PROCESS_NODE = 'MGMT_AUDIT'` 或 `IS_FROZEN = 1` 而立即抛出 `NODE_READONLY` / `FROZEN` 回滚，彻底消除写穿透！
     - **整表提报（`submit` / `batchSubmit`）**：废除 Controller 在事务外算 `hasData` 的做法；进入 `ApprovalService#submit` 短事务后，**先 `FOR UPDATE` 锁住 `OOS_PC_SOURCE_IND_REL_UNIT` 实例行**，再在持锁状态下校验 `WritePolicy`、调用 `FillDataFacade#hasAnyBusinessData(relUnitGid)`、核对全部非查询块×合法期间强校验状态（`validatedDataRev == currentDataRev`），随后原子更新轮次、追加动作与更新实例上报计数 `UPLOAD_NUM`。
     - **多块同事务提交**：`ExcelService#commitImport` 等单事务写多块时，在持锁后维护事务内递进的 `inTxDataRev`，避免第二块写入被第一块自己抬升的修订号误拒。
     - **前置鉴权优先于幂等回放**：`commitFetch`、`commitImport`、`submit`、`review`、`withdraw` 必须**先校验当前登录用户的菜单权限与目标实例管辖单位范围**，通过后才允许查询并返回 `idempotent: true` 回放结果（封堵 P1-04）。

### 3.4 长事务两段式拆解与统一同步/异步作业框架（封堵 P1-02 / P1-03）

1. **事务边界四条铁律**：
   - **铁律一**：外部接口分页拉取（`ExternalFetchPort`）、POI 工作簿解析与渲染（`XSSFWorkbook` / `SXSSFWorkbook`）、全表公式 AST 求值与跨期 DAG 规划（`engine.formula`）**严禁置于 `@Transactional` 内**；
   - **铁律二**：统一采用 **“阶段 A：无事务预检/解析/快照计算 → 阶段 B：`TransactionTemplate` 短事务（按 GID 升序锁实例 + 锁后复核修订与守卫 + `batchUpdate` 每批 500 行落库 + 同事务写 `CHANGE_LOG`）”** 两段式模型；
   - **铁律三（汇总与发布一致性底线）**：`UnitAggregationService#executeAggregate` 可在事务外预取组织树，但在短事务持锁后必须复验全部被选下级实例的最新取数资格与 `DATA_REV`，且**汇总写入与本表联动公式重算必须保持在同一短事务内共同提交或回滚**（严禁拆成两次对外可见的半成品提交）；`TemplatePublishService#publishDraft` 在事务外跑完 `TemplateCheckEngine` 后，进入短事务必须 `FOR UPDATE` 锁版本行并重验 `DRAFT_REV`、外部模板引用及已绑定取数方案路由未发生并发漂移；
   - **铁律四**：禁止同类内部 `this.xxx()` 自调用依赖 `@Transactional` 或 `@Async`，短事务显式使用 `TransactionTemplate` 或独立 `Tx` Bean。
2. **统一同步/异步作业调度契约（`kernel.asyncjob`）**：
   ```java
   public record JobContext(long jobGid, long taskGid, Long relUnitGid, CurrentUser actorSnapshot) {}

   @FunctionalInterface
   public interface ProgressReporter {
       ProgressReporter NOOP = (processed, total, stageMsg) -> {};
       void report(int processedRows, int totalRows, String stageMsg); // 实现层按每 500 行或 >= 1s 节流写库
   }

   public interface AsyncTaskHandler<C, R> {
       String jobType(); // 如 FETCH_COMMIT, EXCEL_IMPORT_COMMIT
       Optional<Long> resolveExecutionGid(C command); // 供重启对账查询 OOS_PC_RPT_EXECUTION
       R execute(C command, ProgressReporter reporter);
   }
   ```
   - **打通配置阈值与批量分份期间**：`AsyncTaskDispatcher` 注入 `@Value("${report.async-threshold-rows:5000}")`，严格执行 `sourceRows <= threshold` 同步直调 `handler.execute(cmd, ProgressReporter.NOOP)`、`sourceRows > threshold` 持久化 `PENDING` 作业并在当前事务提交后（`TransactionSynchronization#afterCommit`）投递至有界 `taskExecutor`（移除无用户快照的危险重载 `runAsync(Long, Supplier)`）。
   - **修复分份资料批量取数**：`DataCompileView.vue` 在打开批量取数弹窗时对分份资料展示期间选择器（默认任务末年或用户显式所选年度），`batchFetch` 必传 `periodKey` 并逐项接入 `AsyncTaskDispatcher`，返回逐项 `{ status: "COMMITTED" | "ASYNC", execGid, asyncJobGid }`。
   - **基于执行台账对账的孤儿作业恢复**：启动期 `AsyncJobRecoveryRunner` 扫描滞留的 `PENDING / RUNNING` 作业——先通过 `resolveExecutionGid` 核查 `OOS_PC_RPT_EXECUTION.EXEC_STATE`：**若底层执行记录已在停机前 `COMMITTED`，则将作业补记为 `COMPLETED`（`progressPct=100`）；若仍为 `PREVIEWED` 或未完成，则安全标记为 `FAILED("服务重启中断，请重新发起提交")`**，绝不盲目重复写数或误报已成功任务为失败。

### 3.5 正交环境 Profile 隔离与四目录双库迁移治理（封堵 P0-04 / P1-06）

1. **“数据库 × 运行用途”正交 Profile 装配规范**：
   - **本地开发/单测**：`SPRING_PROFILES_ACTIVE=local`（H2 + Flyway + Mock 适配器 + 允许本地开发切换账号）；
   - **高斯容器演示/自动化冒烟**：`docker-compose.yml` 显式更新为 `SPRING_PROFILES_ACTIVE=gaussdb,demo`（openGauss + `GaussDbSchemaMigrator` + `@Profile({"local","demo"})` Mock 适配器）；
   - **生产环境**：`SPRING_PROFILES_ACTIVE=gaussdb`（或 `gaussdb,prod`）：
     1) 3 个 `Mock*Adapter` 因仅标 `@Profile({"local","demo"})` **绝不加载**，未注入真实 `OrgPort / MenuAuthPort / ExternalFetchPort` 时启动期直接 Fail-Fast 拒绝启动；
     2) 启动校验器强制断言 `report.security.allow-demo-fallback == false` 且 `report.security.expose-available-users == false`，拦截器仅信任经网关/SSO 验签的可信身份主体，拒绝裸客户端伪造 `X-User`；
     3) `module.ops` 仅在显式激活 `@Profile("ops")` 的离线受控维护窗口加载，生产在线零暴露。
   - **清零业务 SQL 对 `SYS_MOCK_ORG` 的直连**：`TaskAndVersionService:52` 与 `TaskBindingService:477,481` 全部改为查询业务范围 `SOURCE_COMP_ID` 集合后调用 `OrgPort#findByCompIds(Collection<String>)` 在内存中关联机构名称、编码与排序号。
2. **四目录 DDL 单一事实源与双库唯一约束治理**：
   - **目录职责**：`backend/src/main/resources/db/gaussdb/` 为常规迁移**唯一手工编辑源**（当前 V1～V15、V17 共 16 个文件）；`database/gaussdb/` 由 `python3 tools/db/sync_ddl.py` 自动镜像复制并由 `check_index.py` 强制字节级 100% 相等校验；`database/ddl/` 存放 DBA 独立交付的实体物理表脚本（V16、V18）；`backend/src/main/resources/db/h2/` 存放本地测试全量对应脚本（V1～V18 共 18 个文件）。**跨四目录统一编号，已交付 V1～V18 严禁篡改历史语义，新增迁移从 `V19` 起续编**。
   - **补齐双库 3 条部分唯一索引验证**：针对高斯存在而 H2 退化为普通索引的 3 条关键约束——① `UK_REL_UNIT_NEW_LINK`（非空数据版本下 `TASK_GID + DATA_VERSION_GID + SOURCE_INDEX_GID + SOURCE_COMP_ID` 唯一）、② `UK_RPT_TMPL_COMMON_CODE`（`SCOPE_TYPE='COMMON'` 下 `TMPL_CODE` 唯一）、③ `UK_RPT_ROUND_OPEN`（每实例仅一个 `ROUND_STATE='OPEN'` 轮次）：
     - 在新增 `V19` H2 迁移或 H2 触发器/生成列兼容约束中为 `UK_REL_UNIT_NEW_LINK`（H2 唯一索引天然允许多个 `NULL` `DATA_VERSION_GID`，可直接升级为 `UNIQUE INDEX`！）补齐数据库级唯一保护；
     - 对带常量谓词的 `UK_RPT_TMPL_COMMON_CODE` 与 `UK_RPT_ROUND_OPEN`，在应用仓储层强化条件检查并在 **openGauss Docker 冒烟测试（反例 G6）** 中强制执行正反例插入断言。
   - **增强 `GaussDbSchemaMigrator`**：通过幂等 `ALTER TABLE OOS_PC_RPT_SCHEMA_HISTORY ADD COLUMN IF NOT EXISTS CHECKSUM VARCHAR(64)` 扩展脚本 SHA-256 校验（已执行版本若脚本字节被篡改则启动报错阻断，历史空 checksum 首轮自动回填）；并将脚本执行与 `INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY` 收敛至**同一个数据库 `Connection` 事务**内，杜绝脚本成功但记账丢失或连接分离不一致。
   - **轻量 `JdbcDialectHelper`（替代重型自研 ORM 方言层）**：读取 `report.db-dialect`（消除死配置），仅收口 JSONB/CLOB 参数绑定与 `EntityCatalogSyncService` 物理列元数据大小写探测，严禁在业务 Service 散布数据库产品分支。

---

## 4. 关键核心模块重构拆解样板（类与文件级）

### 4.1 后端样板一：`module.template`（4,114 行 `TemplateService` 拆解）

| 目标路径（相对 `module/template/`） | 承接原代码范围 | 核心职责与事务边界 |
|---|---|---|
| `facade/TemplateFacade.java` + 不可变 `TemplateDefinition` | 原跨包调用的 `getVersionDetail`、`isQueryOnlyVersion`、`listEntityDataCatalogs` | 跨模块唯一只读契约，返回不可变结构快照，屏蔽内部 JDBC Map |
| `web/TemplateCatalogController.java`、`TemplateVersionController.java`、`TemplateImportController.java` | 原 `TemplateController`（剔除 `rebuild` 路由至 `module.ops`） | URL 100% 不变；入参升级为强类型 Record DTO（如 `SaveDraftRequest`、`PublishTemplateRequest`），零事务 |
| `application/TemplateCatalogService.java` (~300 行) | 原模板主档 CRUD、引用删除守卫、自定义类型管理 | 主档增删改短事务；消除与 `EntityCatalogSyncService` 对 `CUSTOM_TYPE` 的重复 SQL |
| `application/TemplateDraftService.java` (~350 行) | `createDraft:1120`、`saveDraft:1260-1396` | 事务外规范化草稿结构，`TransactionTemplate` 短事务原子校验 `DRAFT_REV` 并整版替换块/字段/项目/规则/取数规则 |
| `domain/TemplateCheckEngine.java` + 4 个分项 Validator (~420 行) | `checkDraft:1398-1823`（426 行）、`hasExternalTemplateCycle:1852` | 拆为 `BlockStructureValidator`、`RuleAstAndDagValidator`（复用 `engine.formula`）、`FetchPlanValidator`、`EntityBindingValidator`，纯内存校验输出统一 `List<ValidationIssue>` |
| `application/TemplatePublishService.java` (~240 行) | `publishDraft:1879-1960` | **两段式防竞态发布**：① 校验权限与同 `requestId` 回放；② 事务外执行 `TemplateCheckEngine`；③ 短事务内 `FOR UPDATE` 锁版本行，**重验 `DRAFT_REV`、跨模板依赖版本与已绑定取数方案路由未变**，CAS 更新 `PUBLISHED`、主档指针、定义快照哈希（`BigDecimal` 规范化，移除 `L4027` `double`）与审计日志 |
| `application/TemplateBundleService.java` (~380 行) | `getSampleConfigBundle:3286`、`evaluateOrApplyBundle:3464-3739` | 预检与导入共用 `BundlePlanner`（纯内存零写入）；正式导入在短事务内复核引用并整包原子提交/回滚 |
| `application/TemplateExcelImportService.java` + `T1BlockMapper.java` | 原 `TemplateExcelImportService:172-658`（487 行）、`convertSingleT1Block:2040-2294` | `TemplateWorkbookReader` 在事务外解析 Excel，短事务内批量建模板与首版草稿 |
| `application/EntityCatalogSyncService.java` + `infra/CatalogResourceRepository.java` | 原 `EntityCatalogSyncService` + 原 `SystemMetaController:61-149` 资源/字典查询 | 保留启动期缺表跳过告警与 `GET /api/v1/entity-catalogs/sync-status`；单目录同步短事务 |
| **剥离项 1**：`module/ops/application/OfflineTemplateRebuildService.java` | 原 `TemplateRebuildService`（548 行） | 加 `@Profile("ops")`，仅离线维护模式加载；**移除对 `OOS_PC_RPT_CHANGE_LOG` 与历史 `APPROVAL_ACTION` 的物理删除**，改为追加 `TEMPLATE_REBUILD` 审计记录 |
| **剥离项 2**：移除启动期 `ensureTable49PresetStructure` (`L418-470`) | 原 `ApplicationReadyEvent` 硬编码表 4-3/4-9 草稿补齐 | 从通用启动链路剥离至受控幂等数据修复脚本/T1 导入映射器中，消除通用引擎对特定调查表编码的硬编码耦合 |

### 4.2 后端样板二：`module.fill` + `module.approval` + `module.query` 协同拆解

```mermaid
sequenceDiagram
    participant C as BlockFillController (web)
    participant UC as SaveBlockUseCase (fill.application)
    participant P as RowChangePlanner (fill.domain)
    participant FI as FillInstanceFacade / Repository
    participant WG as WritePolicy (kernel.guard)
    participant R as Dim/Dtl/EntityRepository (fill.infra)
    participant AL as AuditLogService (kernel.audit)

    C->>UC: SaveBlockCommand (强类型 DTO, 禁客户端传 ChangeOrigin)
    UC->>UC: 阶段 A(事务外): 初检菜单/范围 + 加载 TemplateDefinition + 校验字段类型与必填约束
    UC->>FI: 阶段 B(开启 TransactionTemplate 短事务): SELECT ... FROM REL_UNIT WHERE GID=? FOR UPDATE
    FI->>WG: 锁后重读最新节点/冻结/绑定修订/DATA_REV 并执行 WritePolicy(MANUAL_FILL)
    UC->>R: 读取当期既有行并交由 RowChangePlanner 计算 INSERT/UPDATE/DELETE/UNCHANGED 集合
    alt 存在实际数据变更
        UC->>R: batchUpdate 落库（校验 expectedRowRev，未变行不抬修订、不抹 MANUAL_OVERRIDE）
        UC->>FI: DATA_REV + 1、原子合并 BLOCK_STATE_JSON(置 validationStatus=UNKNOWN)、按 AT64 标上级 dependencyStale
        UC->>AL: 同事务追加 OOS_PC_RPT_CHANGE_LOG
    end
    UC-->>C: SaveBlockResponse (最新 dataRev / rowRevs)
```

1. **`MaterialController`（377 行，27 个端点）零路径破坏归位**：
   - `/materials`（列表）、`/materials/{id}`（详情）、`/materials/{id}/all-blocks`、`/materials/{id}/multi-org-data`、`/materials/{id}/query`（连同 `JobAndAuditController` 的 `/query-reports/*` 与 `SystemMetaController` 的 `/resources`、`/meta/*`）→ 归入 **`module.query.web`**（`WorkspaceQueryController` / `QueryReportController` / `MetaQueryController`），底层走 `WorkspaceQueryProjection` 批量联查投影，彻底切断 `fill` 查询期全包依赖；
   - `/materials/{id}/submit`、`review`、`withdraw`、`approval-history`、`reopen`、`batch-submit`、`batch-review` → 归入 **`module.approval.web.ApprovalController`**；其中 `reopenCompleted` 由 `ReopenMaterialUseCase` 在同一短事务内锁实例、调 `ApprovalRoundRepository` 作废旧轮建新 `DRAFT` 轮、再调 `FillInstanceFacade#applyReopenFreezeOverride` 更新实例指针与豁免标记；
   - `/materials/{id}/fetch/preview`、`/executions/{execGid}/commit`、`/materials/batch-fetch` → 归入 **`module.fetch.web.FetchExecutionController`**；
   - `/materials/{id}/calculate`、`validate`、`validate/source-preview` → 归入 **`module.calc.web.CalcController`**；
   - `/materials/{id}/aggregate/candidates`、`aggregate/preview`、`aggregate/execute` → 归入 **`module.aggregate.web.AggregateController`**；
   - `/materials/{id}/blocks/{blockKey}`、`multi-org-save`、`business-state`、`freeze`、`unfreeze`、`review-copied-aggregation` → 留在 **`module.fill.web.MaterialFillController`**。
2. **`MaterialFillService`（2,627 行）核心职责拆分**：
   - `SaveBlockUseCase` & `SaveMultiOrgUseCase`：手填单单位与多单位保存（多单位保存预先按全部目标 `REL_UNIT_GID` 升序一次性加行锁，任一单位冲突整批原子回滚）；
   - `ApplyGeneratedBlockChanges`（实现 `FillDataFacade#saveGeneratedBlockData`）：供 `fetch`、`excel`、`calc`、`aggregate` 在各自持锁事务内统一落库，严禁提供跳过守卫的后门开关；
   - `RowChangePlanner` + `CellConstraintValidator`（`fill.domain` 纯函数）：剥离空值、`0`、只读格保护、人工覆盖失效判定，支持零数据库毫秒级单测；
   - `DimDataRepository`、`DtlDataRepository`、`EntityDataRepository`（`fill.infra`）：按存储模式物理隔离 SQL；`EntityDataRepository` 强制校验 `EntityCatalogRegistry` 白名单表名与列名，所有值走参数绑定，并提供 `copyEntityRows` / `migrateEntityRows` 供 `module.task` 通过 `FillDataFacade` 调用。

### 4.3 后端样板三：`module.excel`（660 行 `previewImport`）与 `module.calc` 纯化拆解

- **`ExcelService`（1,932 行）拆解**：
  1. `StandardExcelExporter` / `PresentationExcelExporter`（承接 `renderMaterialSheet:589-880` 等）：流式 `SXSSFWorkbook` 写出，保留 `bd.precision() > 15` 文本保护与 `engine.grid.DynamicHeaderExportResolver`；
  2. `ExcelWorkbookParser`（**无事务**）：校验魔数、20MB 上限、POI ZipBomb 阈值，解析身份元数据 Sheet 与各业务块行矩阵；
  3. `ImportDiffPlanner`（`excel.domain` 纯函数）：比对当前快照行与导入行，生成 `UPDATE_ONLY / SYNC_KEYS / REPLACE_PERIOD / APPEND` 四种模式下的变更集与摘要；
  4. `StageImportUseCase` & `CommitImportUseCase`：预检仅在最后写 `EXECUTION + EXEC_STAGE` 时开启 `TransactionTemplate` 短事务；提交先过 `WriteGuard` 鉴权，再处理幂等回放，按 `REL_UNIT_GID` 升序锁全部涉及单位、校验 `STAGE_HASH`、维护事务内递增修订逐块调 `FillDataFacade` 原子落库。
- **`CalcAndValidateService`（2,086 行）拆解**：
  1. `engine.formula`（纯 Java）：`FormulaExpressionEngine`、`AstEvaluator`（承接 `evalAst:979-1264`）、`RuleDependencyGraph`（承接模板静态校验与运行期 `块 × 期间` 跨期拓扑排序）；
  2. `CalcSnapshotLoader`（只读无写锁）：一次性批量装载本表及跨表/跨期/跨单位引用快照与初始 `expectedDataRev`；
  3. `ApplyCalculationTx` / `ApplyValidationTx`（短事务）：`FOR UPDATE` 锁目标实例后比对快照 `expectedDataRev` 未发生并发漂移，写入计算结果/溯源与 `BLOCK_STATE_JSON` 的 `validatedDataRev`。

### 4.4 前端样板：受控表格引擎、工作台/设计器拆解与 CSV 导出根治

1. **封堵 P0-01 与 P0-02 的具体编码方案**：
   - **P0-01（工作台分份明细全量 CSV）**：在 `domains/fill/composables/useWorkspaceExport.ts` 中，跨页拉取固定携带快照 `{ blockKey: snapBlockKey, periodKey: snapPeriodKey, pageNum: page, pageSize: 5000 }`；每页响应强制断言 `res.periodKey === snapPeriodKey && res.dataRev === snapDataRev`，若中途有人改数或期别不符立即中止下载并弹出明确错误提示，绝不输出跨期拼接脏文件。
   - **P0-02（查询资料全量 CSV）**：后端在 `module.query` 新增受控导出端点 `POST /api/v1/materials/{relUnitGid}/query/export-csv`（复用 `QueryReportService` 的管辖单位过滤与筛选投影，服务端设置安全行数上限如 50,000 行流式写出 UTF-8 BOM CSV，超限返回明确 `VALIDATION_ERROR` 提示缩小筛选范围）；前端 `QueryMaterialPanel.vue` 直接调用该二进制下载端点，彻底废弃无效的 `?includeAllRows=true` 伪全量参数与 `full.rows` 静默降级。
2. **`shared/report-grid` 纯受控单向数据流改造**：
   - 删除 `HeaderColumnNode.vue:317` 与 `DynamicReportTable.vue:201` 中所有 `row.values[field.fieldCode] = val` 原地赋值；
   - 单格编辑统一 `emit('cell-patch', { rowKey, fieldCode, value })`，TSV 矩阵粘贴跳过只读格后一次性 `emit('bulk-patch', CellPatch[])`；
   - 单元格展示调用 `decimalFormat.ts#formatDecimalString`，保留现有按列策略缓存、IME 中文输入合成保护、方向键网格导航与校验问题闪烁聚焦。
3. **两大巨型视图拆解指标**：
   - **`MaterialWorkspaceView.vue`（2,180 行 → 主壳 ≤ 300 行）**：提取 `useWorkspaceContext`（含 `WorkspaceKey = 实例+版本+块+期间+单位集` 请求代次校验，防止慢请求串页覆盖新草稿）、`useBlockDraft`（唯一持有未保存补丁集、新增临时行与删除键集）、`useWorkspaceExport`、`useFetchExecution`（对接 `domains/job/composables/useJobPoller.ts`，在 `ASYNC` 终态 `COMPLETED` 后才刷新原上下文）；6 个弹窗 + 1 个抽屉拆为 `v-if` 按需挂载的自治子组件。
   - **`TemplateDesignerDialog.vue`（3,877 行 → 容器壳 ≤ 320 行）**：提取 `useTemplateDesigner.ts` 管理草稿快照与 `draftRev`，将 10 个配置区拆为独立子面板组件：`BlockNavSidebar.vue`、`BasicMetaPane.vue`、`DimensionItemPane.vue`、`FieldSchemaPane.vue`、`HeaderTreePreviewPane.vue`、`CellOverrideGridPane.vue`、`FormulaRulePane.vue`、`ValidationRulePane.vue`、`FetchPlanPane.vue`、`PublishCheckDrawer.vue`。

---

## 5. 自动化架构守护与工程门禁

> **依赖变更合规前置说明**：遵循 `AGENTS.md` 第 1 节“变更依赖需明确授权”，Wave 0 先向项目负责人申请仅新增测试/开发期零运行时侵入依赖：后端 `com.tngtech.archunit:archunit-junit5:1.3.0`（`<scope>test</scope>`），前端 `vue-tsc`、`eslint`、`typescript-eslint`、`eslint-plugin-vue`（`devDependencies`）。在授权批准前，`tools/index/check_index.py` 的 Python AST/SQL 门禁与 JUnit 集成断言先行独立生效。

### 5.1 后端 ArchUnit 8 条硬规则（修正跨模块自身排除逻辑，可直接编译运行）

在 `backend/src/test/java/com/pipeline/report/architecture/ArchitectureGuardTest.java` 中固化以下规则（Wave 0 启用 `FreezingArchRule` 冻结存量基线，新增违规立即红灯；Wave 3 结束前存量冻结清单清零）：

```java
// 关键修复：精准判定“跨 module 子模块非法访问内部层（web/application/domain/infra）”，同时放行同模块内部调用
DescribedPredicate<Dependency> CROSS_MODULE_INTERNAL_ACCESS = new DescribedPredicate<>("跨业务模块访问非 facade 层") {
    @Override
    public boolean test(Dependency dep) {
        String originPkg = dep.getOriginClass().getPackageName();
        String targetPkg = dep.getTargetClass().getPackageName();
        String prefix = "com.pipeline.report.module.";
        if (!originPkg.startsWith(prefix) || !targetPkg.startsWith(prefix)) return false;
        String originMod = originPkg.substring(prefix.length()).split("\\.")[0];
        String targetRest = targetPkg.substring(prefix.length());
        String[] parts = targetRest.split("\\.", 2);
        String targetMod = parts[0];
        String targetLayer = parts.length > 1 ? parts[1] : "";
        if (originMod.equals(targetMod)) return false; // 同一模块内部访问完全合法
        if ("ops".equals(originMod)) return false;     // 离线 ops 维护模块单独受 Profile 门禁管控
        return !targetLayer.equals("facade") && !targetLayer.startsWith("facade.");
    }
};
```

| 规则 ID | 硬性架构红线 | 机器判定逻辑（ArchUnit + Spring 集成断言） |
|---|---|---|
| **ARCH-01** | `shared` 与 `adapter.port` 绝对纯粹 | `shared..` 严禁依赖 `adapter..`、`engine..`、`kernel..`、`module..` 及 `JdbcTemplate`（仅 `shared.jdbc` 辅助类可用 JDBC API，且禁含任何 `OOS_PC_*` / `SYS_MOCK_*` 表名字面量）；`adapter.port..` 仅可依赖 `shared..` 与 JDK。 |
| **ARCH-02** | `engine` 与 `module.*.domain` 纯洁性 | `..engine..` 与 `..module..domain..` 严禁依赖 `org.springframework..`、`java.sql..`、`javax.sql..`、`org.apache.poi..`、`UserContext` 及任何 `Repository`。 |
| **ARCH-03** | 模块间有向无环（DAG） | `slices().matching("com.pipeline.report.module.(*)..").should().beFreeOfCycles()`。 |
| **ARCH-04** | 跨模块仅允许访问对方 `facade` | `noClasses().that().resideInAPackage("..module..").should(dependOnClassesThat(...))` 绑定上方 `CROSS_MODULE_INTERNAL_ACCESS` 谓词，彻底阻断跨模块直调 `application / domain / infra / web`。 |
| **ARCH-05** | Controller 零 SQL、零事务 | `@RestController` 类严禁注入 `JdbcTemplate`、`DataSource`、`TransactionTemplate` 或 `adapter.mock..`，严禁标注 `@Transactional`。 |
| **ARCH-06** | Mock 适配器与运维模块强制 `@Profile` | `..adapter.mock..` 下所有 `@Component/@Service` 必须标注 `@Profile({"local","demo"})`；`..module.ops..` 下所有组件必须标注 `@Profile("ops")`。 |
| **ARCH-07** | 金额与哈希核心域零浮点 | 除白名单出口（`WebMvcAndSecurityConfig` POI 压缩比常量、`ExcelExporter` 已带 `precision() > 15` 保护的 `writeTypedCell`、`adapter.mock` 演示种子）外，全工程严禁出现 `double` / `Double` / `.doubleValue()` / `new BigDecimal(double)`。 |
| **ARCH-08** | 外部拉取与 POI 解析期零活动事务 + 生产上下文启动拒绝测试 | JUnit 集成测试断言：在 `ExternalFetchPort` 与 `ExcelWorkbookParser` 执行点断言 `TransactionSynchronizationManager.isActualTransactionActive() == false`；并用 `ApplicationContextRunner` 验证 `profiles("gaussdb")` 缺少真实 `OrgPort` 或开启 `allow-demo-fallback=true` 时启动必然失败。 |

### 5.2 前端类型与边界门禁

1. **测试发现路径先行扩展**：将 `frontend/package.json` 的 `"test"` 从 `"node --test src/utils/*.test.ts"` 升级为覆盖 `src/shared/**/*.test.ts`、`src/domains/**/*.test.ts` 与 `src/utils/*.test.ts` 的全目录发现模式，**确保工具文件迁入 `shared/` 或 `domains/` 后单测数量只增不减**。
2. **`vue-tsc` 阶梯开启 `strict: true`**：`package.json` 增加 `"typecheck": "vue-tsc --noEmit"` 并串联进 `"build": "vue-tsc --noEmit && vite build"`；Wave 0 开启 `noImplicitReturns` 与新目录类型检查，Wave 4 逐域迁移完成后将 `tsconfig.json` 切换为 `"strict": true`。
3. **ESLint 架构边界硬规则**：
   - `vue/no-mutating-props: "error"`（锁死 `ReportGrid` 单向数据流，辅以 `Object.freeze(rows)` 单元测试验证零原地突变）；
   - `no-restricted-imports: "error"`：禁止 `views/**`、`components/**`、`stores/**` 直接导入 `axios` 或底层 `shared/http/http.ts`（仅允许 `domains/*/api.ts` 导入）；禁止 `shared/**` 反向导入 `domains/**` 或 `stores/**`；禁止跨业务域导入私有 `components/` 或 `composables/`；
   - `@typescript-eslint/no-explicit-any`：`shared/**`、`stores/**` 及已重构 `domains/**` 设为 `"error"`，未迁移旧视图通过 `overrides` 暂设 `"warn"` 并在 Wave 4 清零。

### 5.3 扩展 `tools/index/` 工程脚本（零外部依赖，立即接入 `.githooks/pre-commit`）

1. **新增 `tools/index/table_ownership.json` 与 `check_table_ownership(rep)`**：
   - 登记第 3.1 节全部 37+2 张表的唯一允许写入包/类、动态实体目录表（自动联动读取 `entity-catalogs.json`）及允许只读投影的类名单；
   - 基于 `indexlib.py#parse_java` 方法体扫描全部 `INSERT / UPDATE / DELETE / MERGE / TRUNCATE`（含多行字符串与静态拼接）：① 任何非 Owner 类写表直接报 `ERROR`；② 任何对 `OOS_PC_RPT_CHANGE_LOG` 或 `OOS_PC_RPT_APPROVAL_ACTION` 的 `DELETE / UPDATE` 直接报 `ERROR`；③ 任何非 `adapter.mock` 类出现 `SYS_MOCK_*` 直接报 `ERROR`。
2. **修复 `indexlib.py` SQL 解析盲区并新增 `check_ddl_consistency(rep)`**：
   - 补齐 `indexlib.py#parse_sql_dir` 对**列内联 `PRIMARY KEY`**（修正 `OOS_PC_RPT_CUSTOM_TYPE` 主键识别）、**`DROP INDEX`**（消除 `db.md` 新旧同名索引并存）及**部分唯一索引 `WHERE` 谓词**的解析；
   - 强制校验：`db/gaussdb` 与 `database/gaussdb` 同名脚本字节 100% 一致；`db/gaussdb + database/ddl(V16,V18)` 合并后的表集合、列集合、主键与唯一索引清单必须与 `db/h2` 对齐（仅允许登记在显式白名单中的已知方言差异如 `JSONB` vs `CLOB` 及两条常量谓词索引），堵住 `check_exceptions.json` 盲跳过 V16/V18 的漏洞；校验旧 `V1~V18` 脚本 SHA-256 指纹不被回改。
3. **新增 `check_config_and_api_hygiene(rep)` 与存量 5 条卡片警告清零**：
   - 扫描 `application*.yml` 中所有自定义 `report.*` 配置键必须在主 Java 代码中存在绑定引用；扩展 `parse_front_file` 识别域 `api.ts` 泛型请求包装；
   - 在 Wave 0 逐一核对并更新当前 `check_index.py -v` 报告的 5 张时间戳滞后卡片（`aggregate`、`job-audit`、`query-material`、`template-bundle`、`template-excel-import`），使 `python3 tools/index/check_index.py --strict` 达到 **0 错误、0 警告**。

### 5.4 八组必测并发、边界与双库验收反例（`G1 ~ G8`）

| 反例 ID | 场景构造 | 强制通过判据 |
|---|---|---|
| **G1（跨期与查询 CSV 完整性）** | ① 分份资料 2023/2024/2025 各灌入不同特征行且单期 > 1 页，切换至 2023 年导出全量 CSV；② 查询资料构造 501 行（页长 20），在第 2 页执行全量 CSV 导出。 | ① 导出 CSV 100% 为 2023 年数据，零末年数据混入；跨页拉取期间模拟改数能立刻报错阻断；② 查询 CSV 精确输出 501 行，超上限明确报错不静默截断。 |
| **G2（保存/提报/冻结并发屏障交错）** | 使用 `CyclicBarrier` 双线程并发交错：①“保存通过初检 → 提报（或单表冻结）提交 → 保存继续落库”；②“删除最后一行业务数据 ↔ 整表提报”。 | 绝不出现已进入 `MGMT_AUDIT`/`LEGAL_AUDIT` 或已冻结实例被滞后保存改写的情况；结果严格等价于合法串行序列，失败方收到 `409 NODE_READONLY / FROZEN` 且无脏审计残留。 |
| **G3（取数/回导幂等、越权回放与同步异步一致性）** | ① 用户 A 提交 `execGid` 后，无管辖权用户 B 重放同一 `execGid`；② 预览后换版再提交；③ 5,000 行（同步）与 5,001 行（异步）明细取数及分份资料批量取数；④ 模拟停机残留 `RUNNING` 作业（分别对应底层 `COMMITTED` 与 `PREVIEWED`）。 | ① 用户 B 被 `403 FORBIDDEN` 拦截，绝不泄露幂等成功；② 换版后拒绝提交；③ 5000/5001 行落库结果一致、进度递增、分份批取成功；④ 重启后已提交作业自动补标 `COMPLETED`，未提交标 `FAILED`。 |
| **G4（跨期公式成环与汇总原子回滚）** | 跨期 `OFFSET` 成环、空值 vs 实填 `0`、手工覆盖保护、汇总执行中联动公式重算抛异常。 | 成环精确定位；汇总与联动重算同时回滚，原表数据、取数资格与血缘保持汇总前状态。 |
| **G5（19 位 GID 与 18 位大金额全链路往返）** | 包含 `1000000000000000001` 级 GID（覆盖换版 `frozenBlockers`、版本复制来源、作业结果）与 `"1234567890123456.78"` 金额经 openGauss/H2 → HTTP JSON → 前端格式化 → Excel 导出/回导往返。 | HTTP 原文 GID 100% 为 JSON 字符串（非裸数字），金额与千分位/百分比展示、换版迁移后 `DATA_JSON` 逐字符零精度损失。 |
| **G6（双库部分唯一索引正反例）** | 在 openGauss（及补齐后的 H2）插入：重复 `COMMON` 模板编码、同实例两条 `OPEN` 审批轮次、同任务同版本同资料同单位两条实例；以及不同任务或 `INVALIDATED` 轮次的合法样本。 | 三组违规在数据库层均被唯一索引硬性拒绝，合法多历史轮次与跨任务同名模板正常写入；容器重启不重复执行迁移，篡改已执行脚本字节触发 Checksum 阻断。 |
| **G7（受控表格补丁与慢请求防串页）** | `Object.freeze` 输入行下执行单格编辑与含只读列的 TSV 矩阵粘贴；切换期间后让上一期间的慢响应晚到；多单位保存中最后一家单位乐观锁冲突。 | 零 `props` 原地突变报错，只读格零补丁；晚到旧响应被 `WorkspaceKey` 代次丢弃不污染当前草稿；多单位整批回滚且前端保留用户已填草稿。 |
| **G8（生产 Profile 安全隔离与离线运维）** | 以 `SPRING_PROFILES_ACTIVE=gaussdb`（不含 `demo` 与 `ops`）启动测试上下文；请求 `/api/v1/templates/rebuild-entity-templates`。 | 缺真实外部适配器或开 `allow-demo-fallback` 时启动直接失败；在线环境重建端点返回 404；`ops` 模式下重建失败完整回滚且不删除既有 `CHANGE_LOG`。 |

---

## 6. 分波次重构路线图与验收门禁

### 6.1 三套强制验收命令组（每波次交付准出红线）

#### 命令组 A：本地全量回归与索引/门禁零误差检查（每波必跑）
```bash
set -euo pipefail
(cd backend && mvn test)
(cd frontend && npm test && npm run build)
python3 tools/db/sync_ddl.py --check
python3 tools/index/gen_index.py
python3 tools/index/gen_index.py --check
python3 tools/index/check_index.py --strict
git diff --check
```

#### 命令组 B：openGauss Docker 真实双库与实体目录冒烟（Wave 1 / 2 / 3 / 4 必跑，限隔离验收卷）
> 前置要求：更新 `docker-compose.yml` 后端环境变量为 `SPRING_PROFILES_ACTIVE: gaussdb,demo`，在空卷隔离容器上执行 DBA 独立交付的 `V16`、`V18` 脚本并验证实体目录 4 项全同步与重启迁移幂等。
```bash
set -euo pipefail
(cd backend && mvn package -DskipTests)
docker compose up -d --wait opengauss
export PGHOST=127.0.0.1 PGPORT=15432 PGDATABASE=report_system PGUSER=report_user PGPASSWORD="${PGPASSWORD:-Report@2026GaussDB}"
psql -X -v ON_ERROR_STOP=1 -f database/ddl/V16__audit_adj_certs_entity_table.sql
psql -X -v ON_ERROR_STOP=1 -f database/ddl/V18__fix_adj_certs_comments.sql
docker compose up -d --build backend
base="http://127.0.0.1:18080/api/v1"
verify_gauss_demo() {
  curl -fsS --retry 30 --retry-delay 2 --retry-all-errors -H 'X-User: admin' "$base/auth/me" |
    python3 -c 'import json,sys; r=json.load(sys.stdin); assert r["code"]=="OK" and r["data"]["user"]["username"]=="admin"'
  curl -fsS -H 'X-User: admin' "$base/entity-catalogs/sync-status" |
    python3 -c 'import json,sys; r=json.load(sys.stdin); d=r["data"]; assert r["code"]=="OK" and d["status"]=="SYNCED" and d["skipped"]==0 and d["applied"]==4'
}
verify_gauss_demo
expected_migrations=$(find backend/src/main/resources/db/gaussdb -name 'V*.sql' | wc -l | tr -d ' ')
actual_migrations=$(psql -X -At -v ON_ERROR_STOP=1 -c 'SELECT COUNT(*) FROM OOS_PC_RPT_SCHEMA_HISTORY WHERE CHECKSUM IS NOT NULL')
test "$actual_migrations" -eq "$expected_migrations"
docker compose restart backend
verify_gauss_demo
test "$actual_migrations" -eq "$(psql -X -At -v ON_ERROR_STOP=1 -c 'SELECT COUNT(*) FROM OOS_PC_RPT_SCHEMA_HISTORY')"
```

#### 命令组 C：前端静态类型与架构边界门禁（前端依赖获批后自 Wave 0/4 启用）
```bash
set -euo pipefail
(cd frontend && npm run typecheck && npm run lint && npm test && npm run build)
```

### 6.2 分波次渐进实施计划（Wave 0 ～ Wave 4）

遵循 **“契约与反例先行 → 单向委托过渡 → 切换单一写入方 → 移除旧死代码”** 节奏，严禁新旧双写：

| 波次 | 核心目标与交付范围 | 前置依赖 | 主要风险与独立回滚点 | 强制准出命令与验收证据 |
|---|---|---|---|---|
| **Wave 0**<br>门禁基线与高危交付止血 | 1) **立即修复 P0-01（分份明细 CSV 错期）与 P0-02（查询 CSV 静默少行）**并落地反例 G1；<br>2) 升级 `tools/index/`（`table_ownership.json`、内联主键/`DROP INDEX` 解析、三方 DDL 对称校验、死配置检查）与 `tools/db/sync_ddl.py`，核对清零存量 5 条卡片警告；<br>3) 获批后接入 ArchUnit（冻结存量模式）及前端 `vue-tsc`/ESLint/测试通配符扩展。 | 代码基线 `75a21cf`；依赖变更获授权 | **风险**：静态门禁误报。<br>**回滚点**：门禁脚本与 CSV 止血补丁分提交独立交付；门禁调整绝不回退 P0-01/P0-02 修复。 | 命令组 **A**（+ 获批后 **C**）；<br>反例 **G1** 绿灯；`check_index.py --strict` 0 错误 0 警告。 |
| **Wave 1**<br>技术底座、正交隔离与并发锁序收口 | 1) 建立 `bootstrap/`、`shared/`（`ErrorCode` 兼容号段、统一 `JsonCodec`、19 位 GID 精确提取、`JdbcDialectHelper`）、`adapter/{port,mock}`；<br>2) 落地 `gaussdb` vs `gaussdb,demo` 正交 Profile，**清除 `TaskAndVersionService:52` 与 `TaskBindingService:477,481` 对 `SYS_MOCK_ORG` 直查**；<br>3) 将 `TemplateRebuildService` 迁入 `@Profile("ops") module.ops` 并禁删 `CHANGE_LOG`；<br>4) 建立 `kernel/{guard,period,execution,asyncjob,audit}`，打通 `async-threshold-rows` 与台账对账孤儿作业恢复；<br>5) 落地 **P0-03 实例行锁序与锁后重验**、**P1-04 幂等回放前置鉴权**。 | Wave 0 | **风险**：锁序调整引发锁等待或 Profile 切换影响容器启动。<br>**回滚点**：按“JsonCodec/GID → Adapter/Profile → Ops 隔离 → Kernel/锁序”拆 4 个原子提交，每步 39 个既有测试全绿。 | 命令组 **A + B**；<br>反例 **G2、G5、G6、G8** 全部绿灯；`SYS_MOCK_*` 业务引用归零。 |
| **Wave 2**<br>标杆业务域拆解与纯算法引擎抽离 | 1) 抽离零框架依赖的 `engine/{formula,period,grid}` 并补毫秒级纯单测；<br>2) 按 4.1 拆解 **`module.template`**（4,114 行上帝类拆解、发布短事务二次复核、剥离启动期表 4-9 硬编码）；<br>3) 收口 **`module.approval`**（`ApprovalStateMachine`、`QualificationEvaluator`、承接 `reopenCompleted`）；<br>4) 按 4.2 拆解 **`module.fill`** 与 **`module.query`**（`MaterialController` 按域归位且 URL 不变、`FillInstanceFacade` 唯一写主表、`WorkspaceQueryProjection` 受控只读投影）。 | Wave 1 | **风险**：模板校验规则顺序、行保存人工覆盖策略或审批资格偏移。<br>**回滚点**：保持 HTTP URL 与 JSON 字段 100% 兼容；先通过 `TemplateValidateSeamTest`、`ApprovalSeamTest`、`Cr016/Cr017` 对照新旧输出一致后删旧方法。 | 命令组 **A + B**；<br>反例 **G2、G4、G5** 绿灯；`template`、`approval`、`fill` 跨表直写清零，ArchUnit `ARCH-01~06` 在此三域零豁免。 |
| **Wave 3**<br>全量后端模块收官与长事务纯化 | 1) 按 4.3 拆解 **`module.excel`**（660 行 `previewImport` POI 解析移出事务、多块同事务递进修订）与 **`module.calc`**（快照加载 + 纯引擎求值 + 短事务落库）；<br>2) 重构 **`module.fetch`**（修复 `batchFetch` 分份必传期间并接入 `AsyncTaskDispatcher`）、**`module.aggregate`**（保持汇总与联动重算同短事务）、**`module.task`**（换版迁移与版本复制全部经 `FillDataFacade` / `ApprovalFacade` / `ExecutionLedgerService` 协作）；<br>3) 全量消除新增/核心端点裸 `Map` DTO，**清零 ArchUnit 与 `table_ownership.json` 全部历史冻结豁免**。 | Wave 2 | **风险**：换版迁移实体表动态列或批量异步回执契约回归。<br>**回滚点**：逐模块独立合并验收，全套 39+ 集成测试与 openGauss 端到端冒烟兜底。 | 命令组 **A + B**；<br>反例 **G1～G8** 全绿；**ArchUnit 8 条规则零冻结豁免，`table_ownership` 37+2 表跨包直写 100% 归零**。 |
| **Wave 4**<br>前端垂直模块化与受控表格升级 | 1) 落地 `shared/utils/decimalFormat.ts`（纯字符串高精度格式化）与 `shared/report-grid`（纯受控 `CellPatch[]`，零 `props` 突变）；<br>2) 拆分 Pinia 为 `auth / context / meta` 三个强类型薄 Store；<br>3) 按 4.4 拆解 `MaterialWorkspaceView.vue`（2,180 行 → ≤300 行，接入 `WorkspaceKey` 防串页与 `useJobPoller`）及 `TemplateDesignerDialog.vue`（3,877 行 → 10 子面板）；<br>4) 迁移其余视图至 `domains/*`，开启 `tsconfig.json` `"strict": true` 且 ESLint `0 error`。 | Wave 2 契约稳定后可与 Wave 3 并行启动，Wave 3 后收官联调 | **风险**：表格键盘导航、IME 输入、多格粘贴与未保存离开拦截回归。<br>**回滚点**：按“纯函数/表格引擎 → 3 薄 Store → 工作台 → 设计器 → 其余页”分 5 步提交，严格对照 `docs/核心功能验证矩阵.md` 页面走查。 | 命令组 **A + B + C**；<br>反例 **G1、G3、G5、G7** 绿灯；`tsconfig` `strict: true` 编译通过，ESLint 0 error，功能卡片与机械索引全量同步。 |

---

## 7. 关键架构决策记录（ADR）与反过度设计说明

### 7.1 关键架构决策记录（保留既有 `ADR-0001`，新增候选 `ADR-0002 ~ ADR-0007`）

| 编号 | 决策主题 | 备选方案对比 | 最终裁决与核心依据 | 重新评估触发条件 |
|---|---|---|---|---|
| **ADR-0002** | 单 Maven 工程分包 vs 多 Maven 子模块 / 微服务 | A. 拆 10+ Maven 子模块；<br>B. 拆微服务；<br>C. 单 Maven 工程六层分包 + ArchUnit + `table_ownership` 门禁 | **选 C**。后端共 48 个主类（2.1 万行），填报、换版、审批、汇总、审计强依赖同库 ACID 事务；单工程分包配合字节码与 SQL 门禁即可零成本锁死物理边界。 | 团队规模扩张至多独立发布小组或出现异构数据源拆分需求。 |
| **ADR-0003** | Spring JDBC 具体仓储 vs ORM / 双层空接口 | A. 换 MyBatis-Plus / JPA；<br>B. `IXxxRepo + XxxRepoImpl`；<br>C. Spring JDBC 具体 Repository + `JdbcDialectHelper` | **选 C**。系统重度依赖 openGauss `JSONB`、`FOR UPDATE` 精确锁序、部分唯一索引与 `ADR-0001` 动态实体物理表；具体 JDBC 仓储最透明可控，拒绝无多实现的样板接口。 | 无（符合本系统报表引擎长期定位）。 |
| **ADR-0004** | 横切 `kernel` 与业务 `module` 无重叠切分 | A. 将实例与审批抽入 `kernel` 并保留同名 `module`；<br>B. `kernel` 仅放横切设施（守卫/周期/执行/异步/审计），实例归 `fill`、审批归 `approval` | **选 B**。彻底消除同一业务概念在 `kernel` 与 `module` 双包并存的职责分裂，同时保持 `approval -> kernel`、`fill -> approval.facade` 严格单向无环。 | 无。 |
| **ADR-0005** | 跨域复杂列表采用 `module.query` 受控只读投影 | A. 留在 `fill` 逐行调 5 个模块 Facade 内存拼装；<br>B. 建全套物化视图/CQRS 同步总线；<br>C. `module.query` 受控只读 SQL 投影（强制管辖过滤 + 禁 DML） | **选 C**。单写归属管的是 DML 写入权；对工作台列表/详情采用登记受控的只读联查投影，既避免 N+1 性能退化，又切断 `fill` 对下游模块的扇出耦合。 | 单表数据量达千万级且联查成为压测实证瓶颈时再按需引入物化索引。 |
| **ADR-0006** | 统一 `AsyncTaskHandler` + 数据库作业表 + 台账对账 | A. 引入 MQ + XXL-JOB；<br>B. Controller 内手写 `if (>5000)` 分叉；<br>C. `AsyncTaskDispatcher` + `ProgressReporter` + `EXECUTION` 对账恢复 | **选 C**。监审属企业内部低并发、单批中大明细场景，零新增运维中间件即可统一同步/异步执行路径、真实分批进度与停机幂等恢复。 | 需要多实例跨节点任务抢占调度或分布式限流时。 |
| **ADR-0007** | 受控 `ReportGrid` + 页面 Composable 草稿 + 3 薄 Pinia Store | A. 引入商业表格或全塞入全局 Pinia；<br>B. 表格原地改 `props`；<br>C. `ReportGrid` 发 `CellPatch[]` + 页面 `useBlockDraft` + 3 薄 Store | **选 C**。保留现有多级表头、策略缓存与矩阵粘贴定制成果，仅消除 `props` 原地突变与巨型组件状态缠绕，回归风险最低。 | 出现经业务正式确认的多人实时协同编辑需求时。 |

### 7.2 反过度设计“明确不做”红线清单（Out of Scope）

1. **不换栈、不拆微服务、不引重中间件**：不引入 MyBatis-Plus/JPA、Redis、RabbitMQ/Kafka、XXL-JOB、Seata、Nacos，不替换 Element Plus 表格底座。
2. **不造样板代码与重型抽象**：不为 37 张表生成通用 `BaseRepository/BaseService/BaseController`，不建无多实现的 `Impl` 接口对，不引入进程内 Domain Event Bus 异步解耦同库事务，不构建自研 SQL AST 方言生成器。
3. **不破坏对外路由与既有测试契约**：不改动 `/api/v1/...` 既有 URL 路径与前端路由表，不推翻现有对外错误码字符串，不回写篡改已交付的 `V1~V18` 迁移脚本内容，不将 DBA 独立交付的实体物理表（`V16/V18`）塞入 `GaussDbSchemaMigrator` 自动建表。
4. **不越权替业务拍板未决项**：在 `Q07`（精度舍入细则）、`Q15`（全系统批量事务粒度与异步扩展范围）、`Q17`（审计日志归档留存周期）正式签署 CR 前，严守现行规格书与验收追踪矩阵语义。

---

## 附录：Wave 0 立即启动检查清单（Day-1 Actionable Checklist）

在动手编写第一行重构代码前，技术负责人与实施工程师按序逐项打勾确认：

- [ ] **1. 工作区与基线健康度复核**
  - [ ] 确认当前分支基于干净基线（`git status` 无未授权脏改动），已启用仓库钩子 `git config core.hooksPath .githooks`。
  - [ ] 运行基线测试并记录耗时与通过数：`(cd backend && mvn test)`（39 个测试类全绿）、`(cd frontend && npm test && npm run build)` 全绿。
  - [ ] 运行 `python3 tools/index/gen_index.py --check` 与 `python3 tools/index/check_index.py -v`，确认当前为 `0 错误、5 条卡片过期警告`。
- [ ] **2. 开发/测试期工具依赖变更申请（遵守 `AGENTS.md` 授权红线）**
  - [ ] 提交依赖变更清单请用户/负责人明确批准：
    1) `backend/pom.xml`：新增 `com.tngtech.archunit:archunit-junit5:1.3.0`（`<scope>test</scope>`）；
    2) `frontend/package.json`：新增 `vue-tsc`、`eslint`、`@eslint/js`、`typescript-eslint`、`eslint-plugin-vue`（`devDependencies`，锁定精确兼容版本并更新 `package-lock.json`）。
- [ ] **3. P0 数据交付错误先行止血（独立小 PR，不绑架后续大重构）**
  - [ ] 修复 **P0-01**：`frontend/src/views/fill/MaterialWorkspaceView.vue:1800` 单单位明细跨页 CSV 导出补传 `periodKey: activePeriodKey.value` 并校验每页返回期别与 `dataRev` 一致。
  - [ ] 修复 **P0-02**：新增受控查询 CSV 导出通道并移除 `frontend/src/views/fill/QueryMaterialPanel.vue:327` 对无效 `includeAllRows=true` 的静默单页降级。
  - [ ] 编写并跑通反例 **G1** 自动化测试。
- [ ] **4. `tools/index/` 与 DDL 守护脚本先行就位**
  - [ ] 编写 `tools/db/sync_ddl.py`（从 `backend/src/main/resources/db/gaussdb` 单向同步至 `database/gaussdb` 并支持 `--check`）。
  - [ ] 落地 `tools/index/table_ownership.json`（录入第 3.1 节 37+2 张表目标 Owner 与当前存量冻结例外清单，标记每条存量例外的清除波次 Wave 1/2/3）。
  - [ ] 增强 `tools/index/indexlib.py`（支持列内联 `PRIMARY KEY`、`DROP INDEX`、部分唯一索引 `WHERE` 谓词）与 `tools/index/check_index.py`（接入表归属 DML 检查、三方 DDL 结构等价检查、`report.*` 死配置检查）。
  - [ ] 逐一核对并更新 5 张过期警告功能卡片（`aggregate`、`job-audit`、`query-material`、`template-bundle`、`template-excel-import`），重新运行 `python3 tools/index/gen_index.py` 与 `python3 tools/index/check_index.py --strict` 直至 **0 错误、0 警告**。
- [ ] **5. ArchUnit、前端测试发现路径与隔离高斯验收环境就绪**
  - [ ] 扩展 `frontend/package.json` 的 `npm test` 匹配模式覆盖 `src/{utils,shared,domains}/**/*.test.ts`，接入 `vue-tsc` 与 ESLint 配置文件。
  - [ ] 创建 `ArchitectureGuardTest.java`（含 `ARCH-01 ~ ARCH-08` 及存量冻结基线），确认 `mvn test` 自动执行通过。
  - [ ] 在本地隔离 Docker 环境（空卷，不污染任何共享库）准备 openGauss 容器，验证 `database/ddl/V16` 与 `V18` 可正常预置，为 Wave 1 切换 `SPRING_PROFILES_ACTIVE=gaussdb,demo` 冒烟做好准备。
