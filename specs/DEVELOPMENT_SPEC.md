<h1 align="center" id="top">Freesia development guide</h1>
<p align="center">Module boundaries, data contracts and interface conventions.</p>
<p align="center">English | <a href="./DEVELOPMENT_SPEC.zh-CN.md">简体中文</a></p>

## Repository layout

| Location | Responsibility |
| --- | --- |
| `freesia-admin/` | Java 25, Spring Boot 4.1, Maven multi-module backend |
| `freesia-web/` | Vue 3, TypeScript, Vite, Element Plus and Pinia |
| `docker-compose.yml` | Test and production orchestration; Flyway owns the business schema |
| `specs/` | Development, commit and review guidelines; keep task notes out of product documentation |

## Backend modules

Dependencies flow `server → system → framework/common`. Test modules with their own configuration rather than adding a reverse dependency on the executable.

- **`freesia-server`** contains only `FreesiaAdminApplication` and `application*.yml` and produces `freesia-admin.jar`. Keep business code, migrations, messages and offline data in `freesia-system`.
- **`freesia-system`** is assembled by `FreesiaSystemConfiguration`. Its business modules are `iam`, `file`, `notification`, `audit` and `dashboard`. Keep only `package-info.java` at each module root. Expose cross-module contracts through `@NamedInterface("api")`, not HTTP controllers or internal DTOs.
- **`freesia-framework`** provides technical infrastructure only. It must not depend on business code, server packages or business SQL. The three starters depend on common, not each other, in production. Extensions manage connections and limits; business queries stay in system.

Cross-module access uses named APIs. Declare allowed dependencies in package-info, for example `"iam :: api"`, when an actual call exists. Do not access another module's internal entities, mappers or tables. Notification callers supply the recipient language; notification does not query accounts. Modulith verification and the framework-to-business dependency check are required.

Keep shared settings in `application.yml` and default to `dev`. Select either `test` or `prod` with `SPRING_PROFILES_ACTIVE`. Only `dev` provides local endpoints and development credentials. Inject database connections, credentials and Valkey endpoints separately in other environments. Explicitly set the production Valkey password, even if empty for an unauthenticated service. Automated tests use `test` with disposable containers.

Organize implementations as `module/internal/capability/responsibility`. Avoid empty packages, pass-through services, mandatory interface/implementation pairs or new Maven modules for layout alone. Prefer package-private visibility. A `public` type is still internal to its module. Update mapper scanning and wiring after moves, then run `mvn clean test` to verify `ModuleStructureTest`.

<details>
<summary>Organize code by capability</summary>

| Responsibility package | Contents |
| --- | --- |
| `controller` | HTTP routes, validation, request/response conversion and corresponding exception handling, without SQL. Cookie/HTTP helpers used only by controllers may stay beside them. |
| `service` | Concrete use cases, business rules, transaction entry points and capability implementation. Use names such as `PasswordLogin` and `InitializeAdministrator`; a `Service` suffix is not mandatory. |
| `query` | JdbcClient queries and result assembly, such as `AccountQueries` and `RoleQueries`, without controller annotations or HTTP request objects. |
| `mapper` | MyBatis-Flex write mappers with SQL owned by the capability. Initialization markers and first-role binding belong to `bootstrap`, not a generic account mapper. |
| `entity` | Database row mappings such as `AccountRow`, not artificial behaviorless domain wrappers. |
| `dto` | Explicit capability-local requests, responses and data crossing responsibility packages. A Java `public` type does not belong in module `api/` for that reason alone. Results/helper records used only by one class may remain nested. |
| `config` | Capability configuration properties and bean assembly. Only module-wide assembly belongs in `internal/config`, for example module mapper scanning. |
| `filter` | Capability-specific Servlet filters such as credential-entry protection, not a system-wide folder for business filters. |

Authentication requests and password-failure counting belong to `auth`; Access/Refresh lifecycle and session policy to `session`; account queries to `account`; roles to `role`; menu navigation to `menu`; and permission decisions to `authorization`. Password hashing, source IP/offline location, and availability belong to `password`, `origin`, and `availability` respectively. Split auditing by capabilities such as login and operation; do not collect every audit write/listener under `login`.

Send mail through `MailSender` in `notification :: api`. IAM supplies authorization. Resolve uncertain commits through the correlation evidence in `audit :: api`; never replay delivery from a log entry.

</details>

