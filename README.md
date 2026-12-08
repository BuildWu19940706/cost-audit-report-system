# 天然气管输定价成本监审报表系统

基于 2026-12-05 最新需求规格书与评审确认规则设计实现的全栈成本监审报表系统。

- **数据库**：高斯数据库（openGauss / GaussDB），内附四段式生产级 DDL（[database/gaussdb/](database/gaussdb/)），本地无数据库容器时支持 `local` profile 零依赖启动。
- **后端**：Java 17 + Spring Boot 3.3 + Flyway + Apache POI（[backend/](backend/)）
- **前端**：Vue 3 + TypeScript + Element Plus + Pinia + Vite（[frontend/](frontend/)）
- **设计文档**：
  - [系统架构与详细设计方案](docs/01_系统架构与详细设计方案.md)
  - [高斯数据库 DDL 说明与变更对照](docs/02_高斯数据库DDL说明与变更对照.md)
- **维护入口**：
  - 开发者：[开发者手册](docs/开发者手册.md)（文档地图、索引体系、常见改动配方）
  - AI 编码助手：[AGENTS.md](AGENTS.md)
  - 需求与交接资料：[docs/requirements/](docs/requirements/)
  - 新克隆仓库后执行 `git config core.hooksPath .githooks` 启用索引自动校验

## 快速启动

### 方式一：Docker Compose 一键拉起（openGauss + Spring Boot + Vue 3）
```bash
docker compose up -d --build
```
访问地址：<http://127.0.0.1:5173>

### 方式二：本地开发与测试（零外部依赖秒启动）
1. **启动后端（默认 `local` profile，自动加载迁移脚本与种子数据）**：
   ```bash
   cd backend
   mvn spring-boot:run
   ```
   若连接已部署的高斯数据库（openGauss / GaussDB）：
   ```bash
   DB_HOST=127.0.0.1 DB_PORT=5432 DB_NAME=report_system DB_USER=gaussdb DB_PASSWORD=你的密码 \
   mvn spring-boot:run -Dspring-boot.run.profiles=gaussdb
   ```
2. **运行端到端核心验收测试（覆盖 AT01～AT67）**：
   ```bash
   cd backend
   mvn test
   ```
3. **启动前端**：
   ```bash
   cd frontend
   npm install
   npm run dev
   ```
   访问 <http://127.0.0.1:5173>。

## 内置演示账号（右上角一键切换）

| 账号 | 姓名 | 所属单位 | 角色与用途 |
|---|---|---|---|
| `admin` | 总部系统管理员 | 国家管网集团总部 | 模板设计/发布、任务与版本、报送设置、总部汇总、上级代填下级、单表重开 |
| `hq_reviewer` | 总部复核专员 | 国家管网集团总部 | 总部复核（满足三岗互斥） |
| `east_filler` | 华东填报审核员 | 华东管道分公司 | 华东填报/取数/提报/初审/代填南京与苏州作业区 |
| `east_reviewer` | 华东复核专员 | 华东管道分公司 | 华东管理/法人复核（授予取数资格） |
| `north_filler` | 华北填报审核员 | 华北管道分公司 | 华北填报/提报/初审 |
| `north_reviewer` | 华北复核专员 | 华北管道分公司 | 华北管理/法人复核 |
