# 20: 后端 Wide Refactor Contract 收尾（清理 `common/` 过渡层、清零 ArchUnit 与表归属全部豁免，Wave 3 里程碑）

**所属波次**：Wave 3（全量后端模块收官与长事务纯化）  
**拆分模式**：Wide Refactor — Contract  
**Blocked by**：`15`, `18`, `19`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **删除所有 Expand 阶段残余桥接类**：
   - 将所有残余 `com.pipeline.report.common.*`、`adapter/*Adapter`（旧名）、`module/job/{AsyncJobService,AuditLogService}`、`TemplateService` 旧引用全部切向新 `shared.*`、`adapter.port.*`、`kernel.*`、`module.*.facade.*`；
   - 彻底删除 `backend/src/main/java/com/pipeline/report/common/` 目录及旧残余桥接文件。
2. **收口核心 Controller 残余裸 `Map` DTO**：清理各模块 `web/` 中仍使用 `ApiResponse<Map<String, Object>>` 或裸 `Map` 入参的核心端点（保留动态透传字段使用具名 Record 包装）。
3. **锁严全部后端静态门禁至零豁免**：
   - 清空 `backend/src/test/resources/archunit_store/`，关闭 `FreezingArchRule` 使 `ARCH-01 ~ ARCH-08` 8 条规则 **0 冻结豁免**硬性通过；
   - 清空 `tools/index/table_ownership.json` 中的全部历史跨表写豁免，确保 37+2 表跨包直写 **100% 归零**；
   - 同步更新 `write-guard`、`job-audit` 等剩余后端功能卡片并运行 `gen_index.py` + `check_index.py --strict`。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 5.1 节、第 5.3 节、第 6.2 节（Wave 3 准出）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/**`（仅删除过渡层、切换 import 与残余 DTO 收口）
- `backend/src/test/java/com/pipeline/report/**`（同步 import 与解除 ArchUnit 冻结）
- `backend/src/test/resources/archunit_store/**`（清空/删除）
- `tools/index/table_ownership.json`（清零全部豁免）
- `docs/index/features/*.md`、`docs/index/generated/**`

## 测试接缝（Seam）与验收标准
- [ ] **Wave 3 里程碑门禁**：命令组 **A + B（openGauss Docker 隔离冒烟）** 100% 全绿；
- [ ] 反例 **G1～G8 后端测试全部绿灯**；
- [ ] ArchUnit 8 条硬规则 **0 冻结豁免**；`check_index.py --strict` **0 错误、0 警告**；`common/` 包彻底消亡。

## 独立回滚点
纯 Contract 清理与门禁锁严 commit，合流即标志后端架构重构全部达标。