<details>
<summary>File registration, storage and direct S3 uploads</summary>

`file` owns storage settings, immutable locations, object state, content and file registration. IAM implements `FileAuthority` from `file :: api` for per-action permission checks. Profiles save and read avatars through `AvatarFiles`; only IAM binds the avatar within the registration transaction. Each independent upload creates a record with an organization snapshot at registration. Never derive ownership from the uploader’s current organization. Transfer content outside short transactions and expose only completed registrations. Clean up unregistered objects on rollback. For uncertain commits, verify the receipt through `audit :: api` before taking action; never automatically replay or discard potentially committed content.

Shared configuration and file query, upload, download, publication and deletion each require their own permission. Generate object keys on the server; clients never select a physical destination. Location revisions pin the local directory, PostgreSQL content or FTP, SFTP or S3 destination. Encrypt credentials separately per configuration and endpoint rather than copying them into revisions. Bound transfer buffers and enforce actual byte limits. The explicit storage test must write, read back, compare and clean up. The preflight check for a default destination only checks local directory access, database configuration, the FTP or SFTP connection, or S3 bucket access. A successful remote check does not establish write or delete access. Files start private. Only explicit publication permits anonymous reads. The website download URL is stable across visibility changes. For direct browser navigation to a private file, the same-origin app restores the login before requesting the file with the usual download permission checks. Never put credentials in a URL. Block reads before deletion and retain retryable records after failure.

For S3, `POST /api/file/direct` signs only a unique staging key. `POST /api/file/direct/complete?id=…` checks the owner, destination, expiry, size and current permission, and copies the staged object conditionally by ETag to a separate permanent key. One request produces one registration and one successful upload audit. Concurrent attempts can clean up only their own copies. `POST /api/file/signed-download?id=…` requires current download access. Never store a signature as the file location or log signed query strings. Treat anonymous link visibility and the lifetime of an existing signature separately.

</details>

<details>
<summary>Auditing, log retention and archiving</summary>

Split audit into login, operation, API capture, management queries and lifecycle policies. HTTP query and lifecycle routes belong to `management/controller` and `lifecycle/controller`, respectively. Keep the access-capture filter in `access/filter`. Cross-module contracts use only `audit/api`. Login and successful management audits are synchronous and follow their owning transactions; only API access logs use a bounded asynchronous queue.

Use separate `settings:log:{query,retention,cleanup,archive}` grants. Retain online records for at least 180 UTC days from ingestion. Require a strictly greater cleanup threshold. Only the scheduler may delete; expose no deletion API. Display `nextCleanupAt` in the account time zone. Archive previews and submissions send local timestamps without offsets (inclusive to the second) and the device zone. Resolve both endpoints on the server in the saved account zone, using the device zone only for automatic detection, and persist a half-open UTC interval. Require both source query and `system:log:{login,operation,api}:archive` for submission. Check `system:log:archive:{query,download,retry}` and source access for history. Use the explicitly enabled destination and the authorized detail projection, at most 1,000 rows per ZIP. Register exact coverage transactionally after read-back. When archiving before cleanup, recheck volume digests, job state, policy and eligible IDs; keep originals if verification is unavailable.

</details>

## Reads, writes and transactions

- Read into DTOs with `JdbcClient` and write with MyBatis-Flex. Share a `FlexDataSource`, Spring JDBC transaction manager and `SpringManagedTransactionFactory`. Disable separate Flex transactions. Use `@Id(keyType = KeyType.Auto)` and the data starter’s native UUID handler for generated UUIDs.
- Start transactions at write use cases. Avoid cross-database transactions and dynamic data sources. Replica routing is off by default and belongs at the pool layer. Always use the primary for authorization, sensitive checks and reads after writes.
- Bind SQL parameters. Allowlist sort keys and column names on the server. Explicitly filter state and soft deletions in raw SQL.
- Keep external mail and object storage calls outside transactions and compensate for failures. Never swallow exceptions or report success on failure. Align HTTP statuses with business codes.

## Database

Use PostgreSQL 18 or later. Until the first release, update the [Chinese](../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql) and [English](../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) V1 baselines together. Keep tables, indexes, constraints and seeds aligned. Install only one baseline; do not add V2 during development. After release, freeze applied migrations and append new versions only.

