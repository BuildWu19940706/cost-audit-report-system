# 天然气管输定价成本监审报表系统 · 架构重构双方案对比评审报告

- **评审角色**：架构评审委员会主审首席架构师（独立裁判）
- **评审日期**：2026-12-23
- **代码核验基线**：`HEAD (75a21cf)`（严格只读核查仓库全部 48 个主 Java 类、39 个测试类、31 个前端文件、4 处 SQL 目录共 36 份脚本及 `tools/index/` 工具链）
- **受审方案**：
  - **方案 A（Codex）**：`docs/architecture-refactor/2026-12-23/proposal-codex.md`
  - **方案 B（Antigravity）**：`docs/architecture-refactor/2026-12-23/proposal-antigravity.md`

---

## 评审摘要与主审结论

经对两份候选方案进行逐章比对与 **20 项定向/随机源码反查（每方各 10 项）**，评审委员会裁定如下：

1. **量化总分**：**方案 A（Codex）得 93.5 / 100 分，方案 B（Antigravity）得 81.0 / 100 分**。
2. **胜出底稿**：选定 **方案 A（Codex）** 作为终版重构方案的**核心事实基线与并发/安全架构底稿**。方案 A 在代码事实准确度上近乎零误差，且穿透表面代码风格，精准捕获了 **分份明细全量 CSV 错期交付（P0-01）**、**查询资料全量 CSV 静默少行（P0-02）**、**保存与提报/冻结 MVCC 并发写穿透（P0-03）**、**幂等回放早于 `WriteGuard` 鉴权（P1-05）**、**JDBC `NUMERIC(19)` 返回 `BigDecimal` 绕过 `Long` 序列化器（P1-06）** 以及 **H2 缺失高斯 3 条部分唯一索引约束（P1-08）** 等致命工程隐患。
3. **跨方案融合**：方案 A 存在“`kernel.approval/material` 与 `module.approval/fill` 概念双轨割裂”、“行文电报式浓缩缺可视化架构图”、“异步进度反馈与巨型设计器组件拆解偏简略”以及“漏检 `TaskBindingService` 直查 `SYS_MOCK_ORG`”等短板；而 **方案 B（Antigravity）** 在 **`kernel` 横切层与 `module` 领域层职责切分**、**显式 `ApprovalStateMachine` 与 `FillInstanceFacade` 封装**、**`ProgressReporter` 真实进度回调与孤儿作业恢复**、**前端纯字符串高精度十进制格式化器与 3,877 行设计器子面板拆解**、**三层可落地工程门禁结构** 上设计极为清晰。终版方案以 A 为骨、融 B 之长，并剔除查实的全部失实误报与过度设计。

---

## 1. 源码抽查核验表（打假防幻觉实证）

主审直接读取仓库源码与迁移脚本，对双方各抽查 **10 处** 关键证据断言，核验结果如下：

### 1.1 方案 A（Codex）源码抽查核验表（10 项：9 项真实 / 1 项部分偏差 / 0 项失实）

