# 高斯数据库（openGauss / GaussDB）DDL 说明与变更对照

## 1. 脚本清单与执行顺序

[常规高斯交付目录](../database/gaussdb/)与[应用内高斯脚本](../backend/src/main/resources/db/gaussdb/)的 V1～V15、V17、V19、V20 逐个同名对应，V16、V18 为 DBA 独立交付（见下）。下表前四项记录初始基线，后续迁移按数字顺序叠加。目标产品及版本兼容性须在获准测试库验证。

| 执行顺序 | 脚本文件 | 说明 |
|---|---|---|
| 1 | [V1__init_existing_tables.sql](../database/gaussdb/V1__init_existing_tables.sql) | 初始化 8 张存量复用表原始结构（本地独立运行使用；生产已存在时跳过）+ 2 张本地 Mock 外围表（`SYS_MOCK_ORG`、`SYS_MOCK_USER`）。 |
| 2 | [V2__alter_existing_tables.sql](../database/gaussdb/V2__alter_existing_tables.sql) | 对 4 张存量表执行幂等 `ADD COLUMN IF NOT EXISTS` 增量扩展（原 30 列 + 12 月 5 日新增 `FREEZE_OVERRIDE` 共 **31 列**）+ 新链路部分唯一索引与高频查询索引。 |
| 3 | [V3__create_rpt_tables.sql](../database/gaussdb/V3__create_rpt_tables.sql) | 创建 22 张 `OOS_PC_RPT_*` 核心与支撑表 + 1 张异步大明细作业表 `OOS_PC_RPT_ASYNC_JOB` + 全部唯一约束与部分唯一索引。 |
| 4 | [V4__seed_mock_data.sql](../database/gaussdb/V4__seed_mock_data.sql) | 灌入 3 级演示组织树、6 个多角色用户、2023-2025 监审任务、D1 基础版本、示例资料目录、3 类实体目录、枚举字典与 4 个模拟预置取数接口。 |
| 5～8 | V5 原型增强、V6 取数契约、V7 目录与索引、V8 性能索引 | 查旧库时先确认适用版本。 |
| 9～12 | V9 方案与规则、V10 上级代填、V11 唯一索引、V12 规则路由 | 取数方案按模板和块选规则，规则绑定接口。 |
| 13～15 | [V13 分份](../database/gaussdb/V13__task_period_type_and_split.sql)、[V14 实体列](../database/gaussdb/V14__entity_catalog_physical_columns.sql)、[V15 查询模式](../database/gaussdb/V15__normalize_query_mode.sql) | 期间进入明细唯一键。实体列、旧匹配方式需与模板定义一起核对。 |
| 16 | [调整凭证实体表](../database/ddl/V16__audit_adj_certs_entity_table.sql) | DBA 独立交付，应用内高斯迁移不执行这一项。 |
| 17 | [V17 审定口径取数契约](../database/gaussdb/V17__register_basic_indicators_audit_contract.sql) | 登记 `IF_MID_BASIC_INDICATORS_AUDIT`（8205）为 `FETCH_API` 并写入契约；存量已登记但契约缺失时同样补齐，无表结构变更。 |
| 18 | [调整凭证列注释修正](../database/ddl/V18__fix_adj_certs_comments.sql) | DBA 独立交付，幂等补正 `OOS_PC_AUDIT_ADJ_CERTS` 全部 89 个列的中文 `COMMENT ON COLUMN`（本地 H2 同步执行，应用内高斯迁移不执行）。 |
| 19 | [V19 H2 唯一索引对齐](../database/gaussdb/V19__align_h2_unique_indexes.sql) | 将本地 H2 中退化的 `UK_REL_UNIT_NEW_LINK` 升级为 `UNIQUE INDEX`（利用 H2 允许多个 `NULL` `DATA_VERSION_GID` 保持与高斯部分唯一语义一致）；高斯侧仅幂等声明 `CREATE UNIQUE INDEX IF NOT EXISTS ... WHERE DATA_VERSION_GID IS NOT NULL`，不破坏既有索引，并由 `sync_ddl.py` 镜像对齐版本号。 |
| 20 | [V20 联合分页查询资源登记](../database/gaussdb/V20__register_query_trust_revenue_resource.sql) | 幂等登记独立逻辑查询资源 `8206 IF_MID_TRUST_REVENUE_QUERY`（`RESOURCE_KIND='QUERY_API'`），声明中台多单位联合分页与筛选下推契约（`supportsPaging`、`supportsMultiOrg`、`multiOrgParam="compCodes"`、`rowOrgCodeField="compCode"`、`supportedFilterModes`、`filterableFields`、`returnFields`），与既有填报取数资源 `8202 IF_MID_TRUST_REVENUE` 彻底隔离，无表结构变更（CR-026）。 |

