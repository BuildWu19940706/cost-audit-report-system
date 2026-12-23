# 06: 落地 `adapter/{port,mock}`、正交 Profile 隔离、清零 `SYS_MOCK_ORG` 直查与 `module.ops` 隔离（G8）

**所属波次**：Wave 1（技术底座、正交隔离与并发锁序收口）  
**拆分模式**：Wide Refactor — Expand & Migrate  
**Blocked by**：`04`, `05`  
**执行 Provider**：`acpRegistry_codebuddy_code` / `deepseek-v4-pro`  
**交叉 Review**：`codex` / `gpt-6.3-astra`  
**Status**：ready-for-agent

## What to build
1. **防腐端口与 Mock Profile 隔离**：
   - 建立 `adapter/port/{OrgPort,MenuAuthPort,ExternalFetchPort}.java`（仅依赖 `shared.*`，在 `OrgPort` 增加批量 `findByCompIds(Collection<String>)`；保留原 `adapter/*Adapter` 继承/兼容过渡以便存量调用无痛衔接）。
   - 将 3 个 Mock 实现迁入 `adapter/mock/` 并强制标注 `@Profile({"local", "demo"})`。
2. **正交 Profile 与启动安全守卫**：
   - 建立 `bootstrap/WebMvcAndSecurityConfig.java`（承接 `WebConfig` 拦截器/CORS/POI 安全阈值），新增生产安全启动断言：当处于 `gaussdb` 且未激活 `local`/`demo` 时，若缺少外部 Port 实现或 `report.security.allow-demo-fallback=true` / `expose-available-users=true` 直接 Fail-Fast 拒绝启动；非演示环境拦截器拒绝裸客户端伪造 `X-User`。
   - 更新 `docker-compose.yml` 后端为 `SPRING_PROFILES_ACTIVE: gaussdb,demo`，同步 `application*.yml`。
3. **清零业务 SQL 直查 `SYS_MOCK_ORG`**：
   - 修复 `TaskAndVersionService.java`（`L52`）与 `TaskBindingService.java`（`L477,L481`），改为查询业务范围 `SOURCE_COMP_ID` 后经 `OrgPort#findByCompIds` 内存关联机构名称与排序。
4. **离线隔离 `TemplateRebuildService` 至 `@Profile("ops") module.ops`**：
   - 新建 `module/ops/application/OfflineTemplateRebuildService.java` 与 `module/ops/web/OpsTemplateRebuildController.java`，全部强制标注 `@Profile("ops")`。
   - **彻底移除对 `OOS_PC_RPT_CHANGE_LOG` 与 `OOS_PC_RPT_APPROVAL_ACTION` 的物理 `DELETE`**，改为追加 `TEMPLATE_REBUILD` 审计记录；删除 `TemplateController` 中的 `/templates/rebuild-entity-templates` 在线端点与旧 `TemplateRebuildService.java`。
   - 同步移除 `tools/index/table_ownership.json` 中 `SYS_MOCK_ORG` 与 `TemplateRebuildService` 的 Wave 1 冻结豁免。

## 基准参考指针
- `docs/architecture-refactor/2026-12-23/final-refactor-plan.md` 第 1.3 节（P0-04/P0-05）、第 3.5 节、第 4.1 节、第 5.4 节（G8）
- `docs/architecture-refactor/2026-12-23/plan-grilling-decisions.md`（Q3、Q7）

## 授权修改文件白名单
- `backend/src/main/java/com/pipeline/report/bootstrap/WebMvcAndSecurityConfig.java`（新增）
- `backend/src/main/java/com/pipeline/report/adapter/**`
- `backend/src/main/java/com/pipeline/report/module/ops/**`（新增）
- `backend/src/main/java/com/pipeline/report/module/template/TemplateRebuildService.java`（删除）
- `backend/src/main/java/com/pipeline/report/module/template/TemplateController.java`（仅删 rebuild 端点）
- `backend/src/main/java/com/pipeline/report/module/task/TaskAndVersionService.java`（仅清 `SYS_MOCK_ORG`）
- `backend/src/main/java/com/pipeline/report/module/task/TaskBindingService.java`（仅清 `SYS_MOCK_ORG`）
- `backend/src/main/resources/application*.yml`
- `docker-compose.yml`
- `tools/index/table_ownership.json`（清零 Wave 1 对应豁免）
- `backend/src/test/java/com/pipeline/report/ProfileAndOpsIsolationG8Test.java`（新增）

## 测试接缝（Seam）与验收标准
- [ ] **G8 反例先红后绿**：用 `ApplicationContextRunner` 验证 `profiles("gaussdb")`（不含 `demo`/`ops`）缺真实外部 Port 或开启 `allow-demo-fallback=true` 时启动必然失败；验证在线环境请求 `/api/v1/templates/rebuild-entity-templates` 返回 404；验证 `ops` 模式下失败完整回滚且不删除既有 `OOS_PC_RPT_CHANGE_LOG`。
- [ ] `ARCH-06` 通过，`check_index.py --strict` 验证业务包对 `SYS_MOCK_*` 引用为 0、对 `CHANGE_LOG` 的 `DELETE` 为 0。
- [ ] 命令组 A 全绿。

## 独立回滚点
独立 commit，不影响数据写路径与核心填报流程。
