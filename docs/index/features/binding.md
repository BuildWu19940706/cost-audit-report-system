---
id: binding
title: 报送设置绑定与换版
files:
  - frontend/src/domains/task/api.ts
  - frontend/src/domains/task/index.ts
  - frontend/src/domains/task/taskGid.test.ts
  - frontend/src/domains/task/types.ts
  - frontend/src/domains/task/views/BindingSettingView.vue
  - backend/src/main/java/com/pipeline/report/module/task/application/BindingUseCase.java
  - backend/src/main/java/com/pipeline/report/module/task/application/BindingRules.java
  - backend/src/main/java/com/pipeline/report/module/task/application/RebindMigrationUseCase.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/TaskBindingRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/MaterialCatalogRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/MaterialScopeRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/infra/MigrationRepository.java
  - backend/src/main/java/com/pipeline/report/module/task/facade/TaskFacade.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskDtos.java
  - backend/src/test/java/com/pipeline/report/TaskRebindAndCopySeamTest.java
  - backend/src/main/java/com/pipeline/report/module/template/infra/TemplateRepository.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillDataFacade.java
  - backend/src/main/java/com/pipeline/report/module/fill/facade/FillInstanceFacade.java
  - backend/src/main/java/com/pipeline/report/module/approval/facade/ApprovalFacade.java
  - backend/src/main/java/com/pipeline/report/module/fetch/facade/FetchProfileFacade.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java
  - backend/src/main/java/com/pipeline/report/module/task/web/TaskController.java
  - backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java
  - frontend/src/views/task/BindingSettingView.vue
  - backend/src/test/java/com/pipeline/report/BindingAndVersionSeamTest.java
  - backend/src/test/java/com/pipeline/report/Cr016CatalogDataDrivenFillTest.java
  - backend/src/test/java/com/pipeline/report/GidAndDecimalRoundTripG5Test.java
  - backend/src/test/java/com/pipeline/report/SchemaMigratorAndUniqueIndexG6Test.java
rules: [AT03, AT17, AT38, AT40, AT61, AT80, AT89, S01, S02, S03, S04, S05, S06, S07, S08, V04]
---

# 报送设置绑定与换版

T25 前端迁移。换版预检只采用最近一次请求返回的结果，模板与迁移 GID 全程使用字符串。

首次绑定也核查最新版。换版预检返回 `migrationGid`，采用时重新校验冻结与修订。核对 AT61 时分别验证取消与成功两条路径。

## 职责

把监审任务的一级资料目录（`OOS_PC_SOURCE_INDEX`）绑定到模板具体已发布版本，维护编报范围、校验开关、上级代填与分份开关；模板发布新版后由管理员决定是否换版并迁移既有数据。边界：只做“资料 ↔ 模板版本 + 单位范围”的配置与迁移，普通配置不填报业务值，确认换版会迁移已有数据并重置审批。

## 入口

- 前端页面：`/bindings` → `BindingSettingView.vue`
- 关键后端入口：`TaskController#listBindings`、`TaskController#createBinding`、`TaskController#updateBinding`、`TaskController#previewRebind`、`TaskController#adoptRebind`

## API

| HTTP | 路径 | 处理方法 |
|---|---|---|
| GET | `/api/v1/tasks/{taskGid}/bindings` | `TaskController#listBindings` |
| POST | `/api/v1/tasks/{taskGid}/materials` | `TaskController#registerMaterial` |
| POST | `/api/v1/tasks/{taskGid}/bindings` | `TaskController#createBinding` |
| PATCH | `/api/v1/bindings/{bindingGid}` | `TaskController#updateBinding` |
| PATCH | `/api/v1/bindings/{bindingGid}/display-order` | `TaskController#updateDisplayOrder` |
| POST | `/api/v1/bindings/{bindingGid}/preview` | `TaskController#previewRebind` |
| POST | `/api/v1/bindings/{bindingGid}/adopt` | `TaskController#adoptRebind` |

