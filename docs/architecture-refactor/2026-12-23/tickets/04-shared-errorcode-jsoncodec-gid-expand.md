# 04: 建立 `shared/` 共享底座（`ErrorCode` 兼容号段、`JsonCodec`、`GidCodec`、`JdbcDialectHelper`）与 P0-06/G5 收口（Expand）

**所属波次**：Wave 1（技术底座、正交隔离与并发锁序收口）  
**拆分模式**：Wide Refactor — Expand  
**Blocked by**：`02`, `03`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **建立零业务依赖的 `shared/` 六子包**：
   - `shared.api`：`ApiResponse<T>`、`PageResult<T>`、`ValidationIssue`；
   - `shared.error`：强类型 `ErrorCode(int numericCode, String code, HttpStatus status, boolean retryable)`（1000~9999 号段，对外字符串 100% 兼容既有契约含 `EXPIRED`/`PREVIEW_EXPIRED`）、`BizException`、`GlobalExceptionHandler`（消除硬编码 switch，未预期异常隐藏堆栈并返回 `traceId`）；
   - `shared.identity`：`CurrentUser`、`UserContext`（纯值对象与 ThreadLocal）；
   - `shared.value`：`DecimalUtils`、`SnowflakeIdGenerator`、`GidCodec`（统一 `NUMERIC(19)` / `BigDecimal` / `Number` 精确转 `Long` 或 `String`，绝不丢精度）；
   - `shared.jdbc`：统一 `JsonCodec`（单一 `ObjectMapper`：开启 `USE_BIG_DECIMAL_FOR_FLOATS`、`ORDER_MAP_ENTRIES_BY_KEYS` 及 `Long/long -> ToStringSerializer`）、`BatchQuery`、`JdbcDialectHelper`（读取 `report.db-dialect`，封装 `getNullableLong`、JSONB/CLOB 绑定与物理列大小写探测）。
2. **保留 `common/` 过渡委托（Expand 模式）**：原有 `common/{ApiResponse,BizException,GlobalExceptionHandler,JsonUtils,DecimalUtils,WebConfig}` 委托至 `shared.*` 以保持 48 类零编译破坏，同时确保 `WebConfig` 与 `JsonUtils` 共用同一 `ObjectMapper` 配置。
3. **封堵 P0-06 后端精度隐患**：
   - 修复 `TaskBindingService#previewRebind`（`L445` `frozenBlockers`）通过 `GidCodec` 输出 `Long`/`String`（禁止将 JDBC `BigDecimal` 裸数字直接放入响应 Map）；
   - 修复 `TaskBindingService`（`L754`）换版迁移改调 `parseMapExact`（精确 `BigDecimal` 反序列化）；
   - 修复 `TemplateService#canonicalizeForHash`（`L4027`）改用 `BigDecimal#stripTrailingZeros()` 彻底移除 `.doubleValue()`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P0-06）、第 2.1 节、第 3.2 节、第 5.4 节（G5）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/shared/**`（新增）
- `backend/src/main/java/com/pipeline/report/common/{ApiResponse,BizException,GlobalExceptionHandler,JsonUtils,DecimalUtils,WebConfig,CurrentUser,UserContext,BatchQuery,ValidationIssue,SnowflakeIdGenerator}.java`
- `backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java`（仅 `L445` `frozenBlockers` 与 `L754` `parseMapExact`）
- `backend/src/main/java/com/pipeline/report/module/template/TemplateService.java`（仅 `L4027` 哈希去 `.doubleValue()`）
- `backend/src/test/java/com/pipeline/report/GidAndDecimalRoundTripG5Test.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **G5 后端反例先红后绿**：验证 19 位 Snowflake GID（如 `1000000000000000001`）经 HTTP JSON 序列化为字符串而非裸数字（覆盖 `frozenBlockers` 与通用响应）；验证 18 位大金额 `"1234567890123456.78"` 经换版迁移 `DATA_JSON` 与模板哈希规范化零精度损耗。
- [ ] `ARCH-01` 验证 `shared..` 零业务包与业务表 SQL 依赖。
- [ ] 运行命令组 A 全绿。

## 独立回滚点
Expand 过渡层保留旧 `common` 签名，39 既有测试全绿，随时可独立回退。
