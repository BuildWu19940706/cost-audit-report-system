---
id: example-id            # 与文件名一致，小写短横线
title: 功能中文名
files:                    # 本功能的关联文件（校验脚本据此判断卡片是否过期）
  - backend/src/main/java/com/pipeline/report/module/xxx/XxxService.java
  - frontend/src/domains/xxx/views/XxxView.vue
rules: [AT17, M01]        # 追踪矩阵 CSV 中的编号
---

# 功能中文名

## 职责
一句话说明本功能解决什么业务问题、边界在哪里。

## 入口
- 前端路由：`/xxx` → `XxxView.vue`
- 关键前端函数：`XxxView.vue#loadData`、`XxxView.vue#submit`

## API
| HTTP | 路径 | 处理方法 |
|---|---|---|
| POST | `/api/v1/xxx` | `XxxController#create` |

完整调用方见 [api.md](../generated/api.md)。

## 后端核心符号
- `XxxService#create`：做什么、调用了哪些其它服务
- `XxxService#validate`：……

## 数据表
- `OOS_PC_RPT_XXX`：用途；关键字段 `DATA_REV`（乐观锁）……

## 业务规则与不变量
- **AT17**：规则口径简述 → 实现位置 `XxxService#create`
- 不变量：……

## 易错点 / 改动注意
- 改 A 必须同步 B，否则……

## 关联卡片
- 上游：[template-publish](template-publish.md)（原因）
- 下游：[approval](approval.md)（原因）

## 测试
- `ReportSystemAcceptanceTest#testXx`：覆盖 AT17

## 变更历史
- [CR-001](../../changes/CR-001-block-multi-org-ux.md)：简述
