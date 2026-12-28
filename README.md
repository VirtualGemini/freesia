<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">A lightweight admin template crafted with elegance.</p>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

<p align="center">Freesia includes account and role management with permissions for individual menus and actions. Business modules can opt into organization-based data access.</p>

## Architecture

### Frontend: SPA + component-based UI + centralized state

The Vue application builds routes from menus authorized by the backend and loads pages on demand. Components encapsulate reusable UI, while composables share interaction logic. Pinia manages sessions, menus and user preferences. Components own their local state.

### Backend: Modular monolith + package by feature

Spring Modulith defines six modules that deploy as one application: identity and access management, files, notifications, audit, branding and dashboard. Each module groups code by feature and exposes explicit interfaces to other modules. Architecture tests check for boundary violations and dependency cycles.

| Design | How Freesia applies it |
| --- | --- |
| Single-database read/write separation (selective CQRS) | Features such as account management use distinct read and write models. Queries map results directly with `JdbcClient`. Services validate writes and persist them primarily through MyBatis-Flex. Both paths share a data source and transaction manager. |
| PostgreSQL first | Transactions and queries use the same database. Log lists use composite indexes and cursors for sequential paging while retaining direct page jumps and exact counts. |
| Local caching and shared state | Features can opt into Caffeine for local caching. Valkey shares sessions and security state across instances and is not an automatic second-level cache. |
| Ports and adapters | The audit module defines the archive storage interface. The file module implements it so that switching storage providers does not change the archiving logic. |

## Tech stack

### Languages and frameworks

| Category | Technologies and versions |
| --- | --- |
| Languages | TypeScript 5.9.3 · Java 25 |
| Frontend | Vue 3.5.22 |
| CSS | Tailwind CSS 4.3.5 |
| Backend | Spring Boot 4.2.1 · Spring Web MVC 7.1.1 |
| Modularity | Spring Modulith 2.2.0 |
| Persistence framework | MyBatis-Flex 1.11.8 |

### Frontend components and libraries

| Category | Technologies and versions |
| --- | --- |
| UI components | Element Plus 2.11.4 |
| Icons | Remix Icon 4.8.0 · Iconify for Vue 5.0.0 · Element Plus Icons Vue 2.3.2 |
| Routing and progress | Vue Router 4.5.1 · NProgress 0.2.0 |
| State and persistence | Pinia 3.0.3 · pinia-plugin-persistedstate 4.5.0 |
| HTTP client | Axios 1.12.2 |
| Internationalization | Vue I18n 11.5.3 |
| Composables and events | VueUse 13.9.0 · mitt 3.0.1 |
| Email templates and drag-and-drop | `@vue-email/components` 0.0.21 · vue-draggable-plus 0.6.0 |
| Rich text and syntax highlighting | wangEditor 5.1.23 · highlight.js 11.11.1 |
| Charts and QR codes | Apache ECharts 6.0.0 · qrcode.vue 3.6.0 |
| Image cropping and video playback | vue-img-cutter 3.0.7 · xgplayer 3.0.23 |
| Spreadsheets and downloads | SheetJS (xlsx) 0.18.5 · FileSaver.js 2.0.5 |

### Backend libraries and infrastructure

| Category | Technologies and versions |
| --- | --- |
| Web container | Apache Tomcat 11.0.30 |
| API documentation | springdoc-openapi 3.3.1 · Swagger UI 5.36.0 |
| Serialization and validation | Jackson 3.1.9 · Hibernate Validator 9.1.6.Final |
| Authentication and authorization | Sa-Token 1.46.0 |
| Session storage | Valkey 8.1.6 |
| Password hashing | Argon2id · Spring Security Crypto 7.2.1 · Bouncy Castle 1.87 |
| Database | PostgreSQL 18.4 |
| Database access | Spring JDBC 7.1.1 · pgJDBC 42.7.15 · HikariCP 7.1.0 |
| Database migrations | Flyway 12.11.0 |
| Local cache | Caffeine 3.3.1 |
| Email delivery | Jakarta Mail API 2.1.5 · Eclipse Angus SMTP 2.0.5 |
| Email HTML parsing | jsoup 1.24.1 |
| File transfer | Apache Commons Net 3.13.0 (FTP) · JSch 2.28.0 (SFTP) |
| Object storage | AWS SDK for Java 2.60.4 (S3) |
| IP geolocation | ip2region 3.3.7 |
| Logging and metrics | Logback 1.6.8 · Micrometer 1.18.1 |

