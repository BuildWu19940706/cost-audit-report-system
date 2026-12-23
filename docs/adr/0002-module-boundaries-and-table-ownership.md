# ADR-0002: 单工程六层模块化边界与 37+2 表唯一单写归属

- **状态**：已采纳（2026-12-24，Wave 0 基线定稿）
- **决策依据**：[终版架构优化与代码重构实施蓝图](../architecture-refactor/2026-12-23/final-refactor-plan.md) 第 2、3.1、7.1 节；[压力测试裁决 Q4/Q7](../architecture-refactor/2026-12-23/plan-grilling-decisions.md)
- **衔接记录**：[ADR-0001 实体目录与 DBA 建表](0001-entity-catalog.md)

## 背景

后端 48 个主类（2.1 万行）原在扁平 `common/` 与 10 个 `module.*` 间形成 7 对包级直接双向依赖；核心主表 `OOS_PC_SOURCE_IND_REL_UNIT` 被 7 个服务直写、`OOS_PC_RPT_APPROVAL_ROUND` 被 5 个服务直写、`OOS_PC_RPT_EXECUTION` 被 5 个服务直写，既放大了并发写穿透风险，又导致改动影响面不可控。

## 决策

1. **单 Maven 工程六层单向架构（不拆微服务/多模块、不换 ORM）**
   - 保持 `backend/pom.xml` 单工程与 Spring JDBC 具体仓储实现（拒绝 `IXxxRepository + XxxRepositoryImpl` 无多实现双文件样板）。
   - 建立职责无重叠的六层：`bootstrap` → `module.*` → `kernel.*` → `engine.*` → `adapter.port` → `shared.*`（`adapter.mock / adapter.real` 实现 `adapter.port`）。
   - `kernel.*` 仅承接横切能力（`guard / period / execution / asyncjob / audit`）；业务状态机与核心主表完整保留在对应业务域（审批归 `module.approval`，实例与数据行归 `module.fill`），杜绝同一领域双包分裂。

2. **修正后的核心模块依赖 DAG（Q4 裁决）**
   - 跨业务模块仅允许依赖目标模块的 `facade/` 接口与不可变契约 DTO，严禁直调对方 `web / application / domain / infra`。
   - **`module.fill`**：仅允许依赖 `module.template.facade`（及 `kernel / engine / adapter.port / shared`），**严禁依赖 `module.approval`**。
   - **`module.approval`**：允许单向依赖 **`module.fill.facade`**（供 `submit` / `reopen` 在短事务持锁下校验 `hasAnyBusinessData` 与更新实例指针），严禁依赖 `task / calc / aggregate / fetch / excel / query`。
   - **`module.query`**：允许依赖 **`module.template.facade`、`module.approval.facade`、`module.fetch.facade`** 及登记受控的只读 SQL 投影，**严禁执行任何 DML（`INSERT / UPDATE / DELETE / MERGE / TRUNCATE`）**。

3. **37+2 张表唯一单写 Owner 红线**
   - 全部 37 张核心业务表及 2 张独立/基础设施表（`OOS_PC_AUDIT_ADJ_CERTS`、`OOS_PC_RPT_SCHEMA_HISTORY`）在 [table_ownership.json](../../tools/index/table_ownership.json) 登记唯一 Owner 模块与仓储类；实体物理明细表自动联动 [entity-catalogs.json](../../backend/src/main/resources/entity-catalogs.json) 归属 `module.fill / EntityDataRepository`。
   - `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION` 为严格 **Append-Only** 证据表，除 Wave 1 待清除的历史冻结项外，严禁任何 `UPDATE / DELETE / TRUNCATE`。
   - 存量跨表写统一登记在冻结例外清单并标明清零波次（Wave 1 / 2 / 3）；Wave 3 结束前全部清零。

4. **未决业务项护栏（Q7 裁决）**
   - **`Q07`（精度与舍入）**：保持现行 `BigDecimal` 精确计算与空值/比例规则，前端纯字符串十进制格式化不改变既有舍入语义。
   - **`Q15`（批量与异步）**：仅修复分份资料批量取数漏传 `periodKey` 并打通既有 `report.async-threshold-rows: 5000`，不改动既有批量部分成功/逐项回执业务语义。
   - **`Q17`（审计留存与查询导出上限）**：仅禁止物理删除审计日志，在正式 CR 签署前不擅自新增定时归档清理；P0-02 查询全量 CSV 导出引入可配置上限 `report.query.csv-max-rows`（默认 `50000`，超限返回 `VALIDATION_ERROR` 明确提示缩小筛选范围）。

## 自动化守护与代价

- **守护手段**：`tools/index/check_index.py#check_table_ownership`（Wave 0 立即生效）与后端 ArchUnit `ARCH-01 ~ ARCH-06`（测试期零运行时侵入依赖）双重拦截。
- **代价**：跨模块协作须经明确 `facade` 契约与 DTO 传递，初期拆解需配合过渡冻结白名单按 Wave 1～3 逐步清零。