Use the same `FREESIA_DB_LANGUAGE` (`zh` by default, or `en`) for startup and `bootstrap-admin`. Load only that directory and keep `fail-on-missing-locations=true`. The request locale is independent. If validation fails, back up the data and plan a migration. Never drop databases automatically, disable validation or hide differences with `repair`. Recreate a development database manually only after confirming its data is disposable. Run `mvn clean` after moving or deleting SQL.

<details>
<summary>Installation defaults</summary>

Create the first super administrator only with the explicit server-side `bootstrap-admin` command. The username defaults to `Freesia` unless `--username` is supplied. Read its password from hidden console input or a secret file, never a plaintext argument or log. A locked persistent initialization marker prevents duplicate/concurrent resets. Migrations seed the sole root organization (`System Organization` or `系统组织`), the built-in `R_SUPER` role and all menu and action grants, not accounts.

Seed one default mailbox group and no sending accounts. Load built-in mail templates for nine purposes in both languages from `notification/templates`, not the custom template table.

Fresh databases default to private local storage and also enable PostgreSQL storage. FTP, SFTP and S3 examples start disabled without credentials. The first credential binding creates a new location revision. Reject activation, probes and default selection before binding.

</details>

<details>
<summary>Tables and constraints</summary>

Use localized section comments and PostgreSQL `COMMENT ON SCHEMA/TABLE/COLUMN` to persist queryable descriptions for the schema, every table and every column. Explain business semantics, units, enumerated values, nullability and important defaults for constraints/indexes/seeds rather than merely restating types. The English variant has English comments and role/menu/button labels; the Chinese variant uses Chinese. The profile language defaults to `en`/`zh` respectively. Structures, constraints, grants and stable business codes remain equivalent; only comments, display labels and the profile-language default may differ. Real PostgreSQL tests verify comment coverage and consistency.

Independent entity primary keys use native PostgreSQL `uuid`, generated by the database with `uuidv7()` by default and returned to Java as `UUID`; relationship tables may use composite keys. Entity IDs in all HTTP inputs and responses are UUID strings. Do not accept legacy numeric IDs, Base62 or Snowflake encodings, or generate entity IDs in the application. The frontend does not parse entity IDs as numbers or scan JSON text to repair legacy large IDs. Non-ID counts, sizes and durations stay JSON numbers; boxed `Long` is not globally serialized as a string. Defined nullable response fields return `null` unless the contract explicitly permits omission. Write contracts define omission and explicit clearing separately. Use database `timestamptz` and Java `Instant`, serialized as ISO-8601 UTC; clients choose the display zone, and mail/exports receive an explicit zone. Database uniqueness/not-null/required foreign keys enforce invariants.

Pin Flyway history with `spring.flyway.default-schema=public`. Business SQL explicitly qualifies the `freesia` schema, so creating a schema with the account's name cannot change the history location through `search_path` and cause repeated migrations.

Partition audit tables only with actual time queries and retention requirements. Unique keys include the partition key; define precreation, late records and sealing. Choose partial/GIN/BRIN indexes from actual SQL and query plans. BM25 requires an optional extension. Large logs use stable time-and-UUID cursors and database ordering for subsequent queries; clients only hold opaque cursors. Do not substitute Java `UUID.compareTo` signed ordering for PostgreSQL UUID ordering. Ordinary admin pages can use numbered pagination.

</details>

## Authorization and authentication

Accounts inherit menu and action grants from roles. Built-in administration is global; business data scopes are opt-in. The only built-in role, `R_SUPER`, belongs to the initial administrator. Organizations define hierarchy and scope, without status switches, account levels or tenants.

Enforce authorization in the backend; hidden menus, frontend buttons and restored tabs are not security checks. Keep function codes consistent across backend, seeds and frontend. Read permissions and sensitive checks from the primary database; management transactions recheck authoritative state before writes, commit successful audit atomically and record failures independently after rollback. AuthorizationSource supplies the technical entry's function set; IAM resolves data scopes without framework-to-system dependencies. Standard Caffeine facilities do not enable authorization caching. Future versioned caching must prove version checks, concurrent invalidation and stale-refill protection, not just TTL/broadcasts.

Implement each capability with its real frontend flow and public behavior tests, preserving existing frontend architecture and demos. No mock login, mock permissions or default administrator token.

<details>
<summary>Roles and data scope</summary>