| 抽查编号 | 方案 A 原文断言摘要 | 仓库源码实证核对 | 判定结论 |
|---|---|---|---|
| **A-01** | **超长方法 Top 10 统计**（1.2 节）：第 1 名 `ExcelService#previewImport` `901–1560`（660 行），第 2 名 `TemplateExcelImportService#previewExcel` `172–658`（487 行），第 4 名 `FetchExecutionService#previewFetch` `79–492`（414 行），第 5 名 `MaterialFillService#saveBlockData` `851–1149`（299 行）。 | 直接调用 `tools/index/indexlib.py#parse_java` 扫描 48 个主 Java 类并回读源文件：`ExcelService.java:901-1560`（跨行签名，确为 660 行）、`FetchExecutionService.java:79-492`（确为 414 行），**前 10 名类名、方法名、起止行号与行数 10 项 100% 一字不差**。 | **真实** |
| **A-02** | **7 对包级直接双向导入边**（1.2 节）：列出 `common ↔ adapter`（`WriteGuardService:3–4` vs `MenuAuthAdapter:3`、`MockMenuAuthAdapter:3–5`）、`fill ↔ aggregate`、`fill ↔ calc`、`fill ↔ fetch`、`calc ↔ template`、`task ↔ fetch`、`task ↔ template` 及精确行号。 | 逐一核对 11 个 Java 文件头部 `import` 行号，例如 `MaterialController.java:7,9,10`、`TemplateService.java:6`（导入 `calc.FormulaExpressionEngine`）、`TemplateRebuildService.java:8`（导入 `task.TaskBindingService`），**全部 16 处行号 100% 命中**。 | **真实** |
| **A-03** | **P0-01 分份明细全量 CSV 错期交付**（1.4 节）：`MaterialWorkspaceView.vue:1094–1115` 读详情带 `periodKey`，但 `:1783–1814` 单单位明细跨页重取仅带块与页码；`PeriodResolver:101–121` 缺省回退末年。 | 核查 `MaterialWorkspaceView.vue:1800-1802`：`api.get('/materials/' + relUnitGid.value, { params: { blockKey: activeBlockKey.value, pageNum: page, pageSize: 5000 } })` **确未传 `periodKey`**；`PeriodResolver.java:112-119,136` `normalizeForRead` 在 `periodKey` 为空时返回 `defaultPeriod(mp)`（即任务末年 `YEAR:<END_YEAR>`）。非末年查看多页明细导出 CSV 必然错期。 | **真实** |
| **A-04** | **P0-02 查询资料分页 CSV 静默少行**（1.4 节）：`QueryMaterialPanel.vue:316–333` 传 `includeAllRows=true`，但 `MaterialController:45–62` 固定传 `false`，`QueryReportService:275–295` 分页时只装当前页，前端退回 `full.rows` 提示成功。 | 核查 `QueryMaterialPanel.vue:327-328` 传 `params: { includeAllRows: true }` 并取 `full.allMatchedRows ?? full.rows`；但 `MaterialController.java:60-61` 明确注释并硬编码 `executeMaterialQuery(..., false)`，`QueryReportService.java:281,294` 在 `false` 时不输出 `allMatchedRows`，导致超过 1 页时只导出当前页（默认 20 行）却提示导出成功。 | **真实** |
| **A-05** | **P0-03 保存与提报/冻结并发穿透**（1.4 节）：`MaterialController:254–262,318–331` 在审批事务外计算 `hasData`；`ApprovalService:224–244` 仅按轮次修订推进、实例状态只按主键更新；`MaterialFillService:1353–1380` 后段锁块状态且仅比较 `DATA_REV`。 | 核查 `MaterialController.java:260,328` 确在事务外调 `hasAnyBusinessData`；`ApprovalService.java:225-244` 更新轮次 `ROUND_REV` 后执行 `UPDATE OOS_PC_SOURCE_IND_REL_UNIT ... WHERE REL_UNIT_GID = ?`（既未 `FOR UPDATE` 实例行，也不改变 `DATA_REV`）；若保存先通过 `WriteGuard` 初检，提报或冻结先提交，滞后的保存执行 `MaterialFillService.java:1372` `WHERE REL_UNIT_GID = ? AND DATA_REV = ?` 仍会命中并篡改已进入只读审核节点的报表。 | **真实** |
| **A-06** | **P1-04 分份资料批量取数必败与阈值硬编码**（1.4 节）：`application.yml:20` 阈值 5000 未被读取；`DataCompileView.vue:635–665` 与 `MaterialController:347–363` 批量取数传 `periodKey = null`，触发 `FetchExecutionService:143` 分份校验拒绝。 | 核查 `MaterialController.java:207` 直接硬编码 `sourceRows > 5000`；`MaterialController.java:358` `batchFetch` 硬编码 `previewFetch(relUnitGid, blockKey, planKey, null, ...)`，而 `FetchExecutionService.java:143` 调 `periodResolver.normalizeForWrite(relUnitGid, periodKey)`，分份资料传 `null` 直接抛 `PERIOD_REQUIRED`。 | **真实** |
| **A-07** | **P1-05 幂等回放分支早于 `WriteGuard`**（1.4 节）：`FetchExecutionService:509–527` 与 `ExcelService:1591–1607` 两类提交的 `COMMITTED` 已完成分支均早于 `writeGuard`。 | 核查 `FetchExecutionService.java:509-511`（`writeGuard` 在 `L527`）与 `ExcelService.java:1591-1593`（`writeGuard` 在 `L1605`），两者均在未验证当前用户菜单权限与单位管辖范围前直接返回 `{"status":"COMMITTED","idempotent":true}`。 | **真实** |
| **A-08** | **P1-06 JDBC `NUMERIC(19)` 返回 `BigDecimal` 绕过 `Long` 序列化器**（1.4 节）：`WebConfig:49–52` 只定制 `Long`，`TaskBindingService#previewRebind:444–447` 的 `frozenBlockers` 直接取 JDBC Map。 | 核查 `WebConfig.java:49-52` 仅注册 `Long.class` 与 `Long.TYPE` 的 `ToStringSerializer`；`TaskBindingService.java:445-447` 直接将 `queryForList` 返回的 `inst.get("REL_UNIT_GID")`（openGauss PostgreSQL 驱动对 `NUMERIC(19)` 返回 `BigDecimal`）塞入响应 Map，JSON 序列化为 19 位裸数字导致前端 `JSON.parse` 精度截断。 | **真实** |
| **A-09** | **P1-08 / 3.5 双库 3 条部分唯一索引差异**：高斯 `UK_REL_UNIT_NEW_LINK`、`UK_RPT_TMPL_COMMON_CODE`、`UK_RPT_ROUND_OPEN` 为带谓词唯一索引，H2 三者仅为普通索引。 | 逐行比对 `db/gaussdb` 与 `db/h2` 的 `V2:79-81`、`V3:777-780,836-839` 及 `V11:1-12`：`V11` 仅在 H2 将 `UK_RPT_TMPL_VER_PUB_REQ` 和 `UK_RPT_TMPL_TASK_CODE` 升级为 `UNIQUE INDEX`，上述 3 条索引在 H2 中确仍为非唯一的 `CREATE INDEX`。 | **真实** |
| **A-10** | **P0-04 / 3.1 表 #35 / 3.5 业务直查 `SYS_MOCK_ORG` 范围**：全文 3 处均仅指认 `TaskAndVersionService:52` 直连 `SYS_MOCK_ORG`。 | 核查全库 SQL 发现除 `TaskAndVersionService.java:52` 外，**`TaskBindingService.java:477,481` 在 `previewRebind` 中同样存在 2 处直查/JOIN `SYS_MOCK_ORG` 的 SQL**。若仅按方案 A 修复，切生产库后换版预检仍会因缺 `SYS_MOCK_ORG` 表崩溃。 | **部分偏差**（漏检 1 类 2 处） |

