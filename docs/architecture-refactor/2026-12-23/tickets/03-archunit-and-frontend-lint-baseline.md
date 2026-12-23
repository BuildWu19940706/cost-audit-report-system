# 03: 接入后端 ArchUnit（`ARCH-01~08` 冻结基线）与前端 `vue-tsc` / ESLint / 测试路径扩展

**所属波次**：Wave 0（门禁基线与高危交付止血）  
**拆分模式**：Tracer-Bullet 垂直切片  
**Blocked by**：None（立即可并行）  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **后端 ArchUnit 8 条硬规则（冻结存量模式）**：
   - 在 `backend/pom.xml` 新增 `com.tngtech.archunit:archunit-junit5:1.3.0`（`<scope>test</scope>`，已获 Q2 授权）。
   - 新增 `backend/src/test/java/com/pipeline/report/architecture/ArchitectureGuardTest.java` 及冻结存储（`archunit_store/`，允许冻结存量违规、任何新增违规立即失败），固化修正后的 `ARCH-01 ~ ARCH-07` 规则（含 Q4 裁决：`module.fill` 禁依赖 `module.approval`，允许 `module.approval -> module.fill.facade` 及 `module.query -> module.approval.facade`；采用蓝图 5.1 节修正后的 `CROSS_MODULE_INTERNAL_ACCESS` 谓词确保同模块内部调用放行）。
   - 为 `ARCH-08` 预留校验框架测试壳并在本票验证现有冻结基线 100% 绿灯。
2. **前端 `vue-tsc`、ESLint 边界规则与测试发现路径扩展**：
   - 在 `frontend/package.json` 的 `devDependencies` 新增 `vue-tsc`、`eslint`、`@eslint/js`、`typescript-eslint`、`eslint-plugin-vue` 并更新 `package-lock.json`（已获 Q2 授权）。
   - 将 `package.json` 脚本升级为：
     - `"test"` 覆盖 `src/utils/*.test.ts`、`src/shared/**/*.test.ts`、`src/domains/**/*.test.ts`（确保在尚无 `shared`/`domains` 目录时也不因 glob 空匹配失败，可用 node 脚本或兼容写法）；
     - `"typecheck": "vue-tsc --noEmit"`；
     - `"lint": "eslint src"`；
     - `"build": "vue-tsc --noEmit && vite build"`。
   - 新增 `frontend/eslint.config.mjs`：
     - `vue/no-mutating-props: "error"`（对旧 `DynamicReportTable.vue` / `HeaderColumnNode.vue` 暂挂 Wave 4 冻结 `overrides` 标 `warn`）；
     - `no-restricted-imports: "error"`（禁止 `shared/**` 反向导入 `domains/**` 或 `stores/**`；禁止新 `domains/**/views/**`、`domains/**/components/**`、`stores/**` 直导 `axios` 或 `shared/http/http.ts`）；
     - `@typescript-eslint/no-explicit-any`：`shared/**` 与新 `domains/**` 为 `"error"`，旧视图暂通过 `overrides` 设为 `"warn"`。
   - 保持 `tsconfig.json` 兼容编译零错（Wave 4 收官再切 `strict: true`），修复现有使 `vue-tsc --noEmit` 报错的阻断性类型问题（若零阻断则无需改动业务视图）。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 5.1 节、第 5.2 节、第 6.1 节（命令组 C）
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q2、Q4）

## 授权修改文件白名单
- `backend/pom.xml`
- `backend/src/test/resources/archunit.properties`（新增）
- `backend/src/test/resources/archunit_store/**`（新增，冻结存量基线）
- `backend/src/test/java/com/pipeline/report/architecture/ArchitectureGuardTest.java`（新增）
- `frontend/package.json`
- `frontend/package-lock.json`
- `frontend/tsconfig.json`
- `frontend/eslint.config.mjs`（新增）
- `frontend/scripts/run-tests.mjs`（新增，如用于跨目录安全发现 `*.test.ts`）

## 测试接缝（Seam）与验收标准
- [ ] 针对 `ArchitectureGuardTest` 编写反例单测/验证：人工构造跨模块非法访问或 `@RestController` 注入 `JdbcTemplate` 能被规则精准捕获（Red → Green）。
- [ ] `export PATH="/usr/local/apache-maven-3.9.9/bin:$PATH" && (cd backend && mvn test)` 全绿（既有 39 测试 + `ArchitectureGuardTest`）。
- [ ] `(cd frontend && npm run typecheck && npm run lint && npm test && npm run build)` 全绿（ESLint `0 error`）。

## 独立回滚点
仅开发/测试期依赖与静态门禁基线 commit，不改动业务运行时行为。
