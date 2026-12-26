<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">A lightweight admin template crafted with elegance.</p>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

Freesia pairs a Vue 3 frontend with a modular Spring Boot backend. Manage accounts and roles, and control access to individual menus and actions. Business modules can opt into organization-based data access.

<p align="center">[Tech stack](#tech-stack) · [Quick start](#quick-start) · [Local development](#local-development) · [Milestones](#milestones) · [Documentation](#documentation) · [License](#license)</p>

## Tech stack

| Category | Technologies and versions |
| --- | --- |
| Frontend foundation | Vue 3.5.22 · TypeScript 5.9.3 |
| Frontend routing and state | Vue Router 4.5.1 · Pinia 3.0.3 |
| Backend framework | Java 25 · Spring Boot 4.2.1 · Spring Modulith 2.2.0 |
| Web layer | Spring Web MVC 7.1.1 |
| Authentication and security | Sa-Token 1.46.0 · Spring Security Crypto 7.2.1 · Argon2id |
| Data access | Spring JDBC 7.1.1 · MyBatis-Flex 1.11.8 |
| Database migrations | Flyway 12.11.0 |
| Database and caching | PostgreSQL 18.4 · Valkey 8.1.6 · Caffeine 3.3.1 |
| Email services | Jakarta Mail API 2.1.5 |
| File and network storage | Commons Net 3.13.0 · JSch 2.28.0 · AWS SDK 2.60.4 |
| IP geolocation | ip2region 3.3.7 |
| Build and testing | Node.js 26.15.1 · pnpm 11.29.1 · Vite 7.3.8 · Maven 3.9.16 · JUnit Jupiter 6.1.3 · Testcontainers 2.0.5 · Playwright 1.66.1 |
| Deployment and continuous integration | Docker Compose · Nginx · GitHub Actions |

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
- [x] Personalization: English and Chinese, time zones, light and dark modes, theme colors
- [x] Recently used devices: sign-in history, device recognition and remote sign-out

**Planned**

- [ ] Chat: one-to-one messaging
- [ ] Agent management: model providers, agent configuration and version releases
- [ ] Agent tools and knowledge bases: tool permissions, knowledge sources and access scopes
- [ ] Agent activity: sessions, invocation traces and usage reports
- [ ] Inbox: announcements, targeted delivery and read receipts
- [ ] Platform monitoring: service health, metrics and alerts
- [ ] Branding: product name, logo and sign-in page appearance
- [ ] Multi-tenancy: tenant management, membership and data isolation

## Documentation

[Frontend development](./freesia-web/README.md) · [Development guide](./docs/specs/DEVELOPMENT_SPEC.md) · [Contributing](./CONTRIBUTING.md) · [Commits](./docs/specs/COMMIT_SPEC.md) · [Pull requests](./docs/specs/PR_SPEC.md)

## License

Released under the [MIT License](./LICENSE). Retain the copyright and license notices for the [backend](./freesia-admin/LICENSE) and [frontend](./freesia-web/LICENSE) when redistributing.