---

### 1.2 方案 B（Antigravity）源码抽查核验表（10 项：4 项真实 / 3 项部分偏差 / 3 项失实）

| 抽查编号 | 方案 B 原文断言摘要 | 仓库源码实证核对 | 判定结论 |
|---|---|---|---|
| **B-01** | **后端超长方法 Top 10 榜单**（1.1 节）：将 `TemplateExcelImportService#previewExcel`（487 行）列为全后端第 1 名，榜单第 10 名仅 159 行。 | 源码实测全后端第 1 超长方法为 `ExcelService#previewImport`（`L901-1560`，**660 行**），第 4 名 `FetchExecutionService#previewFetch`（**414 行**），第 5 名 `MaterialFillService#saveBlockData`（**299 行**），第 6 名 `ExcelService#renderMaterialSheet`（**292 行**），第 7 名 `CalcAndValidateService#evalAst`（**286 行**）。方案 B 因自编正则未匹配跨行方法签名，**Top 10 漏检了整整 5 个大方法**。 | **失实**（统计漏检） |
| **B-02** | **P0-5(3) 高精度漏网点断言**（1.2 节 & 3.2.1 节）：指责 `ExcelService.java:L1767` 使用 `cell.setCellValue(bd.doubleValue())` 存在大数截断风险，并在 3.2.1 提出“对有效数字 `<= 15` 位写原生数值、超 15 位写文本”。 | 读取 `ExcelService.java:1762-1768`：源码 `L1763` **早已实现 `if (bd.precision() > 15) { cell.setCellValue(bd.toPlainString()); cell.setCellStyle(textStyle); } else { cell.setCellValue(bd.doubleValue()); ... }`**！方案 B 仅凭 grep `doubleValue()` 断章取义误判为 P0 缺陷，并将源码现有保护原封不动当作新方案写出。 | **失实**（断章取义误报） |
| **B-03** | **3.2.5 数据库主键缺失断言**：要求“补正 `OOS_PC_RPT_CUSTOM_TYPE` 主键约束”。 | 读取 `db/gaussdb/V5__enhance_prototype_features.sql:6-7` 与 `db/h2/V5__enhance_prototype_features.sql:6-7`：两库建表语句第一列均为 **`TYPE_GID BIGINT PRIMARY KEY`**，主键约束早已存在！方案 B 仅查看了 `docs/index/generated/db.md`（因 `indexlib.py:417-423` 只解析表级 `CONSTRAINT ... PRIMARY KEY` 未识别列级内联 `PRIMARY KEY`），未遵循 `AGENTS.md` 回查原始 DDL 脚本即臆断缺主键（注：该列 `BIGINT` 与其他表 `NUMERIC(19)` 类型风格不一致属实）。 | **失实**（盲信机械索引） |
| **B-04** | **5.1 节 ArchUnit 规则 `ARCH-05` 定义**：`noClasses().that().resideInAPackage("..module.(*)..").should().dependOnClassesThat().resideInAnyPackage("..module..infra..", "..module..application..", "..module..domain..")` | ArchUnit 中 `(*)` 切片捕获语法仅在 `SlicesRuleDefinition.slices().matching(...)` 中生效；在 `noClasses().that().resideInAPackage("..module.(*)..")` 中 `(*)` 只是普通单段包通配符，**不会自动排除本模块自身**，直接运行会导致 `module.fill.application` 访问本模块 `module.fill.infra` 被判定违规而全量报错。 | **部分偏差**（门禁代码不可直接运行） |
| **B-05** | **3.2.5 节迁移锁方案 & Wave 1 Docker 冒烟命令**：建议 `GaussDbSchemaMigrator` 引入 `pg_advisory_lock`；Wave 1 规定给 Mock 标 `@Profile({"local","demo"})` 后用 `SPRING_PROFILES_ACTIVE=gaussdb` 启动 Docker 冒烟。 | 1) `GaussDbSchemaMigrator.java:58-66` 当前每次用独立 `dataSource.getConnection()` 跑脚本、再用 `jdbcTemplate` 记账，跨连接使用会话级 `pg_advisory_lock` 锁不住且在多形态 GaussDB 中兼容性存疑；<br>2) `docker-compose.yml:27` 当前配置为 `SPRING_PROFILES_ACTIVE: gaussdb` 且仓库尚无真实外部适配器实现，若给 Mock 标 `@Profile({"local","demo"})` 后按方案 B Wave 1 跑 `SPRING_PROFILES_ACTIVE=gaussdb` 冒烟，容器必因 `NoSuchBeanDefinitionException` 直接崩溃（且漏了预执行 `database/ddl/V16,V18`）。 | **部分偏差**（自相矛盾/兼容性隐患） |
| **B-06** | **1.1 前端统计口径 & P1-2 DTO 统计**：称“前端 28 个源码文件 / 14,405 行、504 处 `any`、105 处 `api.*`”及“88 个端点几乎零强类型 DTO”。 | 实测 `14,405` 行是将 **3 个 `.test.ts` 测试文件计入源码**却**漏算了 3 个 `.css` 样式文件（633 行）**（剔除测试后真实 28 个前端文件为 14,686 行，`any` 511 处，`api.*` 107 处）；后端虽广泛使用裸 `Map`，但 `ExcelController.MergedExportRequest`、`ApiResponse<T>` 等已有约 10 个强类型 Record/DTO，且 `JsonUtils.java:85` 已有 `parseMapExact` 未被方案 B 提及。 | **部分偏差**（统计口径混杂） |
| **B-07** | **P0-1 外部适配器无隔离与业务直查 `SYS_MOCK_ORG`**：指认 3 个 `Mock*Adapter` 均无 `@Profile`，且 `TaskAndVersionService.java:L52`、`TaskBindingService.java:L477,L481` 绕过 `OrgAdapter` 直查 `SYS_MOCK_ORG`。 | 逐文件核查 `MockOrgAdapter.java:10`、`MockMenuAuthAdapter.java:12`、`MockExternalFetchAdapter.java:12` 均仅标 `@Component`；`TaskAndVersionService.java:52` 与 `TaskBindingService.java:477,481` 三处直查 `SYS_MOCK_ORG` 行号全部 100% 准确（比方案 A 更完整）。 | **真实** |
| **B-08** | **P0-2 跨表越权写与 `reopenCompleted` 绕过审批服务**：`OOS_PC_SOURCE_IND_REL_UNIT` 被 7 个服务直接写，`MaterialFillService.java:L1256-L1325` 直接 `UPDATE OOS_PC_RPT_APPROVAL_ROUND` 并 `INSERT OOS_PC_RPT_APPROVAL_ACTION`。 | 核查 `MaterialFillService.java:1256-1324`：`L1275` 直接 `UPDATE` 旧轮次为 `INVALIDATED`、`L1289` 直接 `INSERT` `REOPEN_RESET` 动作、`L1301` 直接 `INSERT` 新 `DRAFT` 轮次，7 方写主表与 5 方写轮次表统计完全属实。 | **真实** |
| **B-09** | **P1-4 & 5.3 死配置、死表与 `V16/V18` 双本差异**：`report.async-threshold-rows`、`report.db-dialect`、`SYS_MOCK_ORG_TRANSFER` 全库 0 处 Java 引用；`db/h2/V16,V18` 与 `database/ddl/V16,V18` 内容不同且被 `check_exceptions.json` 跳过。 | 全仓扫描证实 `async-threshold-rows`、`db-dialect`、`SYS_MOCK_ORG_TRANSFER` 在 `backend/src/main/java` 中均为 0 引用；二进制比对确认 `h2/V16,V18` 与 `database/ddl/V16,V18` 字节不等，`tools/index/check_exceptions.json` 确实静态豁免了这两份脚本。 | **真实** |
| **B-10** | **P2-2 启动期特定报表业务硬编码**：`TemplateService#ensureTable49PresetStructure`（`L418-L450`）在 `ApplicationReadyEvent` 中硬编码匹配 `COST_0e182f78_S25`/`S19`/`%4-9%社会保险%` 并改写草稿结构。 | 核查 `TemplateService.java:418-470`：确有 `@EventListener(ApplicationReadyEvent.class)` + `@Transactional`，硬编码 SQL 过滤特定调查表编码/名称并 `FOR UPDATE` 插入 `PLACE_NAME` 维度项（方案 A 未检出此项）。 | **真实** |

