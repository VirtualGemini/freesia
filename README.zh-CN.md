<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">一个轻量且优雅的管理后台模版。</p>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

Freesia 采用 Vue 3 前端和 Spring Boot 模块化单体后端。账号、角色、菜单和按钮权限开箱即用，业务模块可按需接入组织数据权限。

<p align="center">[技术栈](#技术栈) · [快速开始](#快速开始) · [本地开发](#本地开发) · [里程碑](#里程碑) · [文档](#文档) · [许可证](#许可证)</p>

## 技术栈

| 类别 | 技术与版本 |
| --- | --- |
| 前端基础 | Vue 3.5.22 · TypeScript 5.9.3 |
| 前端路由与状态 | Vue Router 4.5.1 · Pinia 3.0.3 |
| 后端框架 | Java 25 · Spring Boot 4.2.1 · Spring Modulith 2.2.0 |
| Web 层 | Spring Web MVC 7.1.1 |
| 认证与安全 | Sa-Token 1.46.0 · Spring Security Crypto 7.2.1 · Argon2id |
| 数据访问 | Spring JDBC 7.1.1 · MyBatis-Flex 1.11.8 |
| 数据库迁移 | Flyway 12.11.0 |
| 数据库与缓存 | PostgreSQL 18.4 · Valkey 8.1.6 · Caffeine 3.3.1 |
| 邮件服务 | Jakarta Mail API 2.1.5 |
| 文件与网络存储 | Commons Net 3.13.0 · JSch 2.28.0 · AWS SDK 2.60.4 |
| IP 地理位置 | ip2region 3.3.7 |
| 构建与测试 | Node.js 26.15.1 · pnpm 11.29.1 · Vite 7.3.8 · Maven 3.9.16 · JUnit Jupiter 6.1.3 · Testcontainers 2.0.5 · Playwright 1.66.1 |
| 部署与持续集成 | Docker Compose · Nginx · GitHub Actions |

## 快速开始

安装 Git 和 Docker Compose 后，使用仓库自带的 [docker.env](./docker.env) 在本机启动：

```sh
git clone https://github.com/VirtualGemini/freesia.git
cd freesia
docker compose --env-file docker.env up -d --build --wait
docker compose --env-file docker.env run --rm --no-deps freesia-admin bootstrap-admin
```

最后一条命令只需在首次安装时执行。按提示为管理员账号 `Freesia` 设置密码，然后打开 [http://127.0.0.1:18080](http://127.0.0.1:18080) 登录。

- 默认初始化中文数据。如需英文数据，在首次启动前将 `docker.env` 中的 `FREESIA_DB_LANGUAGE` 改为 `en`。已有数据库请保持原设置。
- 暂停使用时，执行 `docker compose --env-file docker.env stop` 释放内存并保留数据，执行 `docker compose --env-file docker.env start --wait` 恢复。更新代码或配置后，请改用上面的 `up -d --build --wait` 命令。
- 示例配置仅供本机体验，不要直接暴露到公网。

## 本地开发

准备 JDK 25、Maven 3.9+、Node.js 26.15.1 和 pnpm 11.29.1。按[开发配置](./freesia-admin/freesia-server/src/main/resources/application-dev.yml)准备 PostgreSQL 18（`localhost:15432`，数据库与用户均为 `freesia`）和 Valkey（`localhost:16379`）。

**[后端](./freesia-admin/)** · 在仓库根目录执行。已有管理员时跳过 `bootstrap-admin`。

```sh
cd freesia-admin
mvn -DskipTests install
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin
mvn -pl freesia-server spring-boot:run
```

**[前端](./freesia-web/)** · 在仓库根目录另开终端。

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

打开 [localhost:3000](http://localhost:3000)，Vite 将 `/api` 转发至 `localhost:8080`。

本地接口文档见 [Swagger UI](http://localhost:8080/swagger-ui.html)。在仓库根目录执行 `make check` 运行完整检查，后端集成测试需要 Docker。

## 里程碑

**已完成**

- [x] 系统管理：账号、角色、组织架构、菜单与按钮权限
- [x] 账号安全：个人资料、安全邮箱、密码找回、二次验证与恢复码
- [x] 邮箱管理：邮箱配置、邮箱分组、邮件模版编辑器与发送记录
- [x] 存储管理：文件管理、本地与数据库存储、FTP、SFTP、S3 兼容存储
- [x] 日志管理：登录日志、操作日志、访问日志与归档
- [x] 配置管理：访问控制、验证设置与日志保留策略
- [x] 个性化：中英文切换、时区、日夜模式与主题色
- [x] 最近使用的设备：登录记录、设备识别与远程退出

**计划中**

- [ ] 聊天：单聊
- [ ] Agent 管理：模型接入、智能体配置与版本发布
- [ ] Agent 工具与知识库：工具授权、知识源与访问范围
- [ ] Agent 运行记录：会话、调用追踪与用量统计
- [ ] 站内信：通知发布、定向投递与已读状态
- [ ] 平台监控：服务健康、运行指标与告警
- [ ] 品牌维护：系统名称、标志与登录页外观
- [ ] 多租户：租户管理、成员归属与数据隔离

## 文档

[前端开发](./freesia-web/README.zh-CN.md) · [开发规范](./docs/specs/DEVELOPMENT_SPEC.zh-CN.md) · [贡献指南](./CONTRIBUTING.zh-CN.md) · [提交规范](./docs/specs/COMMIT_SPEC.zh-CN.md) · [PR 流程](./docs/specs/PR_SPEC.zh-CN.md)

## 许可证

采用 [MIT 许可证](./LICENSE)。分发时请保留[后端](./freesia-admin/LICENSE)和[前端](./freesia-web/LICENSE)的版权及许可声明。
