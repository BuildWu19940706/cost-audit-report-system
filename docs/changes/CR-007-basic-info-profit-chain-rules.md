# CR-007 基本情况表利润链合计计算与校验

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-10 |
| 提出人 / 拍板人 | 需求方（范围、拆分、落地方式三项逐项拍板） |
| 状态 | **已实现**（2026-12-10） |
| 影响规则编号 | C02（修改）、AT81（新增） |
| 影响卡片 | [calc-validate](../index/features/calc-validate.md) |

## 1. 背景

表 1-1「基本情况表」（`COST_0e182f78_S03`）此前只有 18 条关系规则：资产、负债、营业总收入、年末从业人数、从业人员薪酬五项做合计一致性校验，另加资产负债率三列计算。利润链上的营业总成本、营业利润、利润总额、净利润四行既无计算规则也无校验规则，填报值只能靠人工保证上下级一致。

## 2. 拍板口径

1. **范围**：只补利润链 4 行 —— `ROW_19` 营业总成本、`ROW_34` 营业利润、`ROW_37` 利润总额、`ROW_39` 净利润；资产、负债、营业总收入、人数、薪酬五项已有的一致性校验不动。
2. **拆分**：按运算性质区分「自动计算」与「只校验」：
   - 目标行由本节直接下级合计项构成 → `CALC`，计算时按公式重算并写入；公式结果与填报值一致时不产生差异。
   - 目标行跨多个分项，或含独立估计项需保留企业原值 → `VALIDATE`，只比对不覆盖。
   据此：`ROW_19`、`ROW_37` 为 `CALC`；`ROW_34`、`ROW_39` 为 `VALIDATE`。
3. **落地**：只改 T1 模板配置 JSON，「按 Excel 生成模板」（`importT1Templates`）时随模板一并生成；不动启动补数据、不改动已发布版本、不迁移存量数据。三个年度列（`FIELD:B` 2023、`FIELD:C` 2024、`FIELD:D` 2025）各一套，共 12 条规则。
   注意：导入按 `TMPL_CODE + SCOPE_TYPE='COMMON'` 判重，**已存在同 code 的模板会整张跳过**（前端提示「已存在模板将自动跳过」），不会增量更新规则。已有 36 张模板的环境要让新规则生效，需先删除/归档该模板再导入，或在空库首次导入时生效。

## 3. 规则清单

所有规则 `scope=SPECIFIED_ITEM`、`level=ERROR`、`languageVersion=REPORT_EXPR_V1`，导入时 `tolerance` 固定 `0.01`、`aggPhase` 固定 `RECALCULATE`。

| 目标行 | 规则键（以 `FIELD:B` 为例） | 类型 | 表达式 | 来源项目 |
|---|---|---|---|---|
| ROW_19 营业总成本 | `BASIC_TOTAL_COST_...:FIELD:B` | CALC | `(p0+p1)` | ROW_20 主营业务成本、ROW_21 其他业务成本 |
| ROW_34 营业利润 | `BASIC_OPERATING_PROFIT_...:FIELD:B` | VALIDATE | `total = (p0-p1-p2-p3-p4-p5-p6+p7+p8+p9+p10+p11+p12)` | ROW_16 营业总收入、ROW_19 营业总成本、ROW_22 税金及附加、ROW_24 销售费用、ROW_25 管理费用、ROW_26 研发费用、ROW_27 财务费用、ROW_28 其他收益、ROW_29 投资收益、ROW_30 公允价值变动收益、ROW_31 信用减值损失、ROW_32 资产减值损失、ROW_33 资产处置收益 |
| ROW_37 利润总额 | `BASIC_TOTAL_PROFIT_...:FIELD:B` | CALC | `(p0+p1-p2)` | ROW_34 营业利润、ROW_35 营业外收入、ROW_36 营业外支出 |
| ROW_39 净利润 | `BASIC_NET_PROFIT_...:FIELD:B` | VALIDATE | `total = (p0-p1)` | ROW_37 利润总额、ROW_38 所得税 |

归类说明：

- `ROW_19`、`ROW_37`：目标行由直接下级合计项构成（营业总成本＝主营成本＋其他成本；利润总额＝营业利润＋营业外收入−营业外支出），属合计链，重算只是等值复核，故设 `CALC`。
- `ROW_34`：跨 13 个分项（收入、成本、税金、三项费用、四项损益、资产处置），任一分项错配都应由校验提示而非静默改写，故设 `VALIDATE`。
- `ROW_39`：虽只含「利润总额−所得税」，但减项所得税是企业独立估计值，重算会覆盖企业判断，故设 `VALIDATE`。
- `ROW_34` 的收入项取 ROW_16 营业总收入（其自身已有「主营＋其他」校验），不展开到 ROW_17、ROW_18，避免同一口径两处重复维护。