---

## 2. 五维度打分与横向对比表

| 评分维度（满分） | 方案 A（Codex） | 方案 B（Antigravity） | 胜出方 | 主审逐项深度点评 |
|---|---:|---:|---|---|
| **1. 代码事实准确度与诊断深度**<br>（25 分） | **24.0** | **18.0** | **方案 A** | **方案 A 展现出压倒性的代码洞察力**：统计口径与官方 `indexlib.py` 100% 吻合，零伪造零误报，且深挖出 P0-01（CSV 错期）、P0-02（查询 CSV 少行）、P0-03（保存与提报并发写偏序）、P1-05（幂等回放绕过守卫）、P1-06（JDBC `NUMERIC(19)` 返回 `BigDecimal` 漏转字符串）等真正会引发生产事故的深层缺陷，仅漏检 `TaskBindingService` 两处 `SYS_MOCK_ORG`。**方案 B** 检出了启动期表 4-9 硬编码与死配置，但出现 3 处失实误报/漏统计（漏掉 660 行第 1 长方法、误报 `ExcelService:1767`、盲信 `db.md` 误判 `CUSTOM_TYPE` 缺主键），且未触及运行期并发与导出错期/少行缺陷。 |
| **2. 目标架构规范性与克制度**<br>（25 分） | **23.0** | **22.0** | **方案 A** | 双方均正确坚持单 Maven 工程 + Spring JDBC + Vue 3 现有技术栈。**方案 A 更克制务实**：明确拒绝单实现 `Repository + Impl` 空接口样板，将高频跨域列表查询放入 `module/query` 受控只读投影以避免 N+1 Facade 拼装，对外错误码字符串保持冻结零破坏；短板是 `kernel.{material,approval}` 与 `module.{fill,approval}` 造成同一领域双包割裂，且全文无架构图、电报式行文偏晦涩。**方案 B 层次划分与可视化表达极佳**，`kernel` 仅放横切基座（守卫/期间/审计/作业/执行台账），领域模型完整留在 `module.fill` 与 `module.approval`，但对小模块一刀切 5 层子包及引入 `SqlDialect` 略显偏重。 |
| **3. 核心难点拆解质量**<br>（20 分） | **19.0** | **17.0** | **方案 A** | **方案 A 在事务一致性与并发协议上更为老辣**：给出了跨表操作按 `REL_UNIT_GID` 升序加锁与锁后重验节点/冻结/`hasData`/修订的闭环协议，且对 `UnitAggregationService` 审慎指出“来源不可复验时不盲目拆短事务牺牲一致性”；前端给出 `WorkspaceKey` 请求代次防串页与 `CellPatch[]` 协议。**方案 B** 在 `ApprovalStateMachine` 转移矩阵、`FillInstanceFacade#updateBlockStateAtomic`、`AsyncTaskHandler + ProgressReporter` 分批进度回调、前端纯字符串十进制格式化器及 3,877 行 `TemplateDesignerDialog` 10 子面板拆解上比方案 A 更细致直观，但短事务拆分（如 `publishDraft` 事务外校验后未重验修订与依赖）缺少并发复核防线。 |
| **4. 前后端与双库治理完整性**<br>（15 分） | **14.0** | **11.5** | **方案 A** | **方案 A 彻底摸清了双库与容器环境的底细**：不仅查清四目录 16 vs 18 脚本字节关系，还精准锁定 H2 退化为非唯一普通索引的 3 条高斯部分唯一索引，并针对 `docker-compose.yml` 现状提出 `gaussdb`（生产）与 `gaussdb,demo`（高斯演示）正交 Profile 设计。**方案 B** 提供了实用的 `sync_ddl.py` 与死配置检查，但漏检 H2 三条唯一索引退化问题，所提跨连接 `pg_advisory_lock` 存在会话错位隐患，且未改 `docker-compose.yml` Profile 会导致本地高斯容器冒烟直接启动失败。 |
| **5. 自动化门禁与分波次可执行性**<br>（15 分） | **13.5** | **12.5** | **方案 A** | **方案 A 的验收脚本与反例极具实战价值**：设计了 G1~G8 八组并发/错期/唯一约束必测反例，给出的 openGauss Docker 冒烟脚本完整涵盖 `database/ddl/V16,V18` 预执行与 `/entity-catalogs/sync-status` 4 项目录断言，并提醒前端测试迁移需扩大 `npm test` 匹配路径；不足是未给 ArchUnit 具体代码与 `tsconfig` 阶梯严格化路径。**方案 B** 给出了清晰的 ArchUnit + `vue-tsc` + ESLint + `check_index.py` 三层门禁框架与 Wave 3/4 并行节奏，但 `ARCH-05` ArchUnit 语法有误会误杀模块内调用，Docker 冒烟命令缺少 `demo` Profile 与 V16/V18 注入步骤。 |
| **总分（100 分）** | **93.5** | **81.0** | **方案 A 胜出** | **以方案 A 为主方案底稿，定向吸收方案 B 的包边界命名、状态机/进度条封装、大组件拆分与三层门禁代码化设计。** |

