# 10: 拆解 `module.template` 核心（`TemplateFacade`、主档/草稿/4 分项校验引擎/两段式防竞态发布、剥离表 4-9 硬编码）

**所属波次**：Wave 2（纯算法引擎抽离与标杆业务域拆解）  
**拆分模式**：Module Deep Refactor  
**Blocked by**：`09`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **跨模块唯一契约**：新建 `module/template/facade/TemplateFacade.java` 与不可变结构快照 `TemplateDefinition` / `EntityCatalogMeta`，对外屏蔽内部 JDBC Map。
2. **拆解核心用例与纯校验域**：
   - `application/TemplateCatalogService`（主档 CRUD、引用删除守卫、自定义类型管理，收口 `CUSTOM_TYPE` 写入）；
   - `application/TemplateDraftService`（事务外规范化 + `TransactionTemplate` 短事务原子校验 `DRAFT_REV` 整版保存）；
   - `domain/TemplateCheckEngine` + 4 个分项校验器（`BlockStructureValidator`、`RuleAstAndDagValidator` 复用 `engine.formula`、`FetchPlanValidator`、`EntityBindingValidator`，纯内存返回 `List<ValidationIssue>`）；
   - `application/TemplatePublishService`（两段式防竞态发布：事务外校验 → 短事务 `FOR UPDATE` 锁版本行并重验 `DRAFT_REV`、外部依赖版本及已绑定取数方案路由，CAS 更新 `PUBLISHED` 与 `BigDecimal` 哈希）；
   - `infra/{TemplateRepository,TemplateVersionRepository,TemplateDefinitionRepository,CustomTypeRepository}`；
   - `web/{TemplateCatalogController,TemplateVersionController}`（URL 100% 保持，入参升级为强类型 Record DTO）。
3. **剥离启动期表 4-9 硬编码（P2-01）**：从 `ApplicationReadyEvent` 启动链路移除 `ensureTable49PresetStructure`（迁至显式幂等修复方法或 T1 映射器，保持通用引擎纯净）。
4. `TemplateService.java` 暂留薄门面委托供 `T11`/`T12` 无缝衔接。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P2-01）、第 4.1 节

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/template/facade/**`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/web/{TemplateCatalogController,TemplateVersionController,dto/**}`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/application/{TemplateCatalogService,TemplateDraftService,TemplatePublishService}.java`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/domain/**`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/infra/{TemplateRepository,TemplateVersionRepository,TemplateDefinitionRepository,CustomTypeRepository}.java`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/{TemplateService,TemplateController}.java`
- `backend/src/test/java/com/pipeline/report/TemplateValidateAndPublishSeamTest.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] `TemplateValidateAndPublishSeamTest` 先红后绿：覆盖 4 分项校验器、并发改草稿导致发布 `REV_CONFLICT` 拒止、`BigDecimal` 定义快照哈希、同 `requestId` 幂等回放。
- [ ] `ARCH-02` 验证 `module.template.domain` 零 Spring/JDBC 依赖；命令组 A 全绿。

## 独立回滚点
保持全部 `/api/v1/templates/**` 路由与既有签名兼容。
