# 21: 建立前端 `shared/{http,types,utils,ui}`（纯字符串 `decimalFormat.ts`、下载解包）与 3 个薄 Pinia Store（Expand）

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Wide Refactor — Expand  
**Blocked by**：`14` *(Wave 2 稳定后与 Wave 3 并行启动)*  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **建立强类型 `frontend/src/shared/` 底座（零 `any`）**：
   - `shared/types/`：`Gid` (`string`)、`DecimalText` (`string`)、`ApiResponse<T>`、`ApiError`、`PageResult<T>`、`ValidationIssue`；
   - `shared/http/`：`http.ts`（唯一 Axios 实例，生产环境绝不硬编码默认 `X-User: admin`，仅开发/演示模式读取 `authStore` 切换）、`download.ts`（二进制 Blob 下载并在服务端返回 `application/json` 错误时解包还原为 `ApiError`）；
   - `shared/utils/decimalFormat.ts`：纯字符串十进制格式化函数 `formatDecimalString(raw, displayFormat, scale)`，通过正则拆分符号/整数/小数，在纯字符串层面处理补零/四舍五入、`PERCENT` 小数点右移两位与千分位分组，**零 `Number()` 精度损失**；迁移 `confirmAction.ts`、`labels.ts`；
   - `shared/ui/`：`StatusBadge.vue`、`JobProgressBar.vue`。
2. **拆分 3 个强类型薄 Pinia Store（清零 `any`）**：
   - `stores/auth.store.ts`（当前登录用户、所属单位、可管辖组织树、演示账号切换）；
   - `stores/context.store.ts`（当前激活 Task、DataVersion、全局路由离开未保存脏拦截钩子）；
   - `stores/meta.store.ts`（枚举字典、内置系统字段、资源目录按需只读缓存）；
   - 原 `stores/session.ts` 改为薄委托代理至 3 个新 Store，保持未迁移视图 100% 兼容。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 2.3 节、第 3.2 节（P0-06 前端部分）、第 5.2 节、第 5.4 节（G5）

## 授权修改文件白名单
- `frontend/src/shared/{http,types,utils,ui}/**`（新增）
- `frontend/src/stores/{auth,context,meta}.store.ts`（新增）
- `frontend/src/stores/session.ts`（薄委托过渡）
- `frontend/src/shared/utils/decimalFormat.test.ts`（新增）
- `frontend/src/shared/http/download.test.ts`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **G5 前端纯字符串格式化反例先红后绿**：测试 `"1234567890123456.78"`、负数、科学计数边界、`PERCENT`（`"0.123456789012345678"`）、千分位、`null` vs `"0"` 均逐字符精确输出且不使用 `Number()`。
- [ ] 命令组 A + C 全绿，`shared/**` 与新 `stores/**` 零 `any`、ESLint `0 error`。

## 独立回滚点
Expand 阶段旧 `session.ts` 与 `api/client.ts` 保持原样可用，与 Wave 3 后端票零交集。