---

## 3. 核心分歧裁决（ADR 架构对比裁决）

针对两份方案在关键设计上的 **8 项核心分歧**，主审首席架构师给出最终定稿裁决：

### 裁决 1：顶层分包与 `kernel` vs `module` 边界（解决领域双轨割裂）
- **方案分歧**：方案 A 将实例主表与审批轮次表抽入 `kernel.material` / `kernel.approval`，同时又保留 `module.fill` / `module.approval`；方案 B 将 `kernel` 限定为技术与业务横切基座（`guard`、`period`、`audit`、`asyncjob`、`execution`），资料实例主表归 `module.fill`、审批轮次与动作表归 `module.approval`。此外方案 A 单列 `bootstrap/` 装配包，方案 B 将 `WebConfig` 放在 `adapter.web`。
- **最终裁决**：**采纳方案 B 的 `kernel`/`module` 领域切分 + 方案 A 的 `bootstrap` 独立装配层**。
- **裁决理由**：同一个“审批”或“资料填报”领域绝不能拆成 `kernel.approval` 与 `module.approval` 两个同名包，否则必然造成职责边界模糊。`module.approval` 本身不反向依赖 `fill/calc/aggregate`，作为独立底层业务域通过 `ApprovalFacade` 暴露状态流转、重开与资格派生即可保持严格单向无环；`OOS_PC_SOURCE_IND_REL_UNIT` 归属 `module.fill`，由 `FillInstanceFacade` 唯一封装行锁与修订/块状态更新。顶层保留 `bootstrap/` 统一承载 Spring 配置、拦截器、线程池与 `GaussDbSchemaMigrator`，让 `adapter/` 纯粹服务于外部系统防腐。

