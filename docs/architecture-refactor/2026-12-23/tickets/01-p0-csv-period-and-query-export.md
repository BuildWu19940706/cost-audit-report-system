# 01: 修复按周期分份明细 CSV 错期（P0-01）与查询资料全量 CSV 静默少行（P0-02）

**所属波次**：Wave 0（门禁基线与高危交付止血）  
**拆分模式**：Tracer-Bullet 垂直切片  
**Blocked by**：None（立即可并行）  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **封堵 P0-01（分份明细全量 CSV 错期交付）**：
   - 修复填报工作台（`MaterialWorkspaceView.vue` `exportCsv` 逻辑）在单单位明细跨页拉取全量 CSV 时漏传 `periodKey` 的缺陷，固定携带当前活动快照 `{ blockKey: snapBlockKey, periodKey: snapPeriodKey, pageNum, pageSize: 5000 }`。
   - 每页返回必须校验期别与 `dataRev` 同首轮快照一致；一旦中途发生改数或期别漂移立即中止导出并明确报错提示，绝不输出跨期拼接的脏 CSV。
2. **封堵 P0-02（查询资料全量 CSV 静默少行）**：
   - 后端新增受控全量导出端点 `POST /api/v1/materials/{relUnitGid}/query/export-csv`（复用 `QueryReportService` 的管辖单位过滤、多单位开关与条件筛选，服务端流式写出 UTF-8 BOM CSV）。
   - 在 `application.yml` 新增配置项 `report.query.csv-max-rows: 50000`（Q7 裁决），超上限时返回 `VALIDATION_ERROR` 明确提示缩小筛选范围，严禁静默截断。
   - 前端 `QueryMaterialPanel.vue` 改调新二进制下载端点并正确解包 JSON 错误体，彻底移除无效的 `?includeAllRows=true` 与 `full.rows` 单页静默降级。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P0-01、P0-02）、第 4.4 节、第 5.4 节（G1）
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q7）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/module/fill/MaterialController.java`（仅新增 `/materials/{relUnitGid}/query/export-csv`）
- `backend/src/main/java/com/pipeline/report/module/query/QueryReportService.java`
- `backend/src/main/resources/application.yml`（仅新增 `report.query.csv-max-rows: 50000`）
- `frontend/src/views/fill/MaterialWorkspaceView.vue`（仅 `exportCsv` 及相关辅助函数）
- `frontend/src/views/fill/QueryMaterialPanel.vue`
- `backend/src/test/java/com/pipeline/report/CsvExportIntegrityG1Test.java`（新增）
- `frontend/src/utils/csvExportIntegrity.test.ts`（新增，如需要配合抽纯辅助函数则一并加入 `frontend/src/utils/csvExportIntegrity.ts`）

## 测试接缝（Seam）与验收标准
- [ ] **G1 反例（后端 + 前端）先红后绿**：
  - 构造按周期分份资料（2023/2024/2025 各灌入不同特征数据且单期多页），验证非末年（2023）导出全量 CSV 100% 为 2023 年数据，零末年混入；模拟跨页拉取期间 `dataRev` 变化能立即中止报错。
  - 构造查询资料 501 行（默认页长 20），在第 2 页执行导出精确输出 501 行 UTF-8 BOM CSV；构造超 `report.query.csv-max-rows` 上限场景验证返回 `400 VALIDATION_ERROR` 且不静默截断；验证非管辖单位调用导出被 `403 FORBIDDEN` 拦截。
- [ ] 既有 39 个后端测试 + 前端测试构建全绿，不触碰功能卡片 `docs/index/features/query-material.md`（由 T02 统一同步）。
- [ ] 运行 `export PATH="/usr/local/apache-maven-3.9.9/bin:$PATH" && (cd backend && mvn test) && (cd frontend && npm test && npm run build)` 全绿。

## 独立回滚点
本票为独立止血 commit，与门禁脚本变更解耦，任何后续门禁调整均不回退本修复。
