# 成本监审报表前端设计基线规范（1920×1080 桌面优先）

> 本文档为「天然气管输定价成本监审报表系统」的前端 UI 与交互基线规范，在不替换 Element Plus 2.8.8 的前提下，通过 CSS 语义变量统一全站色彩、排版、表格密度与图表规范。
>
> 样式落盘位置：
> - `frontend/src/styles/tokens.css`：原语色阶 + 语义色板 + 排版字阶 + 间距/阴影/密度变量
> - `frontend/src/styles/element-theme.css`：Element Plus 变量桥接、表格密度、固定列柔和阴影、滚动隔离与减弱动态兜底
> - `frontend/src/styles/report-utilities.css`：数字/编码排版类、成本监审语义徽标、工具栏/KPI 条/空状态通用类

## 1. 语义色板与对比度基线

- **使用原则**：业务组件禁止直接写死 Hex 色值或引用 `--raw-*` 原语，一律引用 `--rpt-*` 语义变量。
- **对比度底线**：所有浅底正文、表头计量单位、空态说明、语义徽标均须达到 WCAG 2.1 AA（≥ 4.5:1），禁止在白底/浅灰底使用 `#94a3b8`。

### 1.1 品牌与中性表面

| 角色 | Token | 色值 | 用途 |
| --- | --- | --- | --- |
| 品牌主色 | `--rpt-accent-solid` | `#1D4ED8` | 每页唯一主操作按钮填充（白字 6.70:1） |
| 主色悬停 | `--rpt-accent-hover` | `#1E40AF` | 主按钮悬停/激活（白字 8.72:1） |
| 浅高亮底 | `--rpt-accent-soft` | `#EFF6FF` | 表格悬停行、KPI 激活态 |
| 画布背景 | `--rpt-bg-canvas` | `#F1F5F9` | 页面底层背景 |
| 卡片表面 | `--rpt-bg-surface` | `#FFFFFF` | 卡片、顶栏、弹窗表面 |
| 表头表面 | `--rpt-table-header-bg` | `#F8FAFC` | 多级表头与台账表头底色 |
| 斑马纹 | `--rpt-table-stripe-bg` | `#FAFBFC` | 表格偶数行极淡斑马纹 |
| 文本主色 | `--rpt-text-primary` | `#0F172A` | 标题、KPI 数值、强调信息 |
| 文本正文 | `--rpt-text-body` | `#334155` | 表格数据、表单内容 |
| 文本辅助 | `--rpt-text-muted` | `#64748B` | 计量单位 `(万元)`、空值占位、次要提示（仅限白底 4.76:1 / 浅灰表面 4.55:1；画布底请用 `--rpt-text-secondary`） |

### 1.2 成本监审专属语义色（柔底 + 深字 + 1px 边框 + 非色觉冗余符号）

| 业务语义 | CSS 类名 | 文字色 | 柔底色 | 边框色 | 点/图表色 | 对比度 |
| --- | --- | --- | --- | --- | --- | --- |
| **正常** | `.rpt-badge--normal` | `#15803D` | `#F0FDF4` | `#BBF7D0` | `#16A34A` | 4.79:1 |
| **预警** | `.rpt-badge--warning` | `#B45309` | `#FFFBEB` | `#FDE68A` | `#D97706` | 4.84:1 |
| **超标 / 阻断** | `.rpt-badge--exceed` | `#B91C1C` | `#FEF2F2` | `#FECACA` | `#DC2626` | 5.91:1 |
| **核减** | `.rpt-badge--deduct` / `.rpt-amount-deduct` | `#0F766E` | `#F0FDFA` | `#99F6E4` | `#0D9488` | 5.25:1 |
| **核增** | `.rpt-badge--add` / `.rpt-amount-add` | `#C2410C` | `#FFF7ED` | `#FED7AA` | `#EA580C` | 4.88:1 |
| **已审定** | `.rpt-badge--approved` | `#3730A3` | `#EEF2FF` | `#C7D2FE` | `#4F46E5` | 8.88:1 |

## 2. 排版与数字规范

| 层级 | Token | 字号 | 字重 | 行高（无单位） |
| --- | --- | --- | --- | --- |
| KPI 指标数值 | `--rpt-text-kpi` | `1.375rem` (22px) | `600` | `1.2` |
| 页面标题 | `--rpt-text-page-title` | `1.125rem` (18px) | `600` | `1.3` |
| 卡片/资料标题 | `--rpt-text-section-title` | `0.9375rem` (15px) | `600` | `1.35` |
| 表格正文/表单 | `--rpt-text-body` | `0.8125rem` (13px) | `400` | `1.5` |
| 表头文字 | `--rpt-text-th` | `0.75rem` (12px) | `600` | `1.35` |
| 辅助/计量单位 | `--rpt-text-caption` | `0.75rem` (12px) | `400` | `1.4` |

- **数字对齐**：金额、百分比、数量、版本号、提报次数、时间戳统一使用 `.rpt-num`（`font-variant-numeric: tabular-nums; text-align: right;`）。
- **编码等宽**：模板编码、资料编码、科目编号、表号、作业 ID 统一使用 `.rpt-code`。
- **最小字号底线**：全站不低于 `12px`，禁止 `px` 固定行高。

## 3. 表格、空状态与图表规范

- **工具栏布局**：使用 `.rpt-toolbar` + `.rpt-toolbar-group`，组内间距 `8px`，组间间距 `16px`；每页仅保留 1 个主色填充按钮。
- **表格密度**：默认紧凑模式（行高 `34px`，`size="small"` / `.rpt-table--compact`），多行说明类可切换标准模式（行高 `42px`，`.rpt-table--standard`）。
- **1920 弹性高度**：优先使用 `--rpt-table-viewport-height: calc(100vh - 220px)` 替代固定 `440px / 500px`，消除大屏底部大片留白。
- **固定列阴影与滚动隔离**：左右固定列统一采用柔和投影（`--rpt-shadow-fixed-left` / `--rpt-shadow-fixed-right`）；弹窗、表格与侧栏启用 `overscroll-behavior: contain`。
- **空状态**：使用 `.rpt-empty`，明确区分「暂无数据（引导新建/配置）」与「筛选无结果（提供清空筛选按钮）」。
- **统计图表**：
  - 分类序列色板：`--rpt-chart-series-1` 至 `--rpt-chart-series-6`（深蓝/青绿/琥珀/靛蓝/岩灰/天蓝）。
  - 核增核减瀑布图：申报总计 `--rpt-chart-waterfall-start`、核增 `--rpt-chart-waterfall-add`（配 `+`）、核减 `--rpt-chart-waterfall-deduct`（配 `-`）、审定总计 `--rpt-chart-waterfall-end`。
  - 交互要求：悬停与键盘聚焦同步展示 `tabular-nums` 数值 Tooltip；不单靠颜色编码系列；遵守 `prefers-reduced-motion`。