### 裁决 2：单工程 vs 多 Maven 子模块，以及模块内分层与接口克制度
- **方案分歧**：双方均同意不拆 Maven 子模块；但在模块内部，方案 B 要求 10 个模块统一 `api / application / domain / infra / facade` 五层；方案 A 要求 `api / web / application / domain / infra.jdbc`，且强调**本域应用层直接注入具体 JDBC 类，不为单实现数据访问建空接口**。
- **最终裁决**：**子包命名统一为 `web / application / domain / infra / facade`（轻量模块按需裁剪不建空包），接口定义严格执行方案 A 的“三才建接口”克制原则**。
- **裁决理由**：`web/`（REST Controller + HTTP DTO）与 `facade/`（跨模块 Java 公开契约）比方案 A 用 `api/` 指代内部接口更直观、无歧义；同时严禁在 `infra/` 层制造 `IXxxRepository + XxxRepositoryImpl` 样板代码——仅在 `adapter.port`（外部替换）、`module.*.facade`（跨模块边界）和真正的多策略算法（如模板分项校验器、异步任务处理器）处定义 `interface`。

### 裁决 3：`WriteGuardService`、审批状态机与 MVCC 并发锁序协议
- **方案分歧**：方案 B 侧重静态结构收口（`ApprovalStateMachine` 显式状态矩阵 + `FillInstanceFacade#updateBlockStateAtomic`）；方案 A 侧重运行时并发正确性（显式 `ChangeOrigin` 区分手填/取数/导入/计算/汇总以保留 AT80 代填规则，统一锁序并在持锁后二次复核节点、冻结、`hasData` 与修订号）。
- **最终裁决**：**两者强制合流——“显式状态机 + 统一行锁序 + 锁后重验”三位一体**。
- **裁决理由**：只有静态 `ApprovalStateMachine` 而无实例行锁互斥，无法阻止 P0-03（提报不递增 `DATA_REV` 导致滞后保存穿透写入只读节点）；反之只有锁序而无显式状态机类，状态规则仍散落多处。定稿要求：所有写数据与改状态（提报/审核/撤回/冻结/重开/换版）在落库短事务内统一按 `REL_UNIT_GID` 升序对 `OOS_PC_SOURCE_IND_REL_UNIT` 加 `FOR UPDATE` 行锁，锁后通过纯函数 `WritePolicy`（含 `ChangeOrigin`）复核最新节点、冻结状态、绑定修订与 `hasData`，且**所有幂等回放分支（`commitFetch`、`commitImport`、`submit`）必须先通过权限与管辖范围校验再返回回放结果**。

### 裁决 4：工作台与列表跨域查询归属（Facade 内存拼装 vs `module.query` 受控只读投影）
- **方案分歧**：方案 B 将 `listMaterials`、`getMaterialDetail` 留在 `module.fill`；方案 A 将工作台列表与跨域只读联查剥离至 `module.query` 作为受控只读 SQL 投影。
- **最终裁决**：**采纳方案 A，跨域聚合展示归入 `module.query` 受控只读投影（Read Projection）**。
- **裁决理由**：37 张表的单写归属（Single Owner）约束的是 **DML 写权限**。工作台列表一次需展示任务范围、绑定版本、实例状态、审批资格与锁定取数方案，若强留在 `fill` 并逐行调 5 个域的 Facade，会产生 N+1 查询退化或迫使 `fill` 重新耦合全系统。将其收口至 `module.query` 的只读投影类（强制注入 `OrgPort` 管辖单位过滤、ArchUnit + `check_index.py` 双重禁止任何 DML），是兼顾架构洁净度与 JDBC 性能的最优解。

