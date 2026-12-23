<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">面向小型团队的轻量级管理系统。用一套账号、角色和菜单管理访问权限，按需接入业务数据权限。</p>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

## 技术栈

| 层级 | 技术 |
| --- | --- |
| 前端 | Vue 3 · TypeScript · Vite · Element Plus · Pinia · Tailwind CSS |
| 后端 | Java 25 · Spring Boot 4 · Spring Modulith · JdbcClient · MyBatis-Flex |
| 数据与部署 | PostgreSQL 18 · Flyway · Valkey · Docker Compose · Nginx |

## 快速开始

**生产部署示例** · 准备 Docker Compose 和一个 HTTPS 入口。先通过部署环境导出独立的 `FREESIA_DB_PASSWORD` 和 `FREESIA_REDIS_PASSWORD`，不要把口令写入仓库。

```sh
git clone https://github.com/VirtualGemini/freesia.git
cd freesia

: "${FREESIA_DB_PASSWORD:?Set FREESIA_DB_PASSWORD}"
: "${FREESIA_REDIS_PASSWORD:?Set FREESIA_REDIS_PASSWORD}"
docker compose --env-file docker.prod.env config --quiet
docker compose --env-file docker.prod.env up -d --build --wait
docker compose --env-file docker.prod.env run --rm --no-deps freesia-admin bootstrap-admin
```

将 HTTPS 入口反向代理到 `127.0.0.1:18081`。最后一步仅首次安装执行，按提示为默认管理员账号 `Freesia` 设置登录密码，不提供通用密码。

- **语言**：空库默认中文。需要英文时，在首次启动前导出 `FREESIA_DB_LANGUAGE=en`，后续保持一致。已有库不能通过切换语言或重跑初始化脚本升级。
- **初始数据**：根组织「系统组织」（英文安装为 `System Organization`）、一个超级管理员角色、一个默认邮箱分组、18 个中英文邮件模版。默认写入私有本地目录，也可使用数据库存储。
- **可选服务**：FTP、SFTP、S3 示例默认停用。使用远程存储、SMTP 或 TOTP 前，按[部署配置](./docker-compose.yml)分别提供对应密钥。

## 本地开发

准备 JDK 25、Maven 3.9+、Node.js 24 和 pnpm 11。按[开发配置](./freesia-admin/freesia-server/src/main/resources/application-dev.yml)准备 PostgreSQL 18（`localhost:15432`，数据库与用户均为 `freesia`）和 Valkey（`localhost:16379`）。

**后端** · 在仓库根目录执行。已有管理员时跳过 `bootstrap-admin`。

```sh
cd freesia-admin
mvn -DskipTests install
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin
mvn -pl freesia-server spring-boot:run
```

**前端** · 在仓库根目录另开终端。

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

打开 [localhost:3000](http://localhost:3000)，Vite 将 `/api` 转发至 `localhost:8080`。

## 里程碑

**已完成**

- [x] 系统管理：账号、角色、组织架构、菜单与按钮权限
- [x] 账号安全：个人资料、安全邮箱、密码找回、二次验证与恢复码
- [x] 邮箱管理：邮箱配置、邮箱分组、邮件模版编辑器与发送记录
- [x] 存储管理：文件管理、本地与数据库存储、FTP、SFTP、S3 兼容存储
- [x] 日志管理：登录日志、操作日志、访问日志与归档
- [x] 配置管理：访问控制、验证设置与日志保留策略
- [x] 个性化：中英文切换、时区、日夜模式与主题色

**计划中**

- [ ] 最近使用的设备：登录记录、设备识别与远程退出
- [ ] 聊天：单聊、群聊、未读提醒与消息搜索
- [ ] 聊天管理：群组、成员权限、禁言与消息举报处理
- [ ] Agent 管理：模型接入、智能体配置与版本发布
- [ ] Agent 工具与知识库：工具授权、知识源与访问范围
- [ ] Agent 运行记录：会话、调用追踪与用量统计
- [ ] 站内信：通知发布、定向投递与已读状态
- [ ] 平台监控：服务健康、运行指标与告警
- [ ] 品牌维护：系统名称、标志与登录页外观
- [ ] 多租户：租户管理、成员归属与数据隔离

## 文档

[前端开发](./freesia-web/README.zh-CN.md) · [开发规范](./specs/DEVELOPMENT_SPEC.zh-CN.md) · [贡献指南](./CONTRIBUTING.zh-CN.md) · [提交规范](./specs/COMMIT_SPEC.zh-CN.md) · [PR 流程](./specs/PR_SPEC.zh-CN.md)

## 许可证

采用 [MIT 许可证](./LICENSE)。分发时请保留[后端](./freesia-admin/LICENSE)和[前端](./freesia-web/LICENSE)的版权及许可声明。