- The six scopes are self, descendants excluding the current organization, current organization, current organization with descendants, explicit organizations, and all data. Relative scopes use the actual holder's current organization. Accounts without an organization may hold these roles; their relative ranges are empty. Organization selection cascades downward only. Checking a parent selects its current subtree. Clearing a child also clears ancestor grants. Selecting the only child or every child individually leaves unselected ancestors indeterminate and outside the data scope. Menu selection retains partial navigation paths without adding independent ancestor permissions or sibling actions. Neither tree grants new children when restoring saved selections.
- Built-in administration is global by default. Check the action, not the data scope, for accounts, roles, organizations, menus, mail, storage, files, logs and settings. Keep personal ownership, exclusive owner, upload task, avatar binding and credential checks independent.
- Data scope is opt-in. IAM implements the framework's `DataScope.resolve(actor, permission)`. Deny missing permissions and union only effective roles supplying that function. Use `DataRange.predicate` with fixed column names for rows, counts and options. Use `require` for each target, including batches. An empty range matches nothing. Recheck writes under lock.
- Roles are global. Role creation and metadata updates reject permission fields. `system:role:create` creates an unassigned role with `SELF` and no grants. Only the permissions endpoint (`system:role:permission`) accepts `menuIds`, `customOrganizationIds` and `dataScope`. It may grant any ordinary menus/buttons and any of the six scopes without the editor holding those rights. Check metadata, permissions, status and deletion independently. `system:account:assign-role` allows delta changes to ordinary roles, including self-assignment, without changing unrelated bindings. Add only enabled roles. Treat permission editing and assignment as high-trust operations. Deletion previews disclose accounts and counts only with account query permission; recheck all bindings at confirmation.

</details>

<details>
<summary>Organizations and accounts</summary>

- Accounts have one optional organization. Organization transfer has an independent permission; validate the target account and destination. Allow authorized self-transfer, preserve role bindings, and do not impose subtree permission ceilings when reparenting. Reject organization deletion with children, account references or effective custom-scope references.
- The root and R_SUPER binding are exclusive and cannot be assigned again. The unique owner cannot be disabled, deleted, moved out of root or stripped of `R_SUPER`, but may add or remove their own ordinary roles under the assignment rules. Neither the root nor the built-in role may be disabled or deleted. Only the owner may edit root name/remark; its identity, code and parent are fixed. Ordinary roles do not authorize ordinary accounts to manage the owner; normal owner profile editing remains available.
- Account creation may leave roles empty. Administrators enter an initial nonblank password, preserved verbatim without strength checks, readback or mandatory first-login change. Existing-account password reset uses a separate authorized command: the administrator supplies a nonblank new password preserved verbatim, it becomes the normal login password immediately, and all target sessions are revoked. It does not add temporary credentials or mandatory password change. General profile requests cannot change credentials, roles, organization or state.
- Load actual profile values, security email verification and MFA status from `GET /api/account/{id}/detail-card`. `PUT /api/account/{id}` accepts only username, note and allowlisted profile fields, subject to `system:account:update` permission. Send changes only: omission preserves values, `null` clears optional values, blank profile text and an empty tag list explicitly clear them, and unknown fields are rejected. Management and self-service compare the original values before normalizing changed text and tags. They share profile writes but validate nickname, email and phone separately. Contact details grant no login rights. Authorize transfers, role changes, status and recovery independently. Retain the draft on later failures without resending confirmed changes.
- Administrators replace avatars via `POST /api/account/{id}/avatar` (`application/octet-stream`, PNG under 2 MiB); self-service retains `/api/account/avatar`. Apply a 2 MiB request limit to both upload routes at the same-origin proxy without raising the limit for ordinary APIs. Never bind arbitrary URLs or file IDs. Check the session and target edit permission before transfer, release the management lock during transfer and recheck session, permission and target account under lock at registration. Record the actual uploader and their organization at registration; bind the target account. Avatar reads require the current binding and either ownership of the account or permission to query it. Register the file, bind it and audit both successes in one transaction. Audit definite failures independently; never automatically retry uncertain commits.

</details>

<details>
<summary>Menu permissions</summary>

- Each menu maintenance operation requires its corresponding `system:menu:*` permission. Navigation at `/api/v3/system/menus/simple` comes only from effective menu permissions. An effective direct `:query` button opens its page even if the page is half-selected. A page with query controls requires a query grant; other pages require an explicit menu grant. Ancestors connect routes without granting their actions. Disabled ancestors suspend descendant permissions, options and data ranges.
- Retain manually entered menu paths/components and presentation settings. Omitted update fields preserve stored values; null/empty nullable text explicitly clears them. Clearing an external link also disables iframe mode; non-directory pages need an internal component or redirect. Reject deletion with children, remove the deleted node's role bindings in the same transaction, and never rewrite role bindings during ordinary saves. Remove ordinary role references before changing a bound permission code. Newly defined nodes preserve the exclusive `R_SUPER` role's highest capabilities without automatically granting ordinary roles anything.

