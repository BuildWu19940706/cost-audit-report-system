# 11: 拆解 `module.template` 配置包、Excel/T1 导模与实体目录同步（清零 `TemplateService` 旧逻辑）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`10`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. 拆出 `application/TemplateBundleService` + `domain/BundlePlanner`（预检纯内存零写入，正式导入短事务原子提交/回滚）。
2. 重构 `application/TemplateExcelImportService` + `domain/T1BlockMapper` + `infra/TemplateWorkbookReader`（事务外解析 Excel，短事务建模板与首版草稿，承接表 4-9 模板预设映射）。
3. 收口 `application/EntityCatalogSyncService` + `infra/CatalogResourceRepository`（统一管理 `OOS_PC_RPT_RESOURCE` 查询，并经 `TemplateFacade` 暴露供后续 `module.query` 承接原 `SystemMetaController` 资源/字典接口；保留 `GET /api/v1/entity-catalogs/sync-status` 契约与缺表跳过告警）。
4. 新增 `web/TemplateImportController` 与归位 `web/EntityCatalogController`，删除旧 `TemplateController.java` 并清理 `TemplateService.java` 残余大段实现（仅保留极薄的向后兼容桥接直至 Wave 3 Contract 清零）。
5. 同步更新 `template-designer`、`template-publish`、`template-bundle`、`template-excel-import` 4 张功能卡片，并消除 `module.template` 在 `table_ownership.json` 中的全部豁免。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 4.1 节、第 3.1 节（表 #15~#25）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/template/**`（仅 Bundle / Excel / T1 / EntityCatalog / CatalogResource / ImportController 及清理旧文件）
- `docs/index/features/{template-designer,template-publish,template-bundle,template-excel-import}.md`
- `tools/index/table_ownership.json`（移除 `template` 域历史豁免）

## 测试接缝（Seam）与验收标准
- [ ] 配置包预检零写入、T1/Excel 导模、4 项实体目录同步全量回归通过。
- [ ] `module.template` 满足 `ARCH-01~06` 零豁免；命令组 A 全绿（与 `T12` 文件零交集）。

## 独立回滚点
独立子域重构 commit，不影响其他模块。
