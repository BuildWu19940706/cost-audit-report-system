# CR-011 数据编制虚拟穿透行按表号并入正常排序

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-11 |
| 提出人 / 拍板人 | 业务需求方 |
| 状态 | 已实现 |
| 影响规则编号 | AT75（补充排序口径） |
| 影响卡片 | [fill-workspace](../index/features/fill-workspace.md) |

## 背景

上级单位不在某份明细资料的编报范围内时，系统会为上级生成一条“虚拟穿透行”，供其穿透查看下级填报数据。原实现把虚拟行统一追加在列表末尾，导致例如表1-2 在上级列表中排在 5xx 表之后，容易被误认为新增资料或排序错误，也与“目录 + 表号”的阅读顺序不一致。

## 拍板口径

- 单选单位视图生成的 `virtualDrilldown` 行，按 `costMonitorId`（表号）与普通实例行合并排序，不再固定追加在末尾。
- 表号带数字前缀时按数值比较（如 `504` < `525`），无数字前缀时按忽略大小写的字典序比较。
- 普通实例行自身的相对顺序保持不变；多单位视图不生成虚拟行，排序不受影响。

## 改动范围

| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 后端 | `MaterialFillService#insertByCostMonitorId` / `#compareCostMonitorId` / `#leadingNumber` | 虚拟行按表号插入到首个更大表号之前；无表号时保持追加 |
| 后端 | `MaterialFillService#listMaterials` | 虚拟行落位由 `rows.add(vm)` 改为 `insertByCostMonitorId(rows, vm)` |
| 测试 | `VirtualDrilldownRowOrderTest` | 覆盖虚拟行标记与“虚拟行排在更大表号的普通行之前” |
| 前端 | 无 | `DataCompileView.vue` 继续按后端顺序渲染，不做二次排序 |
| 需求文档 | 追踪矩阵 AT75、规格书虚拟穿透说明 | 仅补充排序口径，不新增规则编号 |

## 验证方式

- 自动化：`VirtualDrilldownRowOrderTest#virtualDrilldownRowSortsByCostMonitorIdWithNormalRows`
- 手工：把某明细资料的编报单位范围只勾下级，用上级账号打开「数据编制与填报」，确认该资料显示为“下级填报 · 穿透查看”，且按表号排在对应位置而非末尾。

## 遗留与风险

- 普通实例行仍按 `SOURCE_COMP_ID, SOURCE_INDEX_GID` 排序；若真实实例的索引顺序与表号顺序本身不一致，虚拟行只保证落在“首个更大表号”之前，不会重排真实行。
- 若后续需要整表严格按表号排序，应另行调整列表查询与排序口径，避免只改虚拟行造成混排。