</details>

<details>
<summary>Security email and password recovery</summary>

- `PUT /api/account/{id}/security/email` uses the inline controls, separate `system:account:manage-security-email` permission, and sole-owner protection. Require `email`; only explicit `null` clears it. A normalized match is a no-op. Require the observed `securityVersion` for administrator changes, activation code requests and activation confirmation. A missing, null or negative version returns `400`; a stale one returns `409` (`10104`). Reread security settings on conflict without replaying the write or resetting unrelated drafts. Validate new addresses before saving or sending a code: at most 254 characters overall, 64 before `@` and 63 per domain label. Reject empty dot-separated parts and domain labels starting or ending with a hyphen.
- A security email is unbound, pending activation or activated. Administrator assignment leaves it pending without sending a code; clearing unbinds it. Either change clears both verification timestamps, disables email MFA and invalidates old proofs and codes. Revoke all sessions only if email MFA was enabled. Preserve TOTP and recovery codes, and notify only an activated former address. Owners activate the current address through `POST /api/account/security/email/qualification/send-code` and `PUT /api/account/security/email/qualification`. Activation and verified self-service binding or replacement set both ownership and login qualification timestamps without enabling MFA. Only activated addresses qualify for direct email-code login, email MFA or password recovery.
- `GET /api/settings/access-control` and `PUT /api/settings/access-control/forgot-password` require `settings:access-control:query` and `settings:access-control:forgot-password`, respectively, independently. Write only the default-on switch and its disable generation, with success audit in the same transaction. `GET /api/auth/access-config` reports the switch without checking senders. Always show the recovery link and allow direct access to the form regardless of configuration loading. A disabled switch blocks both sending and resetting with `403/10112`. Before looking up the address, check sender and group eligibility, health and credentials for code requests only. Return `503/10115` for global mail unavailability without starting a countdown. A sender outage does not invalidate an issued code.
- `POST /api/auth/forgot-password/code` and `POST /api/auth/forgot-password/reset` use the same origin and header protection as login. Match only activated security email, without a separate direct-login qualification. Keep send responses neutral. Record the account as the audit target, not as the anonymous caller. The countdown is advisory; enforce the interval on the server and release it on definite rejection, not on uncertain delivery. Recheck the mailbox and switch under the account lock. Bind codes to account, security, session and switch generations. Use the shared 60-second interval, five-minute lifetime and email attempt limit. Re-enabling cannot revive a code.
- Atomically consume the code before checking for password reuse. Reject reuse with `400/10114` and require a new code. Otherwise hash the nonblank password verbatim with Argon2id, revoke all sessions, and commit the password, session and security versions with success audit. Never restore spent codes or revoked sessions on rollback. Return `503/10113` for uncertain results; never automatically replay. Preserve MFA and recovery codes. Send the notice synchronously after commit and report its outcome separately. For retained data, migrate via a side database, preserving historical mail records, archiving obsolete registration templates and flags separately and adding the access control menu and super-administrator grants.

</details>

<details>
<summary>Sign-in and MFA</summary>

