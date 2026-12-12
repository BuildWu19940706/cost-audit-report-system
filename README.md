# 天然气管输定价成本监审报表系统

本系统供各单位按监审任务编制天然气管输定价成本资料。管理员发布模板，为任务绑定版本和编报单位。填报人录入、取数、计算并校验，审核人按整表办理，上级按有效资格汇总维度数据。

[文档总索引](docs/README.md) · [术语表](GLOSSARY.md) · [架构与接口](docs/01_系统架构与详细设计方案.md) · [开发者手册](docs/开发者手册.md) · [AI 规则](AGENTS.md) · [验收矩阵](docs/核心功能验证矩阵.md)

## 本地开发

准备 JDK 17、Maven、Node.js 和 npm。后端版本见 [pom.xml](backend/pom.xml)，前端按 [package.json](frontend/package.json) 与 [锁文件](frontend/package-lock.json)。仓库未指定 Node 最低版本，`npm test` 需 Node 能直接运行 TypeScript 测试文件，本次用 23.11.0 验证。以下命令均从仓库根目录开始。

```bash
(cd backend && mvn spring-boot:run)
# 在另一终端运行
(cd frontend && npm ci && npm run dev)
```

访问 <http://127.0.0.1:5173>。Vite 将 `/api` 转到后端 8080。默认 `local` 用 Flyway 初始化 H2 内存库，后端进程退出后本地数据不保留。初次演练可从模板库导入并发布 T1，再到报送设置绑定，最后进入数据编制。T1 路径相对 `backend/`，保留[交接样例](docs/requirements/03_模板与样例/)。

## 测试与打包

```bash
(cd backend && mvn test)
(cd frontend && npm test)
(cd backend && mvn package)
(cd frontend && npm run build)
```

首次构建前需有前端依赖，缺失时按上节执行 `npm ci`。后端测试以本地 H2 为主。前端测试覆盖工具函数，浏览器验收另见[验证矩阵](docs/核心功能验证矩阵.md)。

## 高斯与容器环境

[Compose](docker-compose.yml) 用于隔离演示，两个 Dockerfile 直接复制 `backend/target/report-system-1.0.0.jar` 与 `frontend/dist/`，先完成打包。核对端口、卷、凭据注入和 DBA 前置条件后，才在获准环境执行 `docker compose up -d --build`。前端 <http://127.0.0.1:15173>，后端宿主端口 18080，数据库宿主端口 15432。Nginx 在容器网内代理至 `backend:8080`。

- [公共配置](backend/src/main/resources/application.yml) 默认后端 8080、上传请求上限 50 MB。模板导入与标准回导另有 20 MB 检查。
- [本地配置](backend/src/main/resources/application-local.yml) 开启演示身份回退和用户列表。客户端用 `X-User` 切换身份，仅供演示。
- [高斯配置](backend/src/main/resources/application-gaussdb.yml) 使用 PostgreSQL JDBC 驱动，读取 `DB_HOST`、`DB_PORT`、`DB_NAME`、`DB_USER` 等环境设置。连接信息通过获准渠道注入，禁止写入文档。启用 `gaussdb` 会运行迁移和目录同步，不能拿实际数据库做启动探测。
- `REPORT_T1_TEMPLATE_PATH` 指向 T1 文件，`REPORT_ENTITY_CATALOG_PATH` 可指定外部实体目录。Compose 挂载交接样例并单独开启用户列表。高斯自动迁移不含 V16，按 [DDL 说明](docs/02_高斯数据库DDL说明与变更对照.md) 核对调整凭证表与目录同步状态。
- 现有配置有演示连接默认值，组织、菜单和取数仍使用 Mock。真实环境的身份、适配器和凭据管理须单独确认，禁止直接沿用演示配置。

## 内置演示账号（右上角一键切换）

| 账号 | 姓名 | 所属单位 | 角色与用途 |
|---|---|---|---|
| `admin` | 总部系统管理员 | 国家管网集团总部 | 模板设计/发布、任务与版本、报送设置、总部汇总、上级代填下级、单表重开 |
| `hq_reviewer` | 总部复核专员 | 国家管网集团总部 | 总部复核（满足三岗互斥） |
| `east_filler` | 华东填报审核员 | 华东管道分公司 | 华东填报/取数/提报/初审/代填南京与苏州作业区 |
| `east_reviewer` | 华东复核专员 | 华东管道分公司 | 华东管理/法人复核（管理复核通过可取得资格） |
| `north_filler` | 华北填报审核员 | 华北管道分公司 | 华北填报/提报/初审 |
| `north_reviewer` | 华北复核专员 | 华北管道分公司 | 华北管理/法人复核 |
