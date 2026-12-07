# 第 2 批独立代码审查返工缺陷清单

最终验收未通过，请逐条修复以下缺陷并重新运行全部前后端构建与测试：

## 一、阻断缺陷（必须修复）

### 1. `frontend/src/components/HeaderColumnNode.vue`：`el-date-picker` 选完日期或切换年月后永久卡死在编辑态，点击外部无法退出
- **位置**：`HeaderColumnNode.vue:101-112`、`176-178`
- **根因**：仅监听了 `@blur="finishEdit(row, node.field)"`。在 Element Plus 2.8.8 中点击日历日期、切换年月按钮或点击外部关闭日历面板时，日历内部会截获焦点且关闭面板后不会重新触发输入框 `blur`，导致单元格一直停留在 `<el-date-picker>` 编辑态，点击页面空白处或保存按钮都无法退出。
- **期望修复**：
  - 为 `<el-date-picker>` 增加 `@visible-change="(visible: boolean) => { if (!visible) finishEdit(row, node.field) }"`（并在使用清空或键盘输入时确保不会误提前销毁，日历面板关闭后可靠退出编辑态回归轻量文本展示）。

### 2. `frontend/src/components/HeaderColumnNode.vue`：`el-select` 缺少 `automatic-dropdown` 导致需点击两次，且外层 `@keydown.capture="onEditorKey"` 破坏下拉/日历键盘交互
- **位置**：`HeaderColumnNode.vue:34`、`60-61`、`66-99`、`180-194`
- **根因**：
  1. 布尔与枚举 `<el-select>` 默认 `automatic-dropdown=false`，单击展示态 `<div>` 切换挂载 `<el-select>` 并调用 `focus()` 后下拉菜单不会自动展开，用户必须再点击第 2 次才能选值；
  2. 外层 `.dyn-cell` 的 `@keydown.capture="onEditorKey"` 在按下 `Enter`/`Escape` 时无条件 `nextTick` 销毁编辑态，破坏 `el-select` / `el-date-picker` 面板内按 `Enter` 展开或选中、按 `Escape` 收起面板的原生交互。
- **期望修复**：
  - 为布尔与枚举 `<el-select>` 添加 `automatic-dropdown`，实现单击展示态即刻展开下拉菜单；同时配合 `@visible-change="(visible: boolean) => { if (!visible) finishEdit(row, node.field) }"` 在选值或点击外部收起下拉后自然退出编辑态；
  - 仅在纯文本/数值 `<el-input>` 上监听 `Enter` / `Escape` 退出编辑态（不要在外层 `.dyn-cell` 上对 `el-select` 和 `el-date-picker` 无差别捕获 `Enter` / `Escape`）。

---

## 二、一并处理的轻量建议优化（防边界隐患）

1. **`frontend/src/components/DynamicReportTable.vue`**（L108–116）：当非维度表且无 `block.items` 时，策略仅依赖列 `fieldKey`，按列缓存而非 `rows.length × fields.length` 重建，避免大明细表增删行全量重建 `policyCache`。
2. **`frontend/src/components/HeaderColumnNode.vue`**（L277–285）：为 `.cell-display-trigger` 补充适当左右内边距与单行省略样式（`padding: 0 4px; overflow: hidden; text-overflow: ellipsis;`）。
3. **`frontend/src/views/template/TemplateDesignerDialog.vue`**（L1843–1844）：首次打开设计器时改为 `await Promise.all([session.ensureDesignerMetaLoaded(), loadVersion(versionGid)])` 并发加载。
4. **`frontend/src/views/fill/MaterialWorkspaceView.vue`**（L755–771）：`persistCurrentBlock()` 保存成功后立即清空 `deletedKeys.value = []`。
5. **`frontend/src/views/fill/QueryMaterialPanel.vue`**（L320）：CSV 全量导出兜底 `full.allMatchedRows ?? full.rows ?? []`。
6. **`backend/src/main/java/com/pipeline/report/common/BatchQuery.java`**（L19–22）：增加 `if (ids == null || ids.isEmpty()) return;` 与去重后空集合提前返回保护。
7. **`backend/src/main/java/com/pipeline/report/module/query/QueryReportService.java`**（L234）：`forEachMappedRow` 增加 `if (resp.getRows() == null) return;` 判空保护。

---

## 三、返工后必跑验证
修复完成后必须重新运行并确认退出码 0：
1. `npm --prefix frontend run build`
2. `/Users/wulin/.m2/wrapper/dists/apache-maven-3.9.16/56ba1f9f/bin/mvn -f backend/pom.xml package -o`
并在最终输出中列出本次返工修改的文件清单与验证输出。
