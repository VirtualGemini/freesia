<p align="center"><img src="./freesia-web/src/assets/images/common/logo.svg" alt="Freesia" width="116" height="116" /></p>
<h1 align="center" id="top">Freesia</h1>
<p align="center">A lightweight admin system for small teams. Manage access through accounts, roles and menus, and apply data scopes where your business needs them.</p>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

<p align="center">
  <a href="./LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-52a67c" /></a>
  <a href="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/VirtualGemini/freesia/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/VirtualGemini/freesia/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/VirtualGemini/freesia" /></a>
</p>

## Tech stack

| Layer | Technologies |
| --- | --- |
| Frontend | Vue 3.5.22 · TypeScript 5.6.3 · Vite 7.1.7 · Pinia 3.0.3 |
| UI | Element Plus 2.11.4 · Tailwind CSS 4.1.14 |
| Backend | Java 25 · Spring Boot 4.1.2 · Spring Modulith 2.1.1 · Sa-Token 1.46.0 |
| Data access | Spring JDBC 7.0.10 (JdbcClient) · MyBatis-Flex 1.11.8 · Flyway 12.4.0 |
| Database and cache | PostgreSQL 18.4 · Valkey 8.1.6 |
| Build and deployment | Node.js 24 · pnpm 11.8.0 · Maven 3.9.16 · Docker Compose · Nginx (`stable-alpine`) |

## Quick start

With Git and Docker Compose installed, use the included [docker.env](./docker.env) to run Freesia locally:

```sh
git clone https://github.com/VirtualGemini/freesia.git
cd freesia
docker compose --env-file docker.env up -d --build --wait
docker compose --env-file docker.env run --rm --no-deps freesia-admin bootstrap-admin
```

Run the last command only on first installation. Set a password for the `Freesia` administrator account when prompted, then sign in at [http://127.0.0.1:18080](http://127.0.0.1:18080).

- The default Chinese installation names the root organization `系统组织`. For English, set `FREESIA_DB_LANGUAGE=en` in `docker.env` before the first start. The root will be `System Organization`. Keep this setting unchanged for existing databases.
- The sample configuration is for local use only. Do not expose it to the public internet.

## Local development

Use JDK 25, Maven 3.9+, Node.js 24 and pnpm 11. Prepare PostgreSQL 18 (`localhost:15432`, database and user `freesia`) and Valkey (`localhost:16379`) using the [development configuration](./freesia-admin/freesia-server/src/main/resources/application-dev.yml).

**Backend** · From the repository root, run the following. Skip `bootstrap-admin` if an administrator already exists.

```sh
cd freesia-admin
mvn -DskipTests install
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin
mvn -pl freesia-server spring-boot:run
```

**Frontend** · Open another terminal at the repository root.

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

Open [localhost:3000](http://localhost:3000). Vite proxies `/api` to `localhost:8080`.

## Milestones

**Available**

- [x] System management: accounts, roles, organizations, menu and button permissions
- [x] Account security: profiles, security email, password recovery, MFA and recovery codes
- [x] Mail: mailboxes, groups, template editor and delivery records
- [x] Storage: file management, local disk, PostgreSQL, FTP, SFTP and S3-compatible storage
- [x] Audit: sign-in, operation and access logs, plus archiving
- [x] Configuration: access controls, verification settings and log retention
- [x] Personalization: English and Chinese, time zones, light and dark modes, theme colors

**Planned**

- [ ] Recently used devices: sign-in history, device recognition and remote sign-out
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