### 迁移与目录核对

- `local` 由 Flyway 加载 [H2 目录](../backend/src/main/resources/db/h2/) V1～V20。`gaussdb` 禁用 Flyway，`bootstrap.GaussDbSchemaMigrator#migrate` 扫描 `classpath:db/gaussdb/V*.sql`，按版本号数值排序，幂等维护 `OOS_PC_RPT_SCHEMA_HISTORY`（含 `CHECKSUM VARCHAR(64)` SHA-256 指纹：历史空值首轮自动回填，脚本字节被篡改立即阻断启动，新脚本与历史记账在同一数据库连接事务内原子提交/回滚）。切勿将交付镜像作为第二轮自动迁移重复执行。V4 含演示种子，真实环境的基线和初始化范围须经 DBA 核准。
- [ADR 0001](adr/0001-entity-catalog.md) 说明实体物理表的独立交付。[索引校验例外](../tools/index/check_exceptions.json)登记 V16、V18 对应的 H2 脚本。常规新迁移仍需三处同步，版本号跨目录查重。
- 启动时 `EntityCatalogSyncService` 校验配置并同步目录和类型。使用默认[目录全集](../backend/src/main/resources/entity-catalogs.json)时，核对 `GET /api/v1/entity-catalogs/sync-status` 四项结果和 `ENTITY_CATALOG_SYNC` 审计。调整凭证缺表时可能跳过该项，不能以服务启动成功代替验收。
- [自动表索引](index/generated/db.md)按高斯应用脚本解析 37 张表，独立 V16 和迁移器创建的历史表不在此统计内。核对实际列、默认值及索引应继续查脚本。

### 核心逻辑关系

下图使用完整表名，业务关联不代表均声明了物理外键。实例按任务、数据版本、资料目录和单位唯一定位，经任务及资料目录关联绑定。单位范围由任务和资料两层共同限定。

```mermaid
erDiagram
    OOS_PC_AUDIT_TASKS ||--o{ OOS_PC_AUDIT_TASK_SCOPE : "范围"
    OOS_PC_AUDIT_TASKS ||--o{ OOS_PC_AUDIT_DATA_VERSION : "版本"
    OOS_PC_AUDIT_TASKS ||--o{ OOS_PC_RPT_TASK_BINDING : "采用"
    OOS_PC_SOURCE_INDEX ||--o{ OOS_PC_RPT_TASK_BINDING : "资料"
    OOS_PC_RPT_TEMPLATE ||--o{ OOS_PC_RPT_TMPL_VERSION : "发布"
    OOS_PC_RPT_TMPL_VERSION ||--o{ OOS_PC_RPT_TMPL_BLOCK : "结构"
    OOS_PC_RPT_TMPL_VERSION ||--o{ OOS_PC_RPT_TASK_BINDING : "被采用"
    OOS_PC_RPT_TASK_BINDING ||--o{ OOS_PC_RPT_MATERIAL_SCOPE : "编报单位"
    OOS_PC_RPT_TASK_BINDING ||--o{ OOS_PC_SOURCE_IND_REL_UNIT : "实例"
    OOS_PC_AUDIT_DATA_VERSION ||--o{ OOS_PC_SOURCE_IND_REL_UNIT : "数据版本"
    OOS_PC_SOURCE_IND_REL_UNIT ||--o{ OOS_PC_RPT_DIM_DATA : "维度"
    OOS_PC_SOURCE_IND_REL_UNIT ||--o{ OOS_PC_RPT_DTL_DATA : "公共明细"
    OOS_PC_SOURCE_IND_REL_UNIT ||--o{ OOS_PC_AUDIT_ADJ_CERTS : "实体示例"
    OOS_PC_SOURCE_IND_REL_UNIT ||--o{ OOS_PC_RPT_APPROVAL_ROUND : "轮次"
    OOS_PC_RPT_APPROVAL_ROUND ||--o{ OOS_PC_RPT_APPROVAL_ACTION : "动作"
```