## 4. 改动范围

| 层 | 文件 / 符号 | 说明 |
|---|---|---|
| 配置 | `docs/requirements/03_模板与样例/成本调查表_T1模板配置_20261115.json` → 表1-1 `versions[0].expressionRules` | 18 条 → 30 条，按年度分组插入，新增规则排在当年 6 条之后 |
| 后端 | 无代码改动 | `TemplateService#convertT1ExpressionRules`、`CalcAndValidateService#executeCalculate` / `#validateMaterial` 已支持 `CALC`/`VALIDATE` + `RECORD_SET`/`CURRENT_RECORD` 与 `SPECIFIED_ITEM` |
| 测试 | `RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules`（原 `...And18Rules`）、`#test02b_T1BasicInfoProfitChainCalcAndValidate` | 前者断言 30 条与类型归属，后者覆盖写保护、校验命中与计算结果 |
| 需求文档 | 规格书 C02、追踪矩阵 C02 与新增 AT81 | 见第 5 节 |

生效路径（空库或首次导入）：导入模板 → 任务绑定新版模板 → 取数/填报 → 「计算」执行 2 条 CALC → 「校验」执行 4 条 VALIDATE（含既有 5 条合计校验）。存量环境因导入判重会整表跳过，需删除后重建该模板。

## 5. 需求文档同步

- 规格书 C02 原文「基本情况表资产、负债、收入、成本、人数及薪酬合计保留企业填报值，只做一致性校验」改为：资产、负债、营业收入、人数、薪酬合计保留企业填报值只做一致性校验；营业总成本、利润总额按下级合计自动计算；营业利润、净利润做一致性校验。
- 追踪矩阵 C02 验收断言同步，并新增 AT81 记录本配置的四行口径。

## 6. 验证方式

- 自动化：
  - `RouteAHardeningTest#test02_T1ImportRetainsKeysCellOverridesDefaultsAnd30Rules`：导入后表 1-1 为 30 条规则，4 个规则键的 CALC/VALIDATE 归属正确。
  - `RouteAHardeningTest#test02b_T1BasicInfoProfitChainCalcAndValidate`：营业总成本/利润总额被写保护拒绝人工直填（`FORBIDDEN`）；营业利润按错误口径校验命中 `RECONCILE_MISMATCH`；执行计算后营业总成本 500、利润总额 360，再次校验利润链四条规则全部通过。
- 口径自洽：中台 Mock（`MockExternalFetchAdapter#buildBasicInfoTableRows`）按「上级＝下级之和／差」构造，四行在 2023～2025 三列上均满足公式，取数后计算不产生改写、校验不产生 `RECONCILE_MISMATCH`。
- 手工：`admin` 执行「按 Excel 生成模板」→ 绑定单位 → 取数 → 计算 → 校验；预期 30 条规则中 6 条 `CALC`、24 条 `VALIDATE`，校验通过。营业总成本/利润总额在前端为只读计算格。

## 7. 遗留与风险

- 计算与校验的分界依赖人工判断：后续若把 `ROW_39` 所得税纳入自动推导，需重新评估 `ROW_37`/`ROW_39` 的类型归属。
- 空值口径：加减法未填来源按 0 参与（C10），行已存在但下级全空时执行「计算」会把 `ROW_19`、`ROW_37` 写成 `0`；若业务不接受该展示，需另行配置空值策略。
- 写保护沿用既有机制：`MaterialFillService#enforceCellWriteProtection` 把 CALC 目标格视为公式格，人工保存抛 `FORBIDDEN`；要让企业可改需在单元格配置开 `allowManualOverride`（需 `OVERRIDE_FORMULA` 菜单），本 CR 未开。
- 本 CR 只改模板配置，不改已发布版本；历史已发布模板仍按 18 条规则运行，换版后才生效。
- 存量环境生效需人工处理：`importT1Templates` 见 `TMPL_CODE` 已存在即跳过，不会把新规则追加到既有模板版本；本次未新增「刷新 T1 模板」入口，也未改启动补数据。
- 规则键沿用 `BASIC_<语义>_COST_0e182f78_S03_MAIN:FIELD:<列>` 命名，与既有 18 条一致。
