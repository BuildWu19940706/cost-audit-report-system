# AGENTS.md — 天然气管输定价成本监审报表系统

> 本文件是所有 AI 编码助手（Antigravity / Codex / Claude Code / Gemini / CodeBuddy）的唯一入口。
> 先读本文，再用[文档总索引](docs/README.md)查证。人类开发者从 [开发者手册](docs/开发者手册.md) 开始。

## 1. 项目速览

- 资料按任务、数据版本、编报单位形成实例。按块填报，整表审批。后端 Java 17、Spring Boot 3.3.5、POI 5.3.0，JDBC 直写 SQL。版本见 [pom.xml](backend/pom.xml)。
- 前端：Vue 3 + TypeScript + Element Plus + Pinia + Vite，axios 实例 `frontend/src/api/client.ts`（baseURL `/api/v1`）。`frontend/`
- 数据库为 openGauss / GaussDB，本地默认 `local` 使用 H2。前端版本按 [package.json](frontend/package.json) 与锁文件，变更依赖需明确授权。
- 需求口径：`docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md`（最高优先）。
- 规则编号：`docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv`（AT/M/C/F/A/R/H/T/S/E/DQ/V/G；Q 为待确认事项）。

### 协作与验收

- 业务开发、缺陷、重构或继续协作，先运行 `~/.local/share/codex-codebuddy/dualai mode "$(git rev-parse --show-toplevel)"`。仅 ENABLED 时读同目录 README 并查 `dualai list`。停用按常规流程，状态异常或仓库不明不外发。
- 启用时 Codex 澄清、设计、拆单并独立复测审查，CodeBuddy 按 [CODEBUDDY.md](CODEBUDDY.md) 实现和开发测试。除用户明确授权，Codex 不代写实现。文档、咨询和只读分析按授权直接办理。
- 派单先核项目、干净基线、外发内容、额度与验收条件。付费、高风险或重大架构调整须先确认。保留用户修改，未经授权不外发、提交、推送、合并或部署。详见[协作与验收流程](docs/开发者手册.md)。
- 新功能先确定规则和可验证场景，再按第 4 节同步文档。缺陷先复现、定位根因，再做回归。独立验收核对规范、需求、权限、变更范围、测试证据和文档同步，失败退回，受阻如实报告。

## 2. 定位流程（改需求前必读，禁止一上来全量读代码）

1. 用下方「路由表」按关键词找到功能卡片 `docs/index/features/<id>.md`，先读卡片。
2. 查[术语表](GLOSSARY.md)和相关 [ADR](docs/adr/)，再按需依次查机械层（脚本静态提取，关键行为回到源码核验）：
   - `docs/index/generated/api.md`：端点 → Controller 方法 → 下游 Service 调用 → 前端调用方
   - `docs/index/generated/frontend.md`：路由 → 页面 → 函数 → 调用的 API
   - `docs/index/generated/backend.md`：类 → 方法 → 涉及表 → 跨组件调用
   - `docs/index/generated/db.md`：表 → 列/索引/注释 → 引用的 Java 类
   - `docs/index/generated/rule-coverage.md`：规则编号 → 卡片 → 测试
   - `docs/index/generated/anchors.md`：代码锚点 `@feature` 反查
3. 用 `类名#方法名` / `文件名#函数名` 在代码中 grep 定位，只读相关方法，不要整文件通读大文件。
4. 按规则编号找影响面：`grep -rn "AT17" docs/index backend/src frontend/src`。

## 3. 路由表（关键词 → 功能卡片）

| 卡片 id | 功能 | 关键词 |
|---|---|---|
| template-designer | 模板设计器 | 数据块、维度块、明细块、字段、固定项目、表头、单元格配置、草稿、TemplateDesignerDialog |
| template-excel-import | 模板 Excel 导入 | T1 模板、原始调查表、按 Excel 生成模板、import-t1 |
| template-bundle | 模板配置包导入导出 | 配置包、跨环境迁移、bundle、契约规范 |
| template-publish | 模板发布 | 发布、版本号、最新已发布版、发布中心、复制模板 |
| task-scope | 任务与填报范围 | 监审任务、填报单位、scope、组织树、上下级 |
| data-version | 数据版本 | 数据版本复制、整版本冻结/解冻 |
| binding | 报送设置绑定与换版 | 绑定、首次绑定、换版、迁移、预检、资料新增、校验开关、AT61 |
| fill-workspace | 填报工作台 | 资料工作台、数据编制、保存、上级代填、无相关业务、单表冻结/重开 |
| fetch | 接口取数 | 取数、外部接口、4 写 3 空、取数计划、映射 |
| calc-validate | 计算与校验 | 公式、表达式、AST、校验、空值策略、DAG、循环依赖 |
| approval | 整表审批与重开 | 提报、初审、复核、撤回、审批轮次、取数资格、三岗互斥、重审 |
| aggregate | 单位汇总 | 汇总、上级汇总下级、待更新、汇总当天组织关系 |
| excel-io | 数据 Excel 导入导出与动态表头 | 导出、导入预检、主键同步、清空当期、追加、动态表头、合并导出 |
| query-material | 查询材料 | 查询模板、查询报表、只读汇编 |
| write-guard | 写入守卫与权限 | WriteGuard、菜单权限、乐观锁 DATA_REV/ROW_REV、X-User、演示账号 |
| job-audit | 异步任务与审计日志 | 异步作业、5000 行阈值、进度轮询、审计日志 |

