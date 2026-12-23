<h1 align="center" id="top">Freesia development guide</h1>
<p align="center">Module boundaries, data contracts and interface conventions.</p>
<p align="center">English | <a href="./DEVELOPMENT_SPEC.zh-CN.md">简体中文</a></p>

## Module boundaries

| Location | Responsibility |
| --- | --- |
| `freesia-admin/freesia-server` | Startup, environment settings and packaging. No business logic. |
| `freesia-admin/freesia-system` | Identity and access, files, notifications, audit, dashboard and their SQL and messages |
| `freesia-admin/freesia-framework` | Shared contracts and infrastructure. No dependencies on business or server modules. |
| `freesia-web` | Views, components, routing, state and API calls |

- Organize backend code as `module/internal/capability/responsibility`. Controllers handle HTTP, services own use cases and transactions, queries read and mappers write. Create packages only as needed. Avoid pass-through layers.
- Expose cross-module contracts through `@NamedInterface("api")` and declare `allowedDependencies` in `package-info.java`. Do not use another module’s internal types or access its tables directly.
- Manage Java dependencies in `freesia-dependencies`. Commit `pnpm-lock.yaml` for the frontend. Keep optional integrations off by default and out of the startup requirements.

## Data and transactions

- Use PostgreSQL 18+. Until the first release, update the [Chinese V1](../../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql) and [English V1](../../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) together. Keep schemas, constraints and grants equivalent and comment tables and columns. After release, freeze applied migrations and append new versions only.
- For a fresh database, select one baseline with `FREESIA_DB_LANGUAGE`. Use the same language for startup and `bootstrap-admin`. If validation fails, back up the data and plan a migration. Never drop databases automatically, disable validation or hide differences with `repair`.
- Share a data source and Spring transactions between `JdbcClient` reads and MyBatis-Flex writes. Bind SQL parameters and allowlist sort keys and column names on the server. Use the primary for authorization, sensitive checks and reads after writes.
- Commit successful management audits with the business transaction. Record failures separately after rollback. Send mail and transfer files outside transactions. Compensate for known failures and verify uncertain outcomes before retrying.

## Authorization and security

- Accounts inherit menu and action grants from roles. Enforce each action on the server and recheck sensitive writes under lock. Frontend visibility and form controls do not replace authorization.
- Administrative resources are global by default. Opt into `DataScope.resolve` for business data. Combine only active roles granting the action. Apply the same predicate to lists, totals and options. Check each target in individual and bulk operations. Empty scopes match no data.
- Partially selected menus preserve navigation paths only. Organization selection cascades downward. Selecting every child never grants the parent automatically.
- Only `bootstrap-admin` assigns the unique `R_SUPER` role. Never reassign it. Hash passwords with Argon2id and separate keys by purpose. Never commit credentials or log passwords, verification codes, tokens, email bodies or signed URLs.
- Sessions require Valkey. Never fall back to memory or treat an outage as an expired login. Files are private by default. Authorize uploads, downloads and publication separately. Retain online logs for at least 180 days. Only scheduled cleanup may remove them, with a threshold strictly greater than retention.

## API and localization

- Return `code/msg/data`. Generate entity IDs with database `uuidv7()` and transfer them as UUID strings. Keep counts, sizes and durations numeric. Distinguish omitted fields from explicit clearing on updates.
- Use `timestamptz` and `Instant`, serialized as ISO 8601 UTC. Display dates in the user’s time zone through shared utilities. Pass the zone explicitly for mail and exports.
- Match Chinese and English keys and placeholders. Use Spring `MessageSource` and negotiate `Accept-Language`, defaulting to Simplified Chinese. Menu translations use `titleI18n`, never as routing or permission identifiers. Do not translate user data automatically.
- Preserve HTTP status, stable business codes and trace IDs. Show localized messages without exposing internal exceptions. Use sentence punctuation for feedback and maintain separate labels for buttons and titles.

## Frontend

- Reuse existing views and shared components. Keep business logic in the feature directory and branding in [product.ts](../../freesia-web/src/config/product.ts). Use strict TypeScript and validate external data before use.
- Use `8px` gaps between buttons and wrapped rows. Disable backdrop and Escape dismissal for form dialogs, form drawers and confirmation dialogs. Allow backdrop dismissal for read-only details, previews and theme settings.
- Use `ElScrollbar` in drawers and keep fixed actions outside the scroll area. Changes in scrollbar visibility must not resize content. Handle loading, error and empty states explicitly.

## Verification

Follow the [PR workflow](./PR_SPEC.md). Focus on module boundaries, authorization, transaction rollback and affected UI interactions. Test SQL and transactions against real PostgreSQL. Run the [isolated storage tests](../../freesia-admin/freesia-system/src/test/fixtures/storage/run.py) separately without live credentials.
