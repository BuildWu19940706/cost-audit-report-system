# AGENTS.md — 天然气管输定价成本监审报表系统

> 本文件是所有 AI 编码助手（Antigravity / Codex / Claude Code / Gemini / CodeBuddy）的唯一入口。
> 只放硬规则与路由表；功能细节在 `docs/index/features/` 的功能卡片里。人类开发者请从 [开发者手册](docs/开发者手册.md) 开始。

## 1. 项目速览

- 后端：Java 17 + Spring Boot 3.3 + Flyway + Apache POI，JDBC 直写 SQL（无 ORM）。`backend/`
- 前端：Vue 3 + TypeScript + Element Plus + Pinia + Vite，axios 实例 `frontend/src/api/client.ts`（baseURL `/api/v1`）。`frontend/`
- 数据库：openGauss / GaussDB；本地默认 `local` profile 使用 H2 零依赖启动。
- 需求口径：`docs/requirements/01_当前需求/报表系统需求规格说明书_2026-12-05.md`（最高优先）。
- 规则编号：`docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv`（AT/M/C/F/A/R/H/T/S/E/DQ/V/G；Q 为待确认事项）。

## 2. 定位流程（改需求前必读，禁止一上来全量读代码）

1. 用下方「路由表」按关键词找到功能卡片 `docs/index/features/<id>.md`，先读卡片。
2. 需要更多细节时，按顺序查机械层（脚本生成，始终与代码一致）：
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
| org-transfer | 组织划转 | 划转、组织调整、org-transfers |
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
1. 运行 `python3 tools/index/gen_index.py` 重新生成机械层（pre-commit 也会自动执行）。
2. 更新受影响的功能卡片：行为、规则、易错点、关联文件、核心符号有变化就改；新增文件要登记到卡片 `files`。
3. 新增关键方法时，在方法上方加锚点注释：`// @feature <卡片id> @rule AT17`（Vue 模板中用 `<!-- @feature ... -->`）。
4. 运行 `python3 tools/index/check_index.py`，错误必须清零；警告逐条判断。
5. `docs/index/generated/` 下文件禁止手改。

### 4.2 需求变更必须留档
1. 每次需求调整新建 `docs/changes/CR-<三位序号>-<简述>.md`（模板见 `docs/changes/_TEMPLATE.md`）。
2. 规格书与追踪矩阵 CSV 是活文档：直接修改对应条目；新增规则续编号（如 AT68），不得复用旧编号。
3. 在受影响卡片的「变更历史」中链接该 CR。

### 4.3 数据库
- 迁移脚本有三份镜像，必须同步修改：`backend/src/main/resources/db/gaussdb/`、`backend/src/main/resources/db/h2/`、`database/gaussdb/`（前两者 Flyway 加载，后者用于部署交付）。
- 已交付的 `V*.sql` 不修改，变更一律新增更高版本号脚本。
- 表结构以 `docs/index/generated/db.md` 为准，不要凭记忆写字段名。

### 4.4 代码约定
- 后端统一返回 `ApiResponse`，业务异常抛 `BizException`；写操作必须经过 `WriteGuardService` 的前置校验。
- 金额计算使用 `BigDecimal`（见 `DecimalUtils`），禁止 `double`。
- 外部系统（组织、菜单权限、接口取数）只能通过 `adapter/` 下的接口访问，Mock 实现仅用于本地。
- 当前用户由请求头 `X-User` 传入（演示环境），见 `CurrentUser` / `UserContext`。

## 5. 常用命令

```bash
cd backend && mvn spring-boot:run            # 后端（local profile，H2）
cd backend && mvn test                       # 验收测试
cd frontend && npm install && npm run dev    # 前端 http://127.0.0.1:5173
docker compose up -d --build                 # openGauss + 后端 + 前端
python3 tools/index/gen_index.py             # 重新生成索引机械层
python3 tools/index/check_index.py -v        # 校验卡片与代码一致性
git config core.hooksPath .githooks          # 新克隆仓库后启用 pre-commit
```

## 6. 沟通

- 与用户交流、文档、注释、提交信息使用中文；代码标识符保持英文。
