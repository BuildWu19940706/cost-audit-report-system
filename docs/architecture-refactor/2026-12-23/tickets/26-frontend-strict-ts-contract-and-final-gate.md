# 26: 前端 Wide Refactor Contract 收尾（删旧过渡层、开启 `strict: true`、清零 `any` 与全链路终局验收）

**所属波次**：Wave 4（前端垂直模块化与受控表格升级）  
**拆分模式**：Wide Refactor — Contract & Final Gate  
**Blocked by**：`23`, `24`, `25`  
**执行 Provider**：`antigravity` / `gemini-4-neon`  
**交叉 Review**：`codex` / `gpt-6.3-astra` + `better-interface` 最终复核  
**Status**：ready-for-agent

## What to build
1. **更新根入口并彻底删除旧过渡层**：
   - 更新 `frontend/src/router/index.ts`、`App.vue`、`main.ts` 直接指向 `domains/*/views/` 与 3 个薄 Pinia Store；
   - 删除旧过渡目录与文件：`src/api/client.ts`、`src/components/DynamicReportTable.vue`、`src/components/HeaderColumnNode.vue`、`src/stores/session.ts`、`src/views/**`（薄壳）及已迁空的 `src/utils/**`。
2. **锁严 TypeScript 与 ESLint 终局门禁**：
   - 将 `frontend/tsconfig.json` 切换为 **`"strict": true`**；
   - 移除 `frontend/eslint.config.mjs` 中针对旧视图的所有 `warn` 豁免，使 `vue/no-mutating-props`、`@typescript-eslint/no-explicit-any` 与 `no-restricted-imports` 在全前端 100% 强制 `"error"`；
   - 全量清零 `frontend/src/` 下剩余 `any`。
3. **全仓功能卡片与索引终局同步**：
   - 更新受前端文件迁移影响的 16 张功能卡片 `files` 列表，运行 `gen_index.py` 与 `check_index.py --strict` 达成 **0 错误、0 警告**。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 5.2 节、第 6.1 节、第 6.2 节（Wave 4 准出）

## 授权修改文件白名单
- `frontend/tsconfig.json`
- `frontend/eslint.config.mjs`
- `frontend/src/{App.vue,main.ts,router/index.ts}`
- 删除 `frontend/src/{api,components,views,utils}/**` 旧过渡文件与 `frontend/src/stores/session.ts`
- `docs/index/features/*.md`、`docs/index/generated/**`

## 测试接缝（Seam）与验收标准
- [ ] **终局门禁全绿**：命令组 **A + B（openGauss Docker 冒烟）+ C（`vue-tsc --noEmit && eslint && npm test && vite build`）** 全部通过；
- [ ] 反例 **G1～G8 全量绿灯**；
- [ ] `tsconfig.json` `"strict": true`、ESLint `0 error`、`frontend/src` 非测试文件 `any` 归零、`check_index.py --strict` **0 错误、0 警告**。

## 独立回滚点
纯前端 Contract 收口与终局验收 commit，标志全重构 26 票圆满收官。
