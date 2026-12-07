# 高斯数据库（openGauss / GaussDB）DDL 说明与变更对照

## 1. 脚本清单与执行顺序

所有脚本位于 [database/gaussdb/](file:///Users/wulin/antigravity/报表系统/database/gaussdb/)，严格兼容 openGauss 5.x / GaussDB 集中式与分布式（PostgreSQL 协议兼容模式）：

| 执行顺序 | 脚本文件 | 说明 |
|---|---|---|
| 1 | [V1__init_existing_tables.sql](file:///Users/wulin/antigravity/报表系统/database/gaussdb/V1__init_existing_tables.sql) | 初始化 8 张存量复用表原始结构（本地独立运行使用；生产已存在时跳过）+ 2 张本地 Mock 外围表（`SYS_MOCK_ORG`、`SYS_MOCK_USER`）。 |
| 2 | [V2__alter_existing_tables.sql](file:///Users/wulin/antigravity/报表系统/database/gaussdb/V2__alter_existing_tables.sql) | 对 4 张存量表执行幂等 `ADD COLUMN IF NOT EXISTS` 增量扩展（原 30 列 + 12 月 5 日新增 `FREEZE_OVERRIDE` 共 **31 列**）+ 新链路部分唯一索引与高频查询索引。 |
| 3 | [V3__create_rpt_tables.sql](file:///Users/wulin/antigravity/报表系统/database/gaussdb/V3__create_rpt_tables.sql) | 创建 22 张 `OOS_PC_RPT_*` 核心与支撑表 + 1 张异步大明细作业表 `OOS_PC_RPT_ASYNC_JOB` + 全部唯一约束与部分唯一索引。 |
| 4 | [V4__seed_mock_data.sql](file:///Users/wulin/antigravity/报表系统/database/gaussdb/V4__seed_mock_data.sql) | 灌入 3 级演示组织树、6 个多角色用户、2023-2025 监审任务、D1 基础版本、示例资料目录、3 类实体目录、枚举字典与 4 个模拟预置取数接口。 |

---

## 2. 面向高斯数据库（openGauss / GaussDB）的关键物理适配

1. **JSON 类型统一采用 `JSONB`**：原设计字典中逻辑类型 `JSON` 全部映射为 `JSONB`，既避免文本重复解析开销，又可在压测需要时对热点业务键直接创建表达式/GIN 索引。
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
| `OOS_PC_SOURCE_IND_REL_UNIT` | 语义确认 | 保留 `BUSINESS_STATE VARCHAR(24) DEFAULT 'HAS_DATA'`（可选 `HAS_DATA` / `NO_BUSINESS`） | 本次用户确认：提报必须有数据，认可显式声明无相关业务。 |
| `OOS_PC_RPT_TASK_BINDING` | JSON 契约扩展 | `SOURCE_POLICY_JSON` 增加 `displayBlockOrder` 键 | `AT67`：同绑定版本内调整页签顺序等纯展示变更不修改 `TMPL_VERSION_GID`、不递增受审 `DATA_REV`，沿用原审批。 |
| `OOS_PC_RPT_RULE` | JSON 契约扩展 | `CONFIG_JSON` 增加 `nullStrategy`（`mulNull` / `sumEmpty` / `nestedNull`） | `Q07`：未决计算空值在规则定义上开放空值策略开关。 |
| `OOS_PC_RPT_ASYNC_JOB` | 新增支撑表 | 异步大明细任务进度、结果与错误追踪表 | `Q15`：超过 5,000 行明细导入/导出/取数/汇总自动转异步后台任务。 |
| `SYS_MOCK_ORG` / `SYS_MOCK_USER` | 本地 Mock 表 | 组织机构树（含 `ORG_PATH`、`EFFECTIVE_DATE`）及用户角色菜单表 | `AT63` / `AT66` / 上级代填下级单位数据校验。 |
