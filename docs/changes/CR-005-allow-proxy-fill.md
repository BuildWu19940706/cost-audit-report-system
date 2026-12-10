# CR-005 任务绑定级“是否允许上级代填下级”开关

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-10 |
| 提出人 / 拍板人 | 用户 |
| 状态 | 已实现 |
| 影响规则编号 | AT80（新增） |
| 影响卡片 | [fill-workspace](../index/features/fill-workspace.md) |

## 背景

当前写入守卫 `WriteGuardService#requireWritable` 只要目标单位是操作人本单位或其下级（`SYS_MOCK_ORG.ORG_PATH` 前缀判定）即放行，系统无法表达“某张报表必须由下级自填、上级不得代填”的监管要求。

## 拍板口径

- 开关落在**任务绑定层**（`OOS_PC_RPT_TASK_BINDING`），即「任务与报送配置 → 报送数据设置」里每条目录资料一个开关，与「提报前强校验」并列；默认允许，单一布尔，不做单位白名单。
- 关闭后仅禁止对**下级实例**的**数据填写类**写入：手工保存、Excel 导入、接口取数、无业务声明、复核沿用复制汇总。
- 放行：提报、撤回、单表冻结/重开、公式重算、汇总到本级；上级只读查看下级不受影响。
- 切换开关不递增 `BINDING_REV`，仅更新 `LAST_UP_TIME`/`LS_MODIFIER`；换版沿用原值（绑定为原地更新 `TMPL_VERSION_GID`，开关天然继承）。
- 前端在下级且被禁时置灰数据填写类按钮并提示，汇总与公式计算保持可用；服务端为最终授权依据。
- 沿用 `TASK_SETTING` 权限，不新增菜单。

## 改动范围

| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 数据库 | `V10__allow_proxy_fill.sql`（三处镜像） | `OOS_PC_RPT_TASK_BINDING.ALLOW_PROXY_FILL NUMERIC(2) DEFAULT 1` |
| 后端 | `WriteGuardService#requireWritable(..., boolean guardProxyFill)` | 新增代填校验维度，命中抛 `PROXY_FILL_FORBIDDEN` |
| 后端 | `MaterialFillService#saveBlockData/#setBusinessState/#reviewCopiedAggregation`、`ExcelService`、`FetchExecutionService` | 数据填写类入口传 `guardProxyFill=true` |
| 后端 | `TaskBindingService`、`TaskController` | 列表/新建/更新读写 `allowProxyFill` |
| 前端 | `BindingSettingView.vue` | 行内/新建/首次绑定增加开关 |
| 前端 | `MaterialWorkspaceView.vue` | 禁代填时置灰数据填写按钮 + 顶部提示条；多单位协同模式下按行判定 |
| 前端 | `DynamicReportTable.vue`、`HeaderColumnNode.vue`、`utils/headerTree.ts` | 新增可选 `rowEditable` 行级可编辑判定，供多单位模式下只读下级行 |
| 需求文档 | 追踪矩阵 AT80、fill-workspace 卡片 | |

## 验证方式

- 自动化：`WriteGuardHttpSeamTest#allowProxyFillSwitchOnlyGuardsDataFillEntries`
- 手工：账号 `admin`（总部）关闭某华东资料的开关后，`admin` 保存该下级资料应被拒；`east_filler`（本单位）保存正常；`admin` 汇总/公式计算/提报仍可用。

## 遗留与风险

- 审计仅记录 `LS_MODIFIER`/`LAST_UP_TIME`，无法追溯历史变更明细（已拍板）。
- 单一布尔、无单位白名单：无法表达“总部可代填、分公司不可代填作业区”的层级差异，届时需另开 CR 升级为策略 JSON。
