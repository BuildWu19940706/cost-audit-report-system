# 工单管理

使用 gh 管理 BuildWu19940706/cost-audit-report-system 的 GitHub Issues。
技能生成的规格草案和任务单放在 Issues。正式需求以 AGENTS.md 指定的规格书为准，需求变更仍按第 4.2 节留档。

## 常用操作

- 每次会话首次建单前用 `gh repo view --json nameWithOwner` 核对目标。若不一致，先向用户确认。
- 发布用 `gh issue create --title "标题" --body-file -`，从标准输入提供正文。
- 读取用 `gh issue view <编号> --json number,title,body,labels,comments`。查询用 `gh issue list --state open`，按需加 `--label`。
- 创建子任务用 `--parent <父单号>`，指定前置任务用 `--blocked-by <编号>`。已有工单用 `gh issue edit` 的 `--add-sub-issue` 或 `--add-blocked-by`。
- 无法建立原生关系时，在子单正文顶部写 `Part of #父单号` 和 `Blocked by: #前置单号`。所有前置任务关闭后才可开始。
- 按 [分流标签](triage-labels.md) 用 `gh issue edit` 增删标签。先用 `gh issue comment` 说明处理结果，再用 `gh issue close` 关闭。

## 拉取请求

**PRs as a request surface: no.** 外部 PR 默认不进入工单分流队列。编号不明时先用 `gh pr view` 判断是否为 PR。

## wayfinder

- 用带 `wayfinder:map` 标签的父单记录笔记、已定事项和待解问题。子单用 `wayfinder:<类型>` 标记 research、prototype、grilling 或 task。
- 按父单顺序选择第一个未关闭、无人认领且无未完成前置任务的子单。开始前用 `gh issue edit <编号> --add-assignee @me` 认领。
- 将答案写入评论，关闭子单，把结论摘要和链接补到父单的已定事项中。