### Build, testing and deployment

| Category | Technologies and versions |
| --- | --- |
| Frontend runtime and package manager | Node.js 26.15.1 · pnpm 11.29.1 |
| Frontend build and type checking | Vite 7.3.8 · Sass 1.93.2 · vue-tsc 3.4.4 |
| Backend build | Maven 3.9.16 |
| Linting and formatting | ESLint 10.17.0 · Stylelint 16.24.0 · Prettier 3.6.2 |
| Frontend testing | node:test · jsdom 26.1.0 · Playwright 1.66.1 |
| Backend testing | JUnit Jupiter 6.1.3 · Testcontainers 2.0.5 |
| Deployment and CI | Docker Compose · Nginx · GitHub Actions |

## Quick start

With Git and Docker Compose installed, use the included [docker.env](./docker.env) to run Freesia locally:

```sh
git clone https://github.com/VirtualGemini/freesia.git
cd freesia
docker compose --env-file docker.env up -d --build --wait
docker compose --env-file docker.env run --rm --no-deps freesia-admin bootstrap-admin
```

Run the last command only on first installation. Set a password for the `Freesia` administrator account when prompted, then sign in at [http://127.0.0.1:18080](http://127.0.0.1:18080).

- New databases use Chinese by default. For English, set `FREESIA_DB_LANGUAGE=en` in `docker.env` before the first start. Keep this setting unchanged for existing databases.
- To free memory without deleting data, run `docker compose --env-file docker.env stop`. Resume with `docker compose --env-file docker.env start --wait`. After source or configuration changes, rerun `up -d --build --wait` instead.
- The sample configuration is for local use only. Do not expose it to the public internet.

## Local development

Use JDK 25, Maven 3.9+, Node.js 26.15.1 and pnpm 11.29.1. Prepare PostgreSQL 18 (`localhost:15432`, database and user `freesia`) and Valkey (`localhost:16379`) using the [development configuration](./freesia-admin/freesia-server/src/main/resources/application-dev.yml).

**[Backend](./freesia-admin/)** · From the repository root, run the following. Skip `bootstrap-admin` if an administrator already exists.

```sh
cd freesia-admin
mvn -DskipTests install
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin
mvn -pl freesia-server spring-boot:run
```

**[Frontend](./freesia-web/)** · Open another terminal at the repository root.

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

Open [localhost:3000](http://localhost:3000). Vite proxies `/api` to `localhost:8080`.

Open [Swagger UI](http://localhost:8080/swagger-ui.html) for the local API docs. Run `make check` from the repository root for the full check suite. Backend integration tests require Docker.

## Milestones

**Available**

- [x] System management: accounts, roles, organizations, menu and button permissions
- [x] Account security: profiles, security email, password recovery, MFA and recovery codes
- [x] Mail: mailboxes, groups, template editor and delivery records
- [x] Storage: file management, local disk, PostgreSQL, FTP, SFTP and S3-compatible storage
- [x] Audit: sign-in, operation and access logs, plus archiving
- [x] Configuration: access controls, verification settings and log retention
- [x] Branding: product name, logo and sign-in page appearance
- [x] Personalization: English and Chinese, time zones, light and dark modes, theme colors
- [x] Recently used devices: sign-in history, device recognition and remote sign-out

**Planned**

- [ ] Chat: one-to-one messaging
- [ ] Agent management: model providers, agent configuration and version releases
- [ ] Agent tools and knowledge bases: tool permissions, knowledge sources and access scopes
- [ ] Agent activity: sessions, invocation traces and usage reports
- [ ] Inbox: announcements, targeted delivery and read receipts
- [ ] Platform monitoring: service health, metrics and alerts
- [ ] Multi-tenancy: tenant management, membership and data isolation

## Documentation

[Frontend development](./freesia-web/README.md) · [Development guide](./docs/specs/DEVELOPMENT_SPEC.md) · [Contributing](./CONTRIBUTING.md) · [Commits](./docs/specs/COMMIT_SPEC.md) · [Pull requests](./docs/specs/PR_SPEC.md)

## License

Released under the [MIT License](./LICENSE). Retain the copyright and license notices for the [backend](./freesia-admin/LICENSE) and [frontend](./freesia-web/LICENSE) when redistributing.