完整调用方见 [api.md](../generated/api.md)。

## 后端核心符号

- `TaskRebindAndCopySeamTest` 覆盖 19 位冻结实例号、裸高精度小数改码、失败回滚及跨表写限制。换版采用前复核取数路由，按实例号升序锁定并复核冻结与绑定版本，先归档旧轮次，再经填报门面迁移数据和切换指针。

- `BindingUseCase#registerNewMaterial`：新增资料目录项并绑定已发布模板，同时为编报单位创建实例。
- `BindingUseCase#createInitialBinding`：已有资料首次绑定模板版本。
- `BindingUseCase#updateBindingConfig`：更新编报范围、校验开关、上级代填（`allowProxyFill`）与分份（`isComAnn`）；不递增换版修订。
- `RebindMigrationUseCase#previewRebind` / `#adoptMigration`：换版影响预检与实际迁移，按受影响数据版本与单位逐块保留/新增/删除；差异集合取新旧版本并集，删除整块在预检列明并在采用后清值留审计。实体块按稳定 `fieldKey` 映射目录物理列迁移，删除/类型变更列清空。
- `ApplyGeneratedBlockChanges#hasMaterialData`：业务数据表清单 = 维度/明细固定表 + 实体目录声明的物理表，供分份切换与业务数据判定共用。
- `DataVersionUseCase#copyDataVersion`：复制数据版本时遍历实体目录逐表深拷贝。

## 数据表

- `OOS_PC_RPT_TASK_BINDING`：任务 × 资料 × 模板版本绑定，`BINDING_REV` 为换版修订。
- `OOS_PC_RPT_MATERIAL_SCOPE`：编报单位范围，`IS_ACTIVE=0` 为移除（软归档），`SCOPE_REV` 记录范围修订。
- `OOS_PC_RPT_MIGRATION` 保存换版迁移单、范围快照与逐块差异。
- `OOS_PC_RPT_RESOURCE`：实体目录来源；表名与主键来自 `IMPLEMENTATION_REF` 与 `CONTRACT_JSON.pk`。

## 业务规则与不变量

- **S04**：同任务同报表全部数据版本、全部适用单位使用同一具体模板版本；新数据版本沿用绑定。
- **S05**：主动换版只接受目标模板最新已发布版；旧绑定继续可用，确认前又发布新版需重新选择。
- **S06**：换版确认前列明受影响数据版本、单位、数据块与保留/新增/删除/清空项及重审、冻结影响。
- **差异并集与实体迁移（CR-018 / S07 / AT17 / BUG-006）**：`#computeSchemaDiff` 遍历新旧版本并集，旧版有、新版无的整块写入 `blockRemoved=true` 并列入说明；同 `blockKey` 切换 `tableType`/`storageMode`/实体目录时标记 `storageChanged=true` 并列入 `removedBlocks`/`addedBlocks`，采用时先校验新实体目录未禁用、再清理旧块数据按新结构重建。连环改码（如 `A(TEXT)->B(NUMBER)` + `B->C`）仅按映射后目标码判类型变更，不误清后续改码列。实体迁移经 `EntityDataRepository` 校验目录、表名与业务列（仅复制历史行或清理旧块时允许读取已禁用目录），并按物理主键 `pkCol` 逐行更新（断言更新行数 `== 1`），空值列位移亦显式覆盖目标列并置空废弃旧列。
- 易错点：只遍历目标版本会漏掉被删除整块，旧行会残留；只处理 `DIMENSION`/`DTL_JSON` 会让实体块数据停在旧列。
- **V04**：换版影响该任务该报表全部数据版本与单位，各自迁移重审；不影响其他任务。
- **AT80**：`allowProxyFill` 只拦上级对下级的数据填写类写入，提报/撤回/冻结/汇总放行；开关切换不递增 `BINDING_REV`。
- **AT89**：业务数据表清单统一来自实体目录，分份切换与“是否已有业务数据”判定不得再硬编码实体表名；目录表名需过 `^OOS_PC_[A-Z0-9_]+$` 校验。