`REL_UNIT_GID` 关联业务行与审批轮次。明细按 `BLOCK_KEY`、`PERIOD_KEY`、`RECORD_KEY` 在实例内定位。取数与导入另查 `OOS_PC_RPT_EXECUTION`、`OOS_PC_RPT_EXEC_SOURCE` 和 `OOS_PC_RPT_EXEC_STAGE`。V13 将执行唯一索引改为任务、请求号和期间的组合。

---

## 2. 面向高斯数据库（openGauss / GaussDB）的关键物理适配

1. **初始设计的 JSON 列采用 `JSONB`**：原设计字典中逻辑类型 `JSON` 全部映射为 `JSONB`，既避免文本重复解析开销，又可在压测需要时对热点业务键直接创建表达式/GIN 索引。
2. **精确十进制与 19 位主键**：沿用 `NUMERIC(19)` 主键与 `TIMESTAMPTZ` 时间戳；业务 JSON 内的十进制数字以规范数字字符串存储（避免浮点舍入），实体明细物理数值列保持原生 `NUMERIC(19,2)` / `NUMERIC(19,4)`。
3. **部分唯一索引（Partial Unique Index）实现无损隔离**：
   - `UK_REL_UNIT_NEW_LINK` 仅对 `WHERE DATA_VERSION_GID IS NOT NULL` 生效，避免旧无版本存量数据干扰新链路 D1/D2 并存；
   - `UK_RPT_ROUND_OPEN` 仅对 `WHERE ROUND_STATE = 'OPEN'` 生效，在数据库层硬性保障每张资料实例至多存在一个打开的审批轮次；
   - `UK_RPT_TMPL_VER_PUB_REQ` 在 `VERSION_STATE = 'PUBLISHED' AND PUBLISH_REQUEST_ID IS NOT NULL` 上建唯一索引，保障通用/专用模板发布的强幂等性。
4. **单表防循环外键初始化**：`OOS_PC_SOURCE_IND_REL_UNIT.CURRENT_ROUND_GID` 与 `OOS_PC_RPT_APPROVAL_ROUND.REL_UNIT_GID` 存在双向关联，不在表级强加立即生效循环外键，而是在同一事务内“先插实例 → 再建首轮次 → 回填 `CURRENT_ROUND_GID`”。

---

## 3. 相对 2026-11-15 数据字典的增补与变更对照

| 表名 | 变更类型 | 具体内容 | 对应确认项 |
|---|---|---|---|
| `OOS_PC_SOURCE_IND_REL_UNIT` | 新增字段 | `FREEZE_OVERRIDE NUMERIC(2) DEFAULT 0` | `AT66`：整版本冻结后支持针对单张报表单独重开，不影响同版本其他报表。 |
| `OOS_PC_SOURCE_IND_REL_UNIT` | 语义确认 | 保留 `BUSINESS_STATE VARCHAR(24) DEFAULT 'HAS_DATA'`（可选 `HAS_DATA` / `NO_BUSINESS`） | 按 CR-022 和 F08，空报须先声明无相关业务。沿用现有状态和历史记录，无需迁移。 |
| `OOS_PC_RPT_TASK_BINDING` | JSON 契约扩展 | `SOURCE_POLICY_JSON` 增加 `displayBlockOrder` 键 | `AT67`：同绑定版本内调整页签顺序等纯展示变更不修改 `TMPL_VERSION_GID`、不递增受审 `DATA_REV`，沿用原审批。 |
| `OOS_PC_RPT_RULE` | JSON 契约扩展 | `CONFIG_JSON` 增加 `nullStrategy`（`mulNull` / `sumEmpty` / `nestedNull`） | `Q07`：未决计算空值在规则定义上开放空值策略开关。 |
| `OOS_PC_RPT_ASYNC_JOB` | 新增支撑表 | 异步大明细任务进度、结果与错误追踪表 | `Q15`：当前明细直接取数超过 5000 行时创建异步提交任务，其他路径须单独核验。 |
| `SYS_MOCK_ORG` / `SYS_MOCK_USER` | 本地 Mock 表 | 组织机构树（含 `ORG_PATH`、`EFFECTIVE_DATE`）及用户角色菜单表 | `AT63` / `AT66` / 上级代填下级单位数据校验。 |
