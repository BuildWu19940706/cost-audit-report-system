# 05: 增强 `bootstrap/GaussDbSchemaMigrator`（同连接事务 + SHA-256 Checksum）与补齐 H2 `V19` 唯一索引（G6）

**所属波次**：Wave 1（技术底座、正交隔离与并发锁序收口）  
**拆分模式**：Tracer-Bullet 垂直切片  
**Blocked by**：`02`, `03`  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **迁入并增强 `bootstrap/GaussDbSchemaMigrator`**：
   - 将 `common/GaussDbSchemaMigrator.java` 迁至 `bootstrap/GaussDbSchemaMigrator.java`（保留 `@Profile("gaussdb")`）。
   - 幂等升级 `OOS_PC_RPT_SCHEMA_HISTORY` 表结构：`ALTER TABLE OOS_PC_RPT_SCHEMA_HISTORY ADD COLUMN IF NOT EXISTS CHECKSUM VARCHAR(64)`。
   - 计算每个 `V*.sql` 的 SHA-256 Checksum：已执行版本若历史 `CHECKSUM` 为空则首轮自动回填；若已有 `CHECKSUM` 且与当前脚本字节不一致则立即抛异常阻断启动；将 `ScriptUtils.executeSqlScript` 与 `INSERT INTO OOS_PC_RPT_SCHEMA_HISTORY` 收敛至**同一个数据库 `Connection` 事务**内提交/回滚（禁止跨连接记账，严禁引入 `pg_advisory_lock`）。
2. **补齐双库 `V19` 迁移与唯一约束**：
   - 新增 `backend/src/main/resources/db/h2/V19__align_h2_unique_indexes.sql`：将 H2 中退化的 `UK_REL_UNIT_NEW_LINK` 升级为真正的 `UNIQUE INDEX`（H2 唯一索引允许多个 `NULL` `DATA_VERSION_GID`，与高斯部分唯一语义一致）。
   - 同步新增 `backend/src/main/resources/db/gaussdb/V19__align_h2_unique_indexes.sql`（幂等注释占位确保跨目录版本号对齐，并运行 `sync_ddl.py` 镜像至 `database/gaussdb/`）。严禁修改任何既有 `V1~V18`。
   - 更新 `tools/index/check_index.py` 配置白名单（若 `report.db-dialect` 已接入则移除其死配置豁免）。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P1-06）、第 3.5 节、第 5.4 节（G6）
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q3）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/bootstrap/GaussDbSchemaMigrator.java`（新增）
- `backend/src/main/java/com/pipeline/report/common/GaussDbSchemaMigrator.java`（删除）
- `backend/src/main/resources/db/h2/V19__align_h2_unique_indexes.sql`（新增）
- `backend/src/main/resources/db/gaussdb/V19__align_h2_unique_indexes.sql`（新增）
- `database/gaussdb/V19__align_h2_unique_indexes.sql`（由 `sync_ddl.py` 镜像生成）
- `backend/src/test/java/com/pipeline/report/SchemaMigratorAndUniqueIndexG6Test.java`（新增）
- `docs/02_高斯数据库DDL说明与变更对照.md`（同步记录 V19）

## 测试接缝（Seam）与验收标准
- [ ] **G6 反例先红后绿**：
  - 验证 H2 下向 `OOS_PC_SOURCE_IND_REL_UNIT` 插入同任务/同版本/同资料/同单位重复记录被 `UK_REL_UNIT_NEW_LINK` 唯一索引硬性拒绝，而不同版本或 `NULL` 版本合法记录允许写入；
  - 对 `GaussDbSchemaMigrator` 单测验证：同连接失败回滚不残留记账、历史空 Checksum 回填、篡改已执行脚本触发 Checksum 阻断报错、重复运行严格幂等。
- [ ] `python3 tools/db/sync_ddl.py --check` 与命令组 A 全绿。

## 独立回滚点
仅涉及 V19 新增迁移与迁移器类，严禁碰旧 `V1~V18`。
