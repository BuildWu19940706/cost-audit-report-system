# CR-009 取数方案改为按取数规则路由

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-11 |
| 提出人 / 拍板人 | 业务需求方 |
| 状态 | 已实现 |
| 影响规则编号 | AT79（修改）、AT83（新增） |
| 影响卡片 | [fetch](../index/features/fetch.md)、[template-designer](../index/features/template-designer.md) |

## 背景

原 AT79 把"切换接口"放在取数方案路由上：模板为每个块维护默认接口 + 候选切换接口，方案按 `(TMPL_GID, BLOCK_KEY)` 指定接口。这带来三个问题：

1. 模板要多维护一份"候选切换接口"，与规则自带的接口形成两处真值；
2. 一个块配置多条取数规则时，方案只能换接口，无法表达"这个监审版本用哪条规则"；
3. 新建取数方案时，未配置取数规则的块被静默过滤，下拉只剩"无数据"且无原因提示。

业务口径确认：**取数方案路由切换的是模板「取数规则配置」里的不同规则；方案只绑定规则，规则再去绑定接口。**

## 拍板口径

- **规则结构**：一条取数规则 = 规则编码/名称 + 唯一取数接口 + 写入策略 + 空集策略 + 匹配主键 + 字段映射 + 附加参数；**删除「候选切换接口」**，模板设计器不再维护接口候选集。
- **默认规则**：同一数据块可有多条规则，必须有且仅有一条默认（`IS_DEFAULT=1`，未显式指定时自动取第一条，多条默认拒绝保存）。
- **路由粒度**：方案路由项唯一键为 `(PROFILE_GID, TMPL_GID, BLOCK_KEY)`，每块**只能绑定一条规则**；路由项不记录模板版本，跨版本按 `PLAN_KEY` 引用。
- **接口归属**：路由项不再保存接口（V12 删除 `RESOURCE_CODE`），接口一律由规则的 `RESOURCE_GID` 联查。
- **运行时解析**：绑定方案 → 锁定方案指定规则；未绑定 → 未传规则按默认规则，显式传入则生效；接口只取规则自带，调用方传入的 `resourceCode` 仅记录不再路由。锁定态传其他规则返回 `FORBIDDEN`；锁定规则不在当前模板版本时报 `NOT_FOUND`，不回退默认。
- **三层保护**：
  1. 模板草稿保存时，被方案引用的规则编码消失（改名或删除）→ `FETCH_PLAN_REFERENCED`，消息列出引用方案；
  2. 发布、换版、绑定方案、保存方案路由时校验版本兼容：发布缺规则 → `FETCH_PLAN_MISSING`；绑定/保存时已采用资料版本缺规则 → `FETCH_PROFILE_INCOMPATIBLE` 并列出资料与版本；换版预检把缺规则列为阻断项；
  3. 运行时硬失败，禁止静默回退。
- **工作台交互**：单表与批量取数弹窗都不再提供规则/接口下拉，只读展示"将执行的规则与接口"（绑定方案显示锁定规则，未绑定显示默认规则）；批量取数未配置规则的块直接跳过。
- **迁移**：`IS_DEFAULT` 按每块 `FETCH_PLAN_GID` 最小一条回填；旧路由项按旧接口反查回填 `PLAN_KEY`（优先保留与旧接口一致的既有编码，否则取同接口 `GID` 最小者，接口对不上清空并在方案页标红"未绑定规则"）；`PLAN_KEY` 唯一约束 `UK_RPT_FETCH_PLAN_KEY` 按 `(TMPL_VERSION_GID, BLOCK_KEY, PLAN_KEY)` 在 V3 已存在，本次补保存层块内查重。

## 改动范围

| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 数据库 | `V12__fetch_rule_routing.sql`（gaussdb / h2 / database 三处镜像） | 新增 `FETCH_PLAN.IS_DEFAULT` 并回填；回填路由项 `PLAN_KEY`；删除 `FETCH_PROFILE_ITEM.RESOURCE_CODE` |
| 后端 | `FetchProfileService` | 候选块返回 `rules` 与 `routable`；路由项只收 `planKey` 并校验生效版本；详情联查规则名称/接口；`resolveLockedRoute` 返回规则；方案保存与绑定前做版本兼容校验 |
| 后端 | `FetchExecutionService#previewFetch` | 规则解析优先级：锁定规则 > 显式传入 > 默认规则；接口取规则；移除候选接口分支 |
| 后端 | `TemplateService#saveFetchPlans` / `saveDraft` / `publishDraft` | 默认列与唯一/默认校验；被引用规则改名删除拦截；发布前引用规则预检 |
| 后端 | `TaskAndVersionService#bindFetchProfile`、`TaskBindingService#previewRebind` | 绑定方案与换版前校验目标版本含方案规则 |
| 前端 | `TemplateDesignerDialog.vue` | 删除候选切换接口；规则列表增加"默认"单选与接口列 |
| 前端 | `FetchProfileView.vue` | 路由项改为规则下拉 + 接口只读；规则失效标红；无规则块置灰提示 |
| 前端 | `MaterialWorkspaceView.vue` | 取数弹窗改为只读展示锁定/默认规则，请求不再传规则与接口 |
| 需求文档 | 追踪矩阵 AT79（改写）、AT83（新增） | 规则路由与引用保护口径 |

## 验证方式

- 自动化：`FetchProfileRoutingTest`（5 个用例：规则锁定与手动切换拦截、未绑定默认/显式覆盖、被引用规则改名删除拦截、发布缺规则阻断、绑定版本兼容阻断、规则编码与默认唯一）
- 回归：`Cr008TemplateDeleteTest`（路由项改为只写 `PLAN_KEY`）；后端全量 102 个用例通过
- 前端：`npm run build` 通过；索引 `gen_index.py` / `check_index.py` 错误 0
- 手工：模板设计器配置两条规则并设默认 → 发布；取数方案只选规则；数据版本绑定方案后工作台只读展示锁定规则；未绑定方案时按默认规则取数

## 遗留与风险

- **一个方案路由对应多个取数接口（报表不同列由多个接口拼成）本次未实施**，按拍板先挂起，后续单独设计（涉及合并阶段与主键对齐）。
- 外部脚本若继续传 `resourceCode`，将不再参与路由；预检上下文记录 `requestedResourceCode` 供排查。
- 旧数据零命中回填的路由项保留空 `PLAN_KEY`，需人工在方案页补选，否则运行时明确报错而非静默取数。