## 易错点 / 改动注意

- 分份 → 整期切换前用 `FillDataFacade` 扫描非末年数据；漏掉目录新增的实体表会放过“数据失去期间归属”的风险。
- 实体目录禁用后，已绑定实例仍在列表中；填报/保存由 `MaterialFillService#resolveEntityTable` 明确报 `ENTITY_CATALOG_DISABLED`，不要在绑定侧另行判断启用状态，避免出现第二套口径。
- 移除编报单位是软归档（`IS_ACTIVE=0`），不得删除实例与业务数据；重新加入恢复 `IS_ACTIVE=1` 并递增 `SCOPE_REV`。
- 换版预检与迁移必须使用同一份数据表清单，否则预检数量与实际迁移行数会不一致。

## 关联卡片

- 上游：[template-designer](template-designer.md)（模板发布与实体目录配置）
- 下游：[fill-workspace](fill-workspace.md)（实例与填报数据）、[data-version](data-version.md)（版本复制与迁移）

## 测试

- `BindingAndVersionSeamTest#copyDataVersionDeepCopiesEntityRowsResetsApprovalAndIsolatesVersions`：版本复制深拷贝实体行与审批隔离。
- `BindingAndVersionSeamTest#rebindReportsRemovedBlockInPreviewAndClearsItsRowsWithAuditOnAdopt`：删除整块预检列明、采用后清值并留审计。
- `BindingAndVersionSeamTest#entityFieldTypeChangedByCatalogIsClearedOnRebindAndOtherColumnsSurvive`：实体列类型变更清值，其余物理列保留。
- `BindingAndVersionSeamTest#chainedCodeRenameWithTypeChangePreservesSecondField` / `disabledEntityCatalogAllowsRemovingBlockDuringRebind` / `entityRebindMigratesRowEvenWhenPeriodKeyIsNull` / `sameBlockKeyStorageModeChangeClearsOldTableAndMarksStorageChanged`：连环改码、禁用目录删块、物理主键迁移（含空 `PERIOD_KEY` 与空值移列）及同块跨存储切换。
- `Cr016CatalogDataDrivenFillTest`：新增目录表参与保存、复制、探测与禁用报错。
- `Cr010PeriodSplitTest`：分份开关切换与业务数据阻断。

## 验收定位

按 AT03、38、40 分别核对项目改码、公共明细字段迁移、历史实体定义与数据兼容。

## 变更历史

- [CR-018 验收整改第一批：取数空集、计算空值、汇总重算与换版迁移](../../changes/CR-018-验收整改第一批数据正确性修复.md)：差异并集、删除整块清值留痕、实体物理列映射迁移
- [CR-016 实体明细目录配置化同步与数据驱动接入](../../changes/CR-016-实体目录配置化同步.md)：业务数据表清单收敛到实体目录，换版与分份判定不再硬编码实体表
- [CR-010 监审任务周期类型与按周期分份](../../changes/CR-010-监审任务周期类型与按周期分份.md)：分份开关与期间归属
- [CR-005 任务绑定级“是否允许上级代填下级”开关](../../changes/CR-005-allow-proxy-fill.md)：`allowProxyFill` 配置与守卫

<!-- Wave 0 门禁基线同步：关联共享入口（MaterialController / MaterialWorkspaceView / BindingSettingView / TemplateDesignerDialog）经 P0-01/P0-02 修复及 TS noImplicitReturns 校准，本域业务规则无变更。 -->

<!-- Wave 1 架构底座与并发锁序同步（T04~T08）：已完成 shared/adapter.port/kernel/FillInstanceFacade 锁序接缝、P0-03/P0-04/P0-05/P0-06/P1-04 治理与 G2/G3/G5/G6/G8 回归验证。 -->

<!-- Wave 2 T14 同步：只读查询入口迁入 module.query（WorkspaceQueryService / WorkspaceQueryController），关联测试仅切换读入口调用，本域业务规则无变更。 -->