### 裁决 5：错误码治理与 19 位 GID / 高精度金额契约
- **方案分歧**：方案 B 主张新建 `AUTH_* / CONFLICT_*` 枚举前缀改写错误码；方案 A 主张冻结现有对外字符串错误码，按内部号段分类登记，并重点解决 JDBC `NUMERIC(19) -> BigDecimal` 绕过 `Long` 序列化器及 `JsonUtils` 双轨 `ObjectMapper` 问题。
- **最终裁决**：**引入 `shared.error.ErrorCode` 强类型枚举（绑定 `HttpStatus`、内部号段与 `retryable`），但对外 JSON `code` 字符串保持与既有冻结契约 100% 兼容；统一 `JsonCodec` 并强制 DTO/RowMapper 转换 GID 为 `String`（或 Java `Long` 经全局 `ToStringSerializer` 输出）**。
- **裁决理由**：保持对外错误码字符串稳定可让现有 39 个后端验收测试平滑过关并避免前端误判；同时禁止任何接口直接把 `jdbcTemplate.queryForList` 的原始 `Map`（含 `BigDecimal` 形态的 `NUMERIC(19)` 主键）直接序列化出网。

### 裁决 6：环境 Profile 隔离与 `TemplateRebuildService` 处置
- **方案分歧**：方案 B 仅用 `@Profile({"local","demo"})` 隔离 Mock；方案 A 提出**数据库维度（`local` / `gaussdb`）与运行模式维度（`demo` / 生产默认 / `ops`）正交组合**。对 `TemplateRebuildService`，方案 B 移入 `module.ops` 加 `@Profile("ops")` 并严禁物理删除 `CHANGE_LOG`。
- **最终裁决**：**采纳方案 A 的正交 Profile（本地 `local`、高斯演示验收 `gaussdb,demo`、生产 `gaussdb` 禁 Mock 且 Fail-Fast）+ 方案 B 的 `module.ops`（`@Profile("ops")`）物理隔离与审计日志 `Append-Only` 铁律**。
- **裁决理由**：既保障生产环境绝不混入演示账号与 `SYS_MOCK_*` 数据，又确保现有 `docker-compose.yml`（显式设为 `gaussdb,demo`）能继续作为 openGauss 真实数据库自动化冒烟环境；同时封死在线接口物理删除 `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION` 的合规风险。

### 裁决 7：长事务拆解与统一同步/异步作业框架
- **方案分歧**：方案 A 的 `JobDispatcher` 聚焦 `FETCH_COMMIT` 幂等与执行台账状态对账；方案 B 提供带 `ProgressReporter` 分批进度回调与 `AsyncJobRecoveryRunner` 启动期孤儿任务恢复的泛型 `AsyncTaskHandler<P, R>`，但对 `publishDraft` / `aggregate` 拆短事务略激进。
- **最终裁决**：**异步框架融合方案 B 的 `ProgressReporter` + 配置化阈值 `${report.async-threshold-rows:5000}` 与方案 A 的“`EXECUTION` 台账优先对账恢复”；事务拆解严格遵守“重 I/O 移出事务，但短事务提交内必须重验乐观锁修订与依赖快照”**。
- **裁决理由**：重启恢复孤儿 `RUNNING` 作业时，不能如方案 B 那样一刀切标 `FAILED`，而应如方案 A 所述先查关联 `OOS_PC_RPT_EXECUTION.EXEC_STATE`——若底层事务在停机前已 `COMMITTED` 则补标 `COMPLETED`，未提交才标 `FAILED`，确保作业状态与业务真实落库状态严格一致。同时对 `UnitAggregationService` 保持“汇总落库与联动公式重算同处一个短事务共同提交/回滚”，仅将前置组织树查询移出锁外并在锁内复验来源取数资格。

### 裁决 8：双库 DDL 治理与前端重构粒度
- **方案分歧**：方案 B 提议 `SqlDialect` 与跨连接 `pg_advisory_lock`；方案 A 提议轻量 `JdbcDialectHelper`、同连接迁移记账及 H2 三条唯一索引专项补齐。前端方面，方案 A 强在 CSV 错期/少行修复与 `WorkspaceKey` 竞态控制，方案 B 强在纯字符串 `formatDecimalString`、3 个薄 Pinia Store 以及 `MaterialWorkspaceView` / `TemplateDesignerDialog` 的细粒度组件拆解树。
- **最终裁决**：**数据库侧采用方案 A 的同连接迁移 + 轻量 `JdbcDialectHelper` + H2/GaussDB 唯一约束双库核验，融合方案 B 的 `GaussDbSchemaMigrator` SHA-256 Checksum 校验与 `sync_ddl.py` 自动镜像；前端侧完整合并两方设计**。

---

## 4. 优缺点总结与终版融合清单

### 4.1 方案优缺点对照

- **方案 A（Codex）**：
  - **核心优势**：源码核查严谨度极高（零幻觉）、直击并发写穿透与 CSV 错误数据交付等深层业务缺陷、事务与锁序设计严密、架构抽象高度克制、openGauss Docker 验收脚本考虑周全。
  - **主要不足**：`kernel` 与 `module` 同名业务概念双轨割裂；文档过度压缩缺乏图表与类级可视化指引；漏检 `TaskBindingService` 直查 `SYS_MOCK_ORG` 与 `TemplateService` 启动期表 4-9 硬编码；缺少 ArchUnit 具体可编译代码与大设计器弹窗细化拆分结构。