- Password and email code sign-in have separate `PUT /api/settings/access-control/password-login` and `PUT /api/settings/access-control/email-login` endpoints with matching `settings:access-control:*` permissions. Advertise ordinary methods in `loginMethods`. Increment the relevant generation on disable and check at issue, verification and session activation. Only the bootstrap administrator retains password sign-in, with MFA intact. Preserve existing sessions, recovery and other factors.
- `userName` in `POST /api/auth/login` accepts a username or a pending or activated security email (up to 254 characters). Account creation limits are unchanged. Match a non-deleted username exactly before checking the normalized security email. Never retry another account after a password mismatch or a disabled account. Ignore contact email. Both identifiers share the canonical username/IP counter, MFA and password login audit path. Recheck the identifier under the account lock. Only direct email-code login requires separate email qualification and skips MFA. Sign-in choices come from `/api/auth/access-config`, not account security settings.
- TOTP supports enrollment and disabling, not direct replacement or login-page recovery. Each recovery code works once for sign-in only. Derive the challenge deadline from `expiresInSeconds`. Expiry alone must not trigger navigation or a prompt. On the next interaction, discard the expired challenge and return to sign-in with the redirect preserved. Show the reason once in a non-blocking toast after the sign-in page mounts. Switching methods must not reset the deadline.
- Use only self-describing Argon2id PHC hashes. Defaults are 65536 KiB / 3 iterations / 4 lanes under `freesia.iam.password`, with bounded computation concurrency. Successful-login upgrades take the non-decreasing maximum of each stored/configured cost; mixed changes cannot lower a dimension. Do not accept legacy algorithms. Spring crypto provides password functions, not a second authentication framework.
- The login slider is interaction only: no backend ticket request or ineffective remember-password checkbox. Remember account is opt-in. Save only the submitted identifier in a separate local key after successful sign-in including required MFA. Clear it immediately on opt-out. Never persist passwords, proofs or session credentials there. There is no public registration flow. Preserve the demo dashboard and frontend architecture.

</details>

<details>
<summary>Sessions and rate limits</summary>

- PostgreSQL owns Access/session policy, defaulting to 30 minutes / 14 days. Each login receives an independent stable sessionId and random Access/Refresh credentials; the absolute deadline is fixed at login. Valkey stores only the Refresh digest; no historical session table. Access expiry and session revocation are distinct. Initial issuance does not imply that the separate refresh-rotation capability is complete.
- Only real actions on a visible page trigger `POST /api/session/activity`. Use server time to update the live Valkey session at most once every 60 seconds. Derive presence from the latest valid activity for each matching account. Never extend sessions, change authorization or retain interaction history. Account lists and details use time-limited read-only snapshots. Each query has one five-second budget from entry through the final result, including database waits and all Valkey batches. An exhausted budget or unavailable database transaction returns 503, never a partial total.
- Authentication codes: `10001`/400 is neutral credential failure; `10002`/401 is explicit Access expiry before handler execution; `10003`/401 is session invalidation; `10004`/429 is a paused username/IP pair; `10005`/503 is exhausted password capacity. Database/Valkey unavailability uses common 503, never 401. Network failures must not clear browser credentials.
- The default username/trusted-source-IP rule pauses a pair for 15 minutes after 5 failures in 15 minutes. Policies live in PostgreSQL and atomic counters/transitions in Valkey. Success before the threshold clears the count. Do not globally lock accounts or affect other sources/established sessions. Read account/role state and permissions from the database; role names are not permission bypasses.

</details>

<details>
<summary>Audit and availability</summary>

- Commit synchronous successful-login audit before activating or exposing credentials; compensation revokes only the new session, without Sa-Token's default session-count eviction. Logout revokes current IAM session/Refresh mappings first, so failed Sa-Token cleanup cannot restore access. Expired Access may only revoke a session before its absolute deadline, never execute business operations. Valkey retains digest-addressed logout retry context and minimal snapshots for at most 24 hours; this cannot restore credentials. Audit retries deduplicate by sessionId and are not a durable delivery queue. Common contains only minimal audit data; audit persists synchronous events without business-module cycles. Successful management audit must join the business transaction; failures are recorded independently after rollback.
- Valkey is required at startup. Runtime failure leaves the process alive but unready, returns 503 for dependent requests and recovers automatically. Never fall back to memory. Liveness excludes external dependencies; readiness checks the database and Valkey.
- Login, throttling and auditing share a literal-only client-IP resolver: trust the direct peer unless its proxy CIDR is explicitly configured in `freesia.web.trusted-proxies`; never resolve DNS. Reuse the approved historical offline IPv4/IPv6 xdb files only as auxiliary audit data. Retain provenance, digests and third-party notices; do not claim current accuracy, physical location or that the library license certifies every data input's rights. Use bounded exclusive Searchers without a result cache; unavailable, missing or saturated lookups retain the IP with an unknown location.

</details>

## Internationalization

Use Spring `MessageSource` with UTF-8 bundles. Negotiate `zh` or `en` via `Accept-Language`, defaulting to Simplified Chinese. IAM manages menu translations. Do not translate user data. Pass the locale explicitly for mail, exports and background jobs.

<details>
<summary>Menu titles</summary>