未命中时：查 `docs/index/generated/features.md` 的卡片目录，或在 `docs/index/generated/` 中全文搜索。

## 4. 硬规则

### 4.1 改完代码必须同步索引
1. 运行 `python3 tools/index/gen_index.py` 重新生成机械层（已启用项目钩子时 pre-commit 也会执行）。
2. 更新受影响的功能卡片：行为、规则、易错点、关联文件、核心符号有变化就改；新增文件要登记到卡片 `files`。
3. 新增关键方法时，在方法上方加锚点注释：`// @feature <卡片id> @rule AT17`（Vue 模板中用 `<!-- @feature ... -->`）。
4. 运行 `python3 tools/index/check_index.py`，错误必须清零；警告逐条判断。
5. `docs/index/generated/` 下文件禁止手改。

### 4.2 需求变更必须留档
1. 每次需求调整新建 `docs/changes/CR-<三位序号>-<简述>.md`（模板见 `docs/changes/_TEMPLATE.md`）。
2. 规格书与追踪矩阵 CSV 是活文档：直接修改对应条目；新增规则续编号（先查最大编号），不得复用旧编号。
3. 在受影响卡片的「变更历史」中链接该 CR。

### 4.3 数据库
- 常规迁移同步 `backend/src/main/resources/db/gaussdb/`、`backend/src/main/resources/db/h2/` 和 `database/gaussdb/`。本地用 Flyway，高斯用 `GaussDbSchemaMigrator`。实体表 DBA 例外按 [ADR 0001](docs/adr/0001-entity-catalog.md) 与 [DDL 说明](docs/02_高斯数据库DDL说明与变更对照.md) 办理。
- 已交付的 `V*.sql` 不修改，各目录合查最高序号后新增。先查[表索引](docs/index/generated/db.md)，独立交付表查 `database/ddl/`，按实际脚本核对字段。

### 4.4 代码约定
- 后端 JSON 统一返回 `ApiResponse`，文件下载保留二进制契约，业务异常抛 `BizException`；写操作必须经过 `WriteGuardService` 的前置校验。
- 金额计算使用 `BigDecimal`（见 `DecimalUtils`），禁止 `double`。
- 外部系统（组织、菜单权限、接口取数）只能通过 `adapter/` 下的接口访问，Mock 限演示和测试用途，切换数据库不会自动换成真实适配器。
- 当前用户由请求头 `X-User` 传入（演示环境），见 `CurrentUser` / `UserContext`。

### 4.5 文档完成标准
按[总索引](docs/README.md)更新对应条目。新增功能同步需求和设计，接口同步契约，数据库同步 DDL 文档，架构变更记 ADR，重要缺陷记录根因、修复及回归，配置变更同步环境说明。核实实现与业务意图的差异并标注待确认。文档检查纳入每次独立验收。

## 5. 常用命令

每行从仓库根目录独立执行。

```bash
cd backend && mvn spring-boot:run            # 后端（local profile，H2）
cd backend && mvn test                       # 验收测试
cd frontend && npm ci && npm run dev         # 前端 http://127.0.0.1:5173
cd frontend && npm test && npm run build     # 工具测试与打包
cd backend && mvn package                    # 容器前置产物，部署前读 README
python3 tools/index/gen_index.py             # 重新生成索引机械层
python3 tools/index/check_index.py -v        # 校验卡片与代码一致性
git config core.hooksPath .githooks          # 新克隆仓库后启用 pre-commit
```

## 6. 沟通

- 网页操作遵循用户的浏览器规则。默认每次先运行 `ego-browser skill`，使用本机 Ego Lite，连接失败先说明并由用户决定是否切换。
- 与用户交流、文档、注释、提交信息使用中文；代码标识符保持英文。