- **方案 B（Antigravity）**：
  - **核心优势**：顶层 `shared / adapter / kernel / engine / module` 职责划分极其清爽、文档结构化与架构图可读性极佳、`ApprovalStateMachine` 与 `ProgressReporter` 接口设计优雅、前端大组件拆解（含 3,877 行设计器 10 Tab 拆分与纯字符串金额格式化）具体到位、检出全部 `SYS_MOCK_ORG` 直查与死配置。
  - **主要不足**：存在 3 处源码统计/阅读失实（漏算跨行超长方法、误报 `ExcelService:1767`、误判 `CUSTOM_TYPE` 缺主键）；未发现 CSV 错期/少行与保存提报并发穿透等运行期 P0 风险；ArchUnit `ARCH-05` 语法与 Wave 1 Docker Profile 存在落地自相矛盾之处。

### 4.2 终版方案（`final-refactor-plan.md`）融合执行清单

1. **以方案 A（Codex）为底稿保留的核心骨架**：
   - 全量精确基线统计数据（48 主类 21,627 行、真实超长方法 Top 10、7 对包级双向 import、前端 31/28 文件 14,686 行、37+2 张表写入热点）；
   - P0-01（分份明细 CSV 错期）、P0-02（查询 CSV 静默少行）、P0-03（保存/提报/冻结 MVCC 并发锁序）、P1-04（分份批取期间与 5000 阈值）、P1-05（幂等回放前置鉴权）、P1-06（19 位 `NUMERIC(19)` `BigDecimal` 转字符串契约）、P1-08（双库 3 条部分唯一索引专项验证）全部根因与修复方案；
   - `module.query` 受控只读投影策略、反样板空接口原则、`gaussdb,demo` 正交 Profile 策略、`G1~G8` 八组并发与边界反例测试集、包含 `V16/V18` 预注入的 openGauss Docker 冒烟验收脚本、以及对 `npm test` 测试文件发现范围扩展的保护。
2. **从方案 B（Antigravity）吸收融合的优秀设计**：
   - **清晰的五层顶层包边界**（`bootstrap` + `shared` + `adapter` + `kernel` + `engine` + `module`）：`kernel` 仅保留 `guard / period / audit / asyncjob / execution` 横切能力，将实例主表归还 `module.fill`（`FillInstanceFacade`）、审批轮次与动作表归还 `module.approval`（`ApprovalStateMachine` + `ApprovalFacade`），彻底消除 `kernel` 与 `module` 概念重叠；
   - **专项清理项补齐**：完整清理 `TaskAndVersionService:52` **与** `TaskBindingService:477,481` 的 `SYS_MOCK_ORG` 直查；剥离 `TemplateService#ensureTable49PresetStructure` 启动期特定调查表硬编码至独立受控迁移/修复入口；将 `TemplateRebuildService` 迁入 `@Profile("ops") module.ops` 并确立 `OOS_PC_RPT_CHANGE_LOG` 严禁物理删除红线；清理/接管 `report.db-dialect`、`report.async-threshold-rows` 死配置与 `SYS_MOCK_ORG_TRANSFER` 闲置表；
   - **异步进度与迁移防篡改增强**：在异步作业框架中加入 `ProgressReporter` 分批真实进度节流更新；在 `GaussDbSchemaMigrator` 中加入同连接事务执行与脚本 SHA-256 Checksum 校验，并配套 `tools/db/sync_ddl.py` 自动镜像脚本；
   - **前端组件级拆解与高精度格式化**：吸收纯字符串 `formatDecimalString`（零 `Number()` 精度损耗）、3 个薄强类型 Pinia Store（`auth` / `context` / `meta`）、`MaterialWorkspaceView` 按需挂载子弹窗拆分树、`TemplateDesignerDialog`（3,877 行）10 个 Tab 子面板拆分方案、以及渐进开启 `vue-tsc` `strict: true` 与 ESLint `overrides` 的迁移路径；
   - **可视化架构图与可运行 ArchUnit 代码**：补充修正语法后的 ArchUnit 8 条硬规则完整 Java 断言（修复 `ARCH-05` 跨模块内部排除逻辑）与清晰的 Mermaid 架构/状态流转图。
3. **明确剔除的失实项与过度设计**：
   - 剔除对 `ExcelService:1767` 的失实改造（保留源码已有的 `bd.precision() > 15` 文本导出保护并补单测守护）；
   - 剔除“补正 `OOS_PC_RPT_CUSTOM_TYPE` 主键约束”的无效 DDL 变更（改为修正 `tools/index/indexlib.py` 解析列级内联 `PRIMARY KEY` 与 `DROP INDEX` 的能力）；
   - 剔除重型 `SqlDialect` SQL 生成层与不可靠的跨连接会话级 `pg_advisory_lock`；
   - 剔除为 37 张表机械建立 `IXxxRepository + XxxRepositoryImpl` 双文件空接口及推倒改写对外错误码字符串的激进改动。