- Navigation, menu maintenance and role options return the original `title` alongside `titleI18n`, including granted button entries. A title never grants access or identifies a route.
- Menu writes accept a `titleI18n` object with optional `zh` and `en` strings (120 characters after trimming). Missing keys survive; a blank or null value clears only that key. A null object is invalid.
- Editable `sys_menu.title_i18n` is IAM metadata, not a message catalog. Each V1 keeps its installation language in `title` and explicitly seeds the other language as an override.

</details>

<details>
<summary>Locale selection and fallback</summary>

- Use Spring `MessageSource` and UTF-8 `.properties` resources, not another translation framework, database translation center, or translation administration UI. Fixed system text is reviewed and released with code. Business data such as nicknames, custom role names, and notes remains verbatim.
- Only enabled OpenAPI documents use the Swagger selector (`lang=en` by default, `lang=zh` for Simplified Chinese). Disabled documentation routes follow the normal error negotiation below.
- The external languages are `zh` (Simplified Chinese) and `en`. HTTP negotiates supported languages by `Accept-Language` preferences and weights. Chinese regional tags such as `zh-CN` and `zh-TW` select the existing Simplified Chinese resources; `en-US` and other English tags select English. This does not claim additional translations. Missing or unsupported preferences default to `zh`; do not infer language from URL `lang`, cookies, host settings, or IP.
- Use Spring's request locale context, without another ThreadLocal, static Spring container, or static `MessageUtils`. Mail, exports, and background work receive an explicit language/`Locale`, not a leftover request context. Locale never changes ordinary API UTC timestamps, numeric types, or field names.
- IAM owns PostgreSQL account-language preferences; the framework does not query accounts on every locale resolution. Editable mail templates are notification business content: callers supply the recipient language, and unavailable custom templates fall back to the built-in template for the same purpose and language. Do not merge this with system messages or introduce implicit cross-module dependencies.

</details>

<details>
<summary>Messages and errors</summary>

- End feedback, confirmation text, validation messages and business errors with punctuation. Use `。` for Chinese and `.` for English when missing. Preserve existing punctuation, including questions, exclamations and ellipses. Keep placeholders, headings and button labels separate.
- `ErrorCode` explicitly defines its numeric identity, stable translation key, HTTP status, and English diagnostic fallback. Keys use `<module>.error.<name>`, for example `iam.error.invalid-credentials`; do not derive them from Java class/enum names or use Chinese text as identity. Common remains JDK-only: contracts and resources, without Spring dependencies.
- Business code raises an error identity plus arguments; the HTTP response exit localizes `msg`. `ApiException.getMessage()` remains locale-independent diagnostic text. Preserve `code/msg/data`, success code 200, and the existing `OK`. Display localized business reasons only from conforming application errors. For malformed responses or generic failures use localized, operation-specific feedback, not a raw `msg`. Do not translate business error keys again in the frontend. Logs/audits use stable codes, actions, and necessary redacted parameters rather than viewer-language-dependent semantics.

</details>

<details>
<summary>Resources and validation</summary>

- Common owns `i18n/common/messages.properties` (the Simplified Chinese default) and `messages_en.properties`. Shared system resources live under system `i18n/messages*`; each business module owns `i18n/<module>/messages*`. Business keys use the `iam/file/notification/audit/dashboard` namespaces rather than accumulating in common. Other categories are `.validation.`, `.message.`, and `.export.`.
- Register actual resource paths explicitly through `spring.messages.basename`, using a list or comma-separated values. Each basename needs a default file with a complete English counterpart. The starter appends common resources after application basenames and exposes one injectable MessageSource. Application basename order defines precedence; business modules must not duplicate keys.
- Use `spring.messages.encoding=UTF-8`, no host-locale fallback, and no raw-key responses (`fallback-to-system-locale=false`, `use-code-as-default-message=false`; the default configuration enforces both). Resolve resources in order, allowing each resource's default translation; if still missing, log the code and missing key and return a localized general explanation for that status, never the internal diagnostic. Application runtime logs use the process display language (Simplified Chinese for all Chinese variants, English otherwise). The browser console follows the user’s language; diagnostic reports use English. Never log passwords, verification codes, mail bodies, signed links, or raw requests and responses.
- Bean Validation uses the same MessageSource. Write constraints such as `message="{iam.validation.login-identifier-required}"`, not hard-coded production text. Error patterns use `MessageFormat` arguments such as `{0}`; double apostrophes as `''` in parameterized sentences so arguments are not accidentally quoted as literals. Validation resources use constraint attributes such as `{min}`, `{max}`, and `{value}`. Do not concatenate whole sentences or pass passwords/tokens. Unresolved validation keys and internal binding details produce a localized generic 400; return-value validation and unexpected failures produce a generic 500. Servlet `/error` dispatches also return a localized JSON envelope, not Boot's default error object, HTML, or internal error details.
- `MessageCatalogTest` checks paired default/English files, unique and namespaced keys, nonblank text, placeholders, and common error coverage. New business errors must also verify that their keys exist. Public HTTP tests cover weighted/regional negotiation, missing translations, validation/authorization/framework errors, status codes, and Trace IDs, not only private translation helpers.

