<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->

# 代码锚点反查

由代码中的 `@feature <卡片id> [@rule 编号...]` 注释生成。用于从功能卡片反查具体实现位置。

## excel-io

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/excel/ExcelService.java` | `exportMaterial` | AT69 |
| `backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java` | `exportFilteredRowsWithOriginalColumns` | AT69 |

## fill-workspace

| 文件 | 符号 | 规则 |
|---|---|---|
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `getMultiOrgBlockData` | AT68 |
| `backend/src/main/java/com/pipeline/report/module/fill/MaterialFillService.java` | `loadMultiOrgFilteredRows` | AT68 |
| `backend/src/test/java/com/pipeline/report/MultiOrgBlockViewAndExportTest.java` | `filterAndPageAcrossUnits` | AT68 |
| `frontend/src/views/fill/MaterialWorkspaceView.vue` | `onWorkspaceOrgMultiChange` | AT68 |

