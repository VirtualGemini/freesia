<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">一个轻量且优雅的管理后台模版。</p>
<p align="center"><a href="./README.md">English</a> | 简体中文</p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

<p align="center">Freesia 提供开箱即用的账号、角色、菜单和按钮权限管理，业务模块可按需接入基于组织的数据权限。</p>

## 架构设计

### 前端：SPA + 组件化 + 集中式状态管理

Vue 根据后端授权的菜单构建动态路由，按需加载页面。组件复用界面，组合式函数复用交互逻辑。Pinia 管理会话、菜单和用户偏好，页面内部状态由组件自行维护。

### 后端：模块化单体（Modular Monolith）+ 按业务能力分包（Package by Feature）

Spring Modulith 将身份与访问管理、文件、通知、审计、品牌和工作台划分为六个模块，作为一个应用部署。模块内按业务能力组织代码，模块间通过公开接口协作。架构测试检查越界访问和循环依赖。

| 设计 | 在 Freesia 中的应用 |
| --- | --- |
| 单库读写分工（局部 CQRS） | 账号管理等场景分别定义查询结果和写入模型。查询用 `JdbcClient` 直接映射结果，写入由业务服务校验，主要通过 MyBatis-Flex 持久化。两者共享数据源和事务管理器。 |
| PostgreSQL 优先 | 事务与查询使用同一数据库。日志列表用复合索引和游标支持连续翻页，保留按页码跳转和精确总数。 |
| 本地缓存与共享状态分离 | 业务按需接入 Caffeine 本地缓存。Valkey 存储跨实例共享的会话和安全状态，不自动充当二级缓存。 |
| 端口与适配器 | 审计模块定义归档存储接口，文件模块负责对接具体存储。更换存储方式无需修改归档逻辑。 |

## 技术栈

### 语言与框架

| 类别 | 技术与版本 |
| --- | --- |
| 开发语言 | TypeScript 5.9.3 · Java 25 |
| 前端框架 | Vue 3.5.22 |
| 样式框架 | Tailwind CSS 4.3.5 |
| 后端框架 | Spring Boot 4.2.1 · Spring Web MVC 7.1.1 |
| 模块化 | Spring Modulith 2.2.0 |
| 持久层框架 | MyBatis-Flex 1.11.8 |

### 前端组件与工具库

| 类别 | 技术与版本 |
| --- | --- |
| UI 组件 | Element Plus 2.11.4 |
| 图标 | Remix Icon 4.8.0 · Iconify for Vue 5.0.0 · Element Plus Icons Vue 2.3.2 |
| 路由与进度条 | Vue Router 4.5.1 · NProgress 0.2.0 |
| 状态管理与持久化 | Pinia 3.0.3 · pinia-plugin-persistedstate 4.5.0 |
| HTTP 请求 | Axios 1.12.2 |
| 国际化 | Vue I18n 11.5.3 |
| 组合式工具与事件 | VueUse 13.9.0 · mitt 3.0.1 |
| 邮件模板与拖拽 | `@vue-email/components` 0.0.21 · vue-draggable-plus 0.6.0 |
| 富文本与代码高亮 | wangEditor 5.1.23 · highlight.js 11.11.1 |
| 图表与二维码 | Apache ECharts 6.0.0 · qrcode.vue 3.6.0 |
| 图片裁剪与视频播放 | vue-img-cutter 3.0.7 · xgplayer 3.0.23 |
| 表格导入导出与下载 | SheetJS (xlsx) 0.18.5 · FileSaver.js 2.0.5 |

### 后端库与基础设施

| 类别 | 技术与版本 |
| --- | --- |
| Web 容器 | Apache Tomcat 11.0.30 |
| 接口文档 | springdoc-openapi 3.3.1 · Swagger UI 5.36.0 |
| 序列化与参数校验 | Jackson 3.1.9 · Hibernate Validator 9.1.6.Final |
| 认证与授权 | Sa-Token 1.46.0 |
| 会话存储 | Valkey 8.1.6 |
| 密码哈希 | Argon2id · Spring Security Crypto 7.2.1 · Bouncy Castle 1.87 |
| 数据库 | PostgreSQL 18.4 |
| 数据库访问 | Spring JDBC 7.1.1 · pgJDBC 42.7.15 · HikariCP 7.1.0 |
| 数据库迁移 | Flyway 12.11.0 |
| 本地缓存 | Caffeine 3.3.1 |
| 邮件发送 | Jakarta Mail API 2.1.5 · Eclipse Angus SMTP 2.0.5 |
| 邮件 HTML 解析 | jsoup 1.24.1 |
| 文件传输 | Apache Commons Net 3.13.0 (FTP) · JSch 2.28.0 (SFTP) |
| 对象存储 | AWS SDK for Java 2.60.4 (S3) |
| IP 地理位置 | ip2region 3.3.7 |
| 日志与指标 | Logback 1.6.8 · Micrometer 1.18.1 |

### 构建、测试与部署

| 类别 | 技术与版本 |
| --- | --- |
| 前端运行环境与包管理 | Node.js 26.15.1 · pnpm 11.29.1 |
| 前端构建与类型检查 | Vite 7.3.8 · Sass 1.93.2 · vue-tsc 3.4.4 |
| 后端构建 | Maven 3.9.16 |
| 代码检查与格式化 | ESLint 10.17.0 · Stylelint 16.24.0 · Prettier 3.6.2 |
| 前端测试 | node:test · jsdom 26.1.0 · Playwright 1.66.1 |
| 后端测试 | JUnit Jupiter 6.1.3 · Testcontainers 2.0.5 |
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
- [x] 品牌维护：系统名称、标志与登录页外观
- [x] 个性化：中英文切换、时区、日夜模式与主题色
- [x] 最近使用的设备：登录记录、设备识别与远程退出

**计划中**

- [ ] 聊天：单聊
- [ ] Agent 管理：模型接入、智能体配置与版本发布
- [ ] Agent 工具与知识库：工具授权、知识源与访问范围
- [ ] Agent 运行记录：会话、调用追踪与用量统计
- [ ] 站内信：通知发布、定向投递与已读状态
- [ ] 平台监控：服务健康、运行指标与告警
- [ ] 多租户：租户管理、成员归属与数据隔离

## 文档

[前端开发](./freesia-web/README.zh-CN.md) · [开发规范](./docs/specs/DEVELOPMENT_SPEC.zh-CN.md) · [贡献指南](./CONTRIBUTING.zh-CN.md) · [提交规范](./docs/specs/COMMIT_SPEC.zh-CN.md) · [PR 流程](./docs/specs/PR_SPEC.zh-CN.md)

## 许可证

采用 [MIT 许可证](./LICENSE)。分发时请保留[后端](./freesia-admin/LICENSE)和[前端](./freesia-web/LICENSE)的版权及许可声明。