</details>

## Frontend

Keep feature pages in `views` and reusable components, hooks, directives and utilities in their shared directories. Manage branding and links in [product.ts](../freesia-web/src/config/product.ts). Hide unset links and keep the HTML title and favicon in sync. Use Freesia prefixes for components and styles, and Freesia Admin for storage keys.

### Interaction guidelines

- Use the list toolbar’s 8px gap between adjacent buttons (including icon buttons) and wrapped rows. Do not add a component margin on top of that gap.
- Disable backdrop and Escape dismissal on form dialogs and drawers without invoking discard checks. Keep explicit cancel, close and successful submission. Allow backdrop dismissal for read-only details, previews and theme settings.
- Use `ElScrollbar` for vertical scrolling inside drawers. Avoid a second native scrollbar for the same content and keep fixed actions outside the scroll area. Showing or hiding the scrollbar as a tree expands or collapses must not change the available content width.

### API and types

Use `code/msg/data` responses and `Api.Common.PaginatedResponse` or `Api.Common.CursorResponse` for numbered or cursor pagination.

HTTP errors preserve status, business code, user-facing messages and Trace ID. Sessions and dynamic menu registration use backend authentication and permissions. Public pages use static routes. Include the frontend LICENSE as `LICENSE.txt` in distribution.

Keep TypeScript strict; use unknown plus validation at uncertain boundaries and avoid new any. Follow formatter/lint conventions, use typed props/emits, and express loading/error/empty states. Frontend permissions govern presentation; backend decisions remain authoritative.

## Dependencies and extensions

`freesia-dependencies` imports Boot/Modulith/Sa-Token BOMs and locks remaining versions. The reactor parent inherits this BOM and manages plugins, `release=25` and `-parameters`. Require Boot 4 and Spring 7; exclude Boot 3 and MyBatis-Plus. Commit the frontend lockfile and install frozen. A standard Caffeine cache manager is available at startup; business use is explicit, and queries or permissions are not automatically cached. Caffeine is bounded local caching; Valkey holds sessions/shared state; they do not automatically form a two-level cache.

DuckDB/ClickHouse versions are locked only in the BOM; they are absent from default dependencies, pools and jobs. Add them only for real business queries. DuckDB requires an optional dependency, explicit profile, conditional configuration and limits on threads/memory/temp storage; disabled adapters have no external startup dependency. Do not accept arbitrary user SQL. Verify archive files/manifests/time boundaries before deleting online data; define synchronization and freshness separately for real-time analytics.

## Delivery checks

Verify the foundation first, then deliver each feature end to end. For storage, mail or TOTP, include configuration, interfaces, data, dependencies, extension points, error codes and verification results in the PR.

Use Freesia identity consistently in product names, logos, mail subjects/templates, OpenAPI, logs, cache keys, Java packages, database/container/volume names and documentation links. Keep required third-party license and copyright notices with the corresponding components.

Follow the [PR workflow](./PR_SPEC.md). Use real PostgreSQL for SQL and transaction tests, verify module boundaries and check layout and interactions for UI changes. Prioritize rollback, permissions, pagination, partition pruning and module collaboration over tests that mirror implementation details.

<details>
<summary>Optional remote storage tests</summary>

Remote storage protocol tests run separately from `make check`. From the repository root, run `python3 freesia-admin/freesia-system/src/test/fixtures/storage/run.py`. In addition to the backend test environment and Docker, install `pyftpdlib==2.2.0` in the current Python environment and put `ssh-keygen` and the `minio` server executable on `PATH`. The script binds temporary ports on loopback, creates disposable identities and data for FTP, OpenSSH SFTP and private MinIO, runs `RemoteStorageIT`, then releases its services and temporary directory. It does not use deployed storage accounts or buckets.

</details>
