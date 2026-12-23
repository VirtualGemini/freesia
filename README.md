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
| Frontend | Vue 3 · TypeScript · Vite · Element Plus · Pinia · Tailwind CSS |
| Backend | Java 25 · Spring Boot 4 · Spring Modulith · JdbcClient · MyBatis-Flex |
| Data and deployment | PostgreSQL 18 · Flyway · Valkey · Docker Compose · Nginx |

## Quick start

**Production deployment** · Prepare Docker Compose and an HTTPS reverse proxy. Export separate `FREESIA_DB_PASSWORD` and `FREESIA_REDIS_PASSWORD` secrets in the deployment environment. Keep them out of the repository.

```sh
git clone https://github.com/VirtualGemini/freesia.git
cd freesia

: "${FREESIA_DB_PASSWORD:?Set FREESIA_DB_PASSWORD}"
: "${FREESIA_REDIS_PASSWORD:?Set FREESIA_REDIS_PASSWORD}"
docker compose --env-file docker.prod.env config --quiet
docker compose --env-file docker.prod.env up -d --build --wait
docker compose --env-file docker.prod.env run --rm --no-deps freesia-admin bootstrap-admin
```

Point the HTTPS proxy at `127.0.0.1:18081`. Run the last command only on first installation. It prompts you to set a password for the default administrator account, `Freesia`. There is no shared default password.

- **Language:** A new database defaults to Chinese. For English, export `FREESIA_DB_LANGUAGE=en` before first startup and keep the same setting. Switching languages or rerunning initialization does not upgrade an existing database.
- **Initial data:** One root organization (`System Organization` in English, `系统组织` in Chinese), one super administrator role, one default mailbox group and 18 English and Chinese mail templates. Uploads use private local storage by default. Database storage is also enabled.
- **Optional services:** FTP, SFTP and S3 examples start disabled. Provision separate keys for remote storage, SMTP and TOTP in the [Compose volumes](./docker-compose.yml) before using those features.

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
- [ ] Chat: direct and group conversations, unread alerts and message search
- [ ] Chat administration: groups, member permissions, muting and abuse reports
- [ ] Agent management: model providers, agent configuration and version releases
- [ ] Agent tools and knowledge bases: tool permissions, knowledge sources and access scopes
- [ ] Agent activity: sessions, invocation traces and usage reports
- [ ] Inbox: announcements, targeted delivery and read receipts
- [ ] Platform monitoring: service health, metrics and alerts
- [ ] Branding: product name, logo and sign-in page appearance
- [ ] Multi-tenancy: tenant management, membership and data isolation

## Documentation

[Frontend development](./freesia-web/README.md) · [Development guide](./specs/DEVELOPMENT_SPEC.md) · [Contributing](./CONTRIBUTING.md) · [Commits](./specs/COMMIT_SPEC.md) · [Pull requests](./specs/PR_SPEC.md)

## License

Released under the [MIT License](./LICENSE). Retain the copyright and license notices for the [backend](./freesia-admin/LICENSE) and [frontend](./freesia-web/LICENSE) when redistributing.
