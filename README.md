# Freesia

English | [简体中文](./README.zh-CN.md)

In the backend, `freesia-server` handles startup and deployment configuration only.
Business code, migrations and resources live in `freesia-system`; shared technical
capabilities remain in `freesia-framework`.

Freesia is a modern administration application built with Vue 3, TypeScript and Spring Boot.

## Local development

Requirements: JDK 25, Maven 3.9+, Node 20.19+, pnpm 11 and Docker. Check `mvn --version` to confirm Maven uses JDK 25.

Prepare accessible PostgreSQL 18+ and Valkey services first. Local connections
use `application-dev.yml`, with default ports 15432 and 16379; override them
through `FREESIA_*` environment variables as needed. Then start the backend directly:

```sh
cd freesia-admin
mvn clean package -DskipTests
java -jar freesia-server/target/freesia-admin.jar
```

Start the frontend in another terminal:

```sh
cd freesia-web
pnpm install --frozen-lockfile
pnpm dev
```

Frontend: http://localhost:3000. Backend: http://localhost:8080. Vite proxies `/api` to the backend. Local PostgreSQL and Valkey use ports 15432 and 16379; backend configuration can be overridden with `FREESIA_*` environment variables.

### Container testing and production configuration

Local development keeps the workflow above: run both applications directly and use `application-dev.yml` by default. The root `docker-compose.yml` builds the complete container environment. Testing and production share that file; select `--env-file docker.env` for testing or `--env-file docker.prod.env` for production. No additional `.env` file is needed:

| Workflow | Configuration | Backend profile | Applications and dependencies |
| --- | --- | --- | --- |
| Local development/testing | `application-dev.yml` + local processes | `dev` | Local frontend/backend + independently prepared PostgreSQL/Valkey |
| Container testing | `docker.env` | `test` | Container frontend/backend + independent PostgreSQL/Valkey |
| Production deployment skeleton | `docker.prod.env` | `prod` | Container frontend/backend + independent PostgreSQL/Valkey |

Build and start the test environment from the repository root:

```sh
docker compose --env-file docker.env config --quiet
docker compose --env-file docker.env up -d --build --wait
# Explicitly initialize the first administrator with hidden terminal input.
docker compose --env-file docker.env run --rm freesia-admin bootstrap-admin --username=your-admin
docker compose --env-file docker.env logs -f freesia-admin
```

Open http://127.0.0.1:18080. Nginx proxies `/api` on the same origin and supports direct Vue history-route refreshes. Backend, database and Valkey ports are not published, and Actuator is not exposed through the frontend. `up --wait` checks dependency/application readiness; it neither creates an administrator nor validates account credentials.

The bundled Nginx serves precompressed JavaScript and CSS to gzip clients and caches content-hashed bundles for one year. When deploying behind another proxy or CDN, keep `index.html` revalidatable. The client checks its entry asset names to detect a new build. Confirming or closing the update prompt reloads the page and discards unsaved edits.

Before handing off application changes, run `make check-test-docker` in addition to `make check`. This builds and starts the actual test Compose stack, requires all four services to be healthy, and checks backend readiness, the frontend entry, same-origin protected API and private Actuator. Temporary integration-test containers or a standalone Vite/JAR session do not replace this check. The command retains all volumes and does not initialize accounts. If V1 changed, a persistent test database with the old checksum fails validation; preserve it and use an explicitly reviewed data migration or an authorized disposable rebuild, never Flyway repair or disabled validation.

The two environment files select the project name, backend profile, entry point, credentials, initialization language and proxy network. Compose uses `--env-file` for interpolation and maps only explicit values into the backend; it does not pass the whole file to the frontend build. Test passwords are examples only. Deployment environment variables override file values; do not commit real secrets.

`freesia-test` and `freesia-prod` use separate container, network and volume names and do not manage local development dependencies. Stop testing with `docker compose --env-file docker.env down`, which retains volumes. `down -v` deletes that environment's data and must not be used for retained databases. PostgreSQL initialization credentials apply only to an empty volume; changing environment variables does not reset an existing account's password.

A separate subnet and fixed Nginx address let the backend trust only the actual proxy. If the subnet overlaps host/VPN routes, change both `FREESIA_PROXY_SUBNET` and `FREESIA_PROXY_IP` in the selected file. Nginx overwrites client-supplied forwarded headers rather than trusting arbitrary chains. This configuration identifies direct test-entry clients; an additional production HTTPS gateway needs its own explicit client-address/trust-chain design.

Production configuration is a skeleton only; production deployment is not performed here. Database and Valkey passwords in `docker.prod.env` are empty. Inject `FREESIA_DB_PASSWORD` and `FREESIA_REDIS_PASSWORD` through a protected deployment environment. `config` validates syntax only: empty credentials cannot initialize a fresh PostgreSQL volume, and Valkey refuses to start without authentication. Production commands:

```sh
docker compose --env-file docker.prod.env config --quiet
docker compose --env-file docker.prod.env up -d --build --wait
```

Production HTTP binds to `127.0.0.1:18081` for a server-side HTTPS entry point. Complete TLS, backups and production operations before a real deployment. Do not expose the unencrypted HTTP entry point directly to the Internet.

PostgreSQL 18 is the minimum supported version. Entity IDs follow the database-generated UUIDv7 contract and use UUID strings over HTTP; non-ID values such as counts stay numeric. Legacy data and ID encodings are not supported.

Backend errors and validation messages use `Accept-Language` (`zh`/`en`, default `zh`) and module-owned resource bundles. Backend conventions are in the [development specification](./specs/DEVELOPMENT_SPEC.md#31-backend-internationalization).

### API documentation and runtime logs

| Profile | Swagger UI | OpenAPI JSON |
| --- | --- | --- |
| `dev` (local backend) | `http://localhost:8080/swagger-ui.html` | `http://localhost:8080/v3/api-docs` |
| `test` (Compose) | `http://127.0.0.1:18080/swagger-ui.html` | `http://127.0.0.1:18080/v3/api-docs` |
| `prod` | Off by default (404) | Off by default (404) |

Springdoc generates documentation from `/api/**`. Use the Swagger UI definition selector to switch from **English (`en`)** to Simplified Chinese (`zh-CN`). JSON and `/v3/api-docs.yaml` default to English; append `?lang=zh` or `?lang=en` to select a language. This does not change API `Accept-Language` negotiation, account preferences or database initialization. `Authorization` takes the raw access token, without `Bearer`. Browser authentication POSTs require `X-Freesia-CSRF: 1` and same-origin requests. The browser manages the HttpOnly refresh cookie.

`FREESIA_API_DOCS_ENABLED=false` disables the UI, assets and specification together; `true` enables them. Restart the backend after changes (recreate the Compose service with the selected environment file). Documentation is **not access-controlled** when enabled. Restrict it to a trusted network. Swagger requests reach real endpoints with normal authorization and side effects.

Runtime logs go to the console only by default. To also write rolling files, set `FREESIA_LOG_FILE` to a private writable file path, for example `/var/log/freesia/freesia-admin.log` in Compose. The backend-only `runtime-logs` volume persists that directory across container replacement; an empty volume does not enable file logging. Use a separate file per process, not a shared rolling file. Outside Docker, provision the directory and permissions yourself.

- `FREESIA_LOG_MAX_FILE_SIZE` (`10MB`) rolls the active file by size and at the daily boundary. Archives use `<file>.yyyy-MM-dd.<index>.gz`.
- `FREESIA_LOG_MAX_HISTORY` (`7` days) and `FREESIA_LOG_TOTAL_SIZE_CAP` (`200MB`) limit archives. Use positive values and a cap at least as large as one segment. Cleanup runs on startup and rollover. This is not a hard disk quota and excludes the active file and container console logs.
- Keep logs private. Do not enable sensitive debug or payload logging. Runtime files do not replace or change database login, operation or access audit records.

### Environment configuration and development databases

Deployment configuration lives under `freesia-server/src/main/resources/`.
`application.yml` holds shared conventions such as health probes, migration safety and document paths. `application-dev.yml`, `application-prod.yml` and `application-test.yml` own the port, secret mounts, database and Valkey settings, migration language, cache sizing, file storage, trusted proxies, cookie security, password costs, IP databases, documentation switch and rolling log settings. Without an explicit selection, `dev` connects to
independently prepared local dependencies.

Select an environment with `SPRING_PROFILES_ACTIVE=prod` or
`--spring.profiles.active=prod`; select `test` for testing, and choose one at a
time. Both `prod` and `test` require `FREESIA_DB_URL`, `FREESIA_DB_USERNAME`,
`FREESIA_DB_PASSWORD` and `FREESIA_REDIS_HOST`; `FREESIA_REDIS_PORT` defaults to
6379. Production also requires an explicit `FREESIA_REDIS_PASSWORD` (explicitly
empty without authentication); test defaults to no authentication. Neither
falls back to the development database. Use the same environment and
connections for normal startup and `bootstrap-admin`.

Initialization SQL lives under `freesia-system/src/main/resources/db/migration/`:

- `zh/V1__create_product_schema.sql`: Chinese SQL documentation, table/column
  comments and role/menu seed labels (the default).
- `en/V1__create_product_schema.sql`: English comments and English seed labels.

These are language alternatives for the same baseline; execute only one. Set
`FREESIA_DB_LANGUAGE=en` before initialization for English (`zh` for Chinese),
or point the selected profile’s `spring.flyway.locations` at one language directory.
Never select both or scan their parent. Keep the same selection for startup
and `bootstrap-admin`, for example:

```sh
export FREESIA_DB_LANGUAGE=en
# Initialize with the English baseline and create the first administrator.
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin --username=your-admin
java -jar freesia-server/target/freesia-admin.jar
```

This choice affects database comments, built-in display labels and the profile
language default, not role codes, permission codes, routes or HTTP
`Accept-Language` negotiation. Switching scripts does not translate an existing
database and fails validation.

The current unreleased development phase maintains only this V1 per language.
Update both variants together rather than adding migration versions. Disposable
development databases that applied an older baseline must be manually recreated
and the administrator bootstrapped again, only after confirming their data may
be discarded. Never do this to databases whose data must be retained, or bypass
differences with Flyway repair/disabled validation. Run `mvn clean package` after
consolidating/moving migrations to remove stale build resources. Freeze the baseline
for formal releases and use versioned incremental migrations thereafter.

### Personal center and account security

Every signed-in account can open the existing personal center from the avatar menu without management-menu grants. It saves optional profile fields and account language/timezone preferences. Contact email is separate from security email. The time zone menu to the left of the language switcher offers Auto-detect (follow the device and show the detected time zone in the submenu) and a submenu for each region. It lists the browser’s supported IANA time zones without a search field. Regional time zones follow local daylight saving rules. Hiding the selector keeps the saved preference. With an enabled default storage target, users can crop and save their own private avatar without file-management permissions. The server accepts a PNG smaller than 2 MiB and no larger than 2048 × 2048 pixels. The upload control is hidden if no default target is available. Reload the personal center after restoring storage to check again. Missing, deleted or unreadable avatars fall back to the first character of the nickname or username locally.

Choose password or email-code sign-in on the login page. Neither administrators nor users need to configure sign-in methods per account. With a password, enter a username or a security email (pending or activated). An exact username takes precedence; otherwise the server looks up the security email case-insensitively. Contact email is never used for authentication. Both identifiers share the account's password failure count and MFA rules.

Accounts may enable TOTP and email MFA together. Enabling requires the current password and an existing other factor, then revokes all devices. TOTP uses SHA1, six digits, 30-second steps and a ±1 window, with each binding/step accepted once. Successful binding shows 12 recovery codes once; later reads expose only the remaining count. Password verification returns a restricted 300-second challenge until MFA succeeds, without Access or Refresh credentials. Each recovery code is valid for one sign-in only. Account Security shows the remaining count and regeneration action only while TOTP is enabled. Disabling TOTP and regenerating recovery codes both require the current password and a TOTP code. Disabling your own TOTP keeps the current session and signs out other devices. Regeneration preserves sessions and invalidates old codes and pending proofs. Sign-in does not offer authenticator recovery, and Account Security does not support direct authenticator replacement.

An address set by an administrator is **Pending activation**. You can use it with a password, but not for email-code sign-in, email MFA or password recovery. Under **Personal Center → Account Security → Security email**, choose **Activate email** and enter the code sent to the displayed address. Activation also qualifies the address for email-code sign-in. If the address is incorrect, choose **Change Email** instead. Verifying an address when linking or replacing it yourself activates it immediately. Direct email-code sign-in does not prompt for MFA.

**Configuration → Access control** has independent switches for password sign-in, email code sign-in and recovery, all on by default. Disabling a method invalidates its pending challenges or codes without ending existing sessions. With password sign-in disabled, only the original super administrator can use the regular password form, still subject to configured second factors. Disabling email code sign-in does not disable email MFA.

**Forgot password** is enabled by default under **Configuration → Access control**. The sign-in link is always visible. Requesting a code shows whether recovery is disabled or email is unavailable. A sender outage does not invalidate a code you already received. Enter your activated security email (not your contact address) and the six-digit code to choose a new password. Choose a password different from your current one. Each code lasts five minutes and can be used only once. The countdown is a reminder: the server normally waits 60 seconds between sends but allows an immediate retry if the mail server explicitly rejects the message. The page does not disclose whether an address is registered. Turning recovery off invalidates outstanding reset codes without affecting admin resets or direct email-code sign-in.

After a reset, sign in again on every device. Email MFA, TOTP and recovery codes are preserved. A failed security notice does not undo the reset. If the outcome is uncertain, try signing in with the new password before requesting another code.

Email replacement verifies an enabled factor, or the current password when none exists, without requiring the old mailbox. Codes are purpose-bound, expire in five minutes, require 60 seconds between sends and default to five errors before invalidation. Sending attempts once; only definite non-acceptance releases the interval, and uncertain acceptance is never automatically resent. When SMTP accepts a code but the delivery record cannot be confirmed, the server logs a warning. The page reports success, the resend interval stays in effect and the code remains valid. Public send responses are identical for unknown and ineligible mailboxes, including a shared 503 when Valkey is unavailable. Self-service password changes preserve input verbatim, use current Argon2id settings and revoke all sessions. Notification failure does not roll back a completed security change and is shown separately. Login audits distinguish password, password with TOTP/email/recovery, and direct email code, including the stage and failure outcome.

Under **Configuration → Verification settings**, reads and writes require their own permission. Password and MFA each default to five failures per account/trusted IP over 900 seconds, paused for 900 seconds; the independent IP-wide password request cap defaults to unlimited. Changes reevaluate retained live facts without resurrecting expired or consumed state. Administrator TOTP reset and email-MFA disable use `system:account:reset-totp` and `system:account:disable-email-mfa`, require a reason and identity-verification declaration, persist both audit and declaration, and revoke all devices. Ordinary administrators cannot operate on the unique owner.

Supply `freesia.iam.security.keys.current` and `freesia.iam.security.keys.versions.v1`, using a version such as `v1` and a random 32-byte key in standard Base64. Compose mounts `iam-keys` read-only at `/run/secrets/freesia-iam/`; files named after these properties contain their values. Missing keys reject only dependent operations and never disable TOTP; other enabled factors and recovery codes retain their existing purposes. For rotation, provide both keys to all instances, select the new current version, then explicitly run against the same database:

```sh
java -jar freesia-admin/freesia-server/target/freesia-admin.jar rotate-totp-keys \
  --from-version=v1 --to-version=v2 --spring.profiles.active=test
```

The command locks each account, re-encrypts and audits without changing bindings, recovery codes, sessions or security generations. Failed accounts leave an independent failure audit, and pending confirmations encrypt with the current key. After every instance selects the new version, allow 300 seconds for old pending proofs to expire, confirm the old version’s remaining count is zero, then remove the old online key while retaining keys needed for backups. Interrupted runs can be explicitly resumed; ordinary login and reads do not rotate keys implicitly.

### Organizations, accounts and role permissions

Built-in administration is global by default, with separate permissions for each action. The role permissions drawer has Menu permissions and Data permissions tabs. The six data scopes apply only to features that explicitly opt in. Combine only effective roles granting the same function. Accounts without an organization can hold roles; their relative organization ranges are empty. The unique owner and exclusive root remain protected.

New roles start with no menu or button grants, the self-only data scope and no members. Use **More → Permission settings** on a saved role to configure access. Editing basic details preserves existing grants.

**High-trust actions:** Permission editors can grant ordinary menus, buttons and all-data access they do not personally hold. Role assignment requires a separate permission. Assignment allows adding any enabled ordinary role to yourself. Before upgrading, review existing administrators, especially those previously limited by data scope. Preserve existing menu bindings. For each log page, copy only its existing role bindings to the corresponding query button. Do not convert old delegation entries into usage rights.

Administrators enter an initial nonblank password preserved verbatim, without a mandatory first-login change; accounts may start with no roles.

Open **System → Accounts → Edit Account** to change the username, note and all profile fields for an account you may edit. Save sends only changes; clearing an optional field removes its value. With writable default storage, you can crop and save an avatar independently of the form. Changing the contact email does not replace the security email or enable email login. Transfers, role additions/removals, status changes and security recovery require separate permissions. A later failure does not undo earlier saves.

In **Account Security**, administrators with `system:account:manage-security-email` can use **Save** or **Clear** beside the email field without an owner code. These controls are independent of the footer. If security settings have changed in another window, review the refreshed address and edit it again. Unsaved profile fields are preserved. Clearing the field and saving requires the same confirmation as **Clear**. A change invalidates the old address immediately and leaves the new one pending activation. Clearing requires a new binding. Only accounts with email MFA enabled lose that factor and all active sessions. Authenticator bindings and recovery codes stay intact. The sole super administrator manages their own address in the personal center.

Administrator password reset uses `system:account:reset-password` permission; super administrator accounts are protected. In the existing account-security password row, an authorized administrator enters a nonblank new password, preserved verbatim without a 6–32 character limit. Saving makes it the normal login password immediately and revokes every target Access/Refresh session; authorized self-reset follows the same rules. No temporary password, forced-change flow, mail delivery or factor reset is added.

Password hash, session generation and successful audit share one PostgreSQL transaction. Valkey revocation is conservative, not cross-resource atomic: failed database/audit transactions preserve the previous database password, but revoked sessions are never restored. Infrastructure recovery permits a fresh login with the currently committed password. An uncertain response does not prove rollback and is never automatically replayed; repeated explicit resets are serialized, and the last committed reset wins. Failed UI writes retain input without reloading the drawer. New-password login follows the existing authentication chain; accounts with enabled factors must still complete MFA.

Custom-role single and batch deletion require an impact preview and confirmation. The preview shows the selected roles. Only viewers with account query permission see affected accounts and distinct counts. Deletion removes every binding. A five-minute opaque confirmation is bound to the actor, targets and impact; the server rechecks current permissions and the complete snapshot under the management lock. Changed or expired previews reject the whole request (`409` / `10017`) and require a new preview. Any built-in, missing or unauthorized target rejects the batch. Role deletion, member/menu/scope unbinding and per-role success audit share one PostgreSQL transaction; failed attempts are audited independently. Existing sessions lose that role's authorization on their next request, while other valid sources remain effective.

Account enable/disable and single/batch deletion use their own permissions. Disabling revokes all devices; enabling requires a fresh login and never revives old Access/Refresh credentials. Super administrator accounts are protected. Pre-lifecycle credentials without a revocation generation require a fresh login. Account status supports enabled, abnormal and disabled; abnormal is a manual label, not an automatic login restriction. Single and batch deletion require disabled targets and a five-minute preview confirmation; any invalid target rejects the whole request. Super administrator accounts are protected in both the API and selection controls. Deleted accounts disappear from normal queries and lose role bindings, while audit history remains. Account state and success audits share a PostgreSQL transaction. Per-account row locks serialize login/refresh with management changes; a persisted session generation prevents credential resurrection. Valkey revocation is conservative, not a distributed transaction: an outage or later audit/commit failure returns an error and rolls back database state, but already revoked sessions are not restored and a fresh login may be needed. No confirmed revocation is claimed after an uncertain failure.

Account management applies the current effective `system:account:query` permission to rows, active-status filtering and totals. Presence considers the latest real action among unrevoked sessions before their absolute deadlines: online under five minutes, away from five to under thirty minutes, offline at thirty minutes or with no activity on any valid session. Login, refresh, background requests, page loads and hidden pages do not update presence. Visible user actions report at most once per stable session every sixty seconds; activity reports store neither input content nor interaction history.

Menu management reuses the existing tree table and editor for queries, creation, updates, status, sorting and deletion; resolve child nodes before deleting a parent. Menu definitions are global shared resources, so each maintenance action requires its own permission. A query grant opens its own page, even when only some actions are checked. Navigation adds the required directories, not other rights. Write actions alone cannot open a query-backed page. Disabling a directory suspends its descendant grants until re-enabled. External-link changes and clearing persist, and clearing disables iframe mode; non-directory pages need an internal component or redirect. Omitted update fields retain their values rather than treating an explicit clear as no change.

### Audit logs

In Log Management, open Login Logs, Operation Logs or Access Logs. To correlate records, copy the trace or session ID from the details and filter by the same ID on the other page. Stage, module and outcome options use records available to that log query. Sort times and durations on the current page. Operation duration runs from request handling to the audit event. Missing durations display as `-`. The Environment tab shows IP, location, ISP, device type, browser, OS and User-Agent in that order. Only the detail response includes the validated User-Agent (up to 512 characters). Missing, category-only or unsafe values display as `-`. Table headings adapt to the language and the three log tables also fit the current page of data. Each log type checks query and archive permissions independently, including for unidentified subjects.

Log pages have no manual deletion or clear action. **Configuration → Log Settings** keeps online logs for at least 180 days. Cleanup is enabled by default and runs daily at 03:00 UTC, catching up after downtime. Settings show the next scheduled time in the account time zone. It removes records stored for more than 181 days by default. The cleanup threshold must exceed retention; increase and save it first when extending retention. Automatic archiving is off by default. To keep a copy, select an enabled storage configuration and turn on Archive before cleanup. Records without verified archives are then retained.

Choose **Archive** on a log page, select a local time range to the second (the previous month by default, excluding today), check the destination and count, then submit. For both preview and submission the server converts the selected times to UTC using the account time zone, or the device zone for automatic detection. Archiving ignores pagination and filters, skips covered records and does not delete online data. **Log Management → Archive History** shows progress, private ZIP parts (`logs.jsonl` and `manifest.json`) and failed jobs to retry after fixing storage. Visibility requires the corresponding log query permission; download and retry require separate grants. Archives do not appear in File Management and have no public link or online restore. Archiving is separate from runtime log rotation and does not replace independent backups.

Organization transfers preserve historical organization snapshots without restricting authorized administrators from querying earlier events. Revoking the query permission must block the next request even in an existing session.

API access logs capture route templates, status, duration and origin metadata for business requests. Log endpoints, static resources, documentation, OPTIONS and activity reports are excluded; Nginx also omits access logs for activity reports. Except for the validated User-Agent, raw headers are omitted along with query strings and request and response bodies. Set `FREESIA_AUDIT_QUEUECAPACITY` to size the in-process queue (default 5000, range 1–100000). Two workers write asynchronously with up to five seconds to drain during shutdown. Micrometer tracks `queue.full`, `write.failed`, `capture.failed` and `shutdown.dropped` under `freesia.audit.api`. Failures or shutdown can lose access logs. Login and successful management audits remain synchronous.

### Administrator initialization and password login

Explicitly initialize the first super administrator before starting the server
(the terminal hides password input; plaintext `--password` is rejected):

```sh
java -jar freesia-server/target/freesia-admin.jar bootstrap-admin --username=your-admin
```

For non-interactive deployment, add `--password-file=/run/secrets/freesia-admin-password`
and protect/remove the initialization secret after success. Repeated/concurrent
execution does not reset the account. There is no default account, password or
administrator token.

Initialization and password login require only a nonempty, non-whitespace
password, without length or character-composition rules. Empty interactive input
prints a clear message and prompts again with hidden input, without a retry
limit; press Ctrl+C to cancel. An empty non-interactive secret file fails with
an explicit error instead of waiting for terminal input.

Password login, current-account/database navigation and current-session logout
are connected with synchronous authentication auditing. Access defaults to 30
minutes and a fixed session deadline of 14 days. Refresh rotation replaces both
credentials without changing the session ID or extending that deadline; an old
Refresh credential cannot be reused. Previously issued Access credentials keep
their own expiry, but all become unusable when their session is revoked.
Configure Argon2id costs/concurrency under `freesia.iam.password`. Password failures
are limited per username/IP. Configure `freesia.web.trusted-proxies` only for known
proxies; forwarded headers are ignored by default.

Argon2id defaults to 65536 KiB, three iterations and four lanes per computation. Each backend instance accepts up to four concurrent computations by default; at capacity, new requests for computation return `503` / `10005`. The roughly 256 MiB of working memory for four hashes is not a JVM or container memory limit. Measure latency, peak memory and busy responses under the intended CPU, memory and login load before deployment.

The browser keeps Access only in memory. Login and refresh return Access and
session metadata, never Refresh plaintext; the persistent, host-only
`freesia_refresh` HttpOnly cookie uses `SameSite=Strict` and `Path=/api/auth`.
Keep `freesia.iam.browser-session.cookie-secure=true` behind production HTTPS;
`FREESIA_REFRESH_COOKIE_SECURE` can override it, while local HTTP
development/testing explicitly disables Secure. Login, refresh and
logout require `X-Freesia-CSRF: 1`; do not enable cross-origin credential access
to these endpoints.

The browser restores a valid session from the cookie and reloads account/menu
permissions. Only an explicit Access-expired response (`401` / `10002`) permits
one refresh and one continuation of the unexecuted request. Same-page callers
share refresh work; cross-tab authentication changes are coordinated with Web
Locks and ephemeral BroadcastChannel messages, not stored credentials. Use a
browser supporting Web Locks over HTTPS (or loopback HTTP in development).
Ordinary network errors, 503 and an uncertain refresh response do not
automatically replay business requests or clear login.
Confirmed session invalidation (`401` / `10003`) ends the affected browser
session. Logout is synchronized across tabs, not other devices.

Refresh/logout use `X-Freesia-Session` to select the expected session alongside
an authenticated cookie or Access proof; the session ID is not a credential.
If a strict one-use refresh commits but its replacement cookie is lost, signing
in again may be necessary. A late response can still overwrite a fixed-name
browser cookie; session selection prevents silently restoring another account,
not every cookie-availability failure.

Valkey is required at startup. Runtime failure keeps liveness available but
returns 503 for readiness and dependent requests; recovery is automatic. Probe
paths are `/actuator/health/liveness` and `/actuator/health/readiness`.

Offline IPv4/IPv6 location uses the two historical xdb files. Bundled
`ip2region/README.md` records their provenance, checksums and rights limitations;
third-party licenses are under `META-INF/licenses/`. Trusted local `file:`
resources can replace them through `freesia.iam.ip-location`. No automatic
download or update is performed.

### Connected workflows and demos

`/api/product` provides product information. After initialization, use dedicated test accounts to check password login and independent sessions, configure organizations, accounts, roles, menus and button grants, then verify grants and revocations in an existing session. Filter accounts by activity and correlate login and operation logs by session ID. Verification settings control password and MFA pauses and the error limit for email codes. See the [frontend regression steps](./freesia-web/README.md). The personal center, email and TOTP, file management and access logs are also connected, with their own configuration and permission requirements.

Dashboard metrics and tasks, notifications and chat are demos. Shortcut placeholders remain, and the holiday configuration is empty by default. Freesia does not offer self-registration.

### Files and storage

In **Storage management → Storage settings**, add a local, database, FTP, SFTP or S3-compatible target, test it and set it as the default. The test writes a temporary object, reads it back, compares the contents and removes it. It neither changes the default nor creates a managed file. Storage settings are shared: each action requires its own permission. Disabling the default clears it. Uploads require an enabled default. Changing the directory or switching targets affects new writes only; existing files retain their original locations. A default or referenced configuration cannot be deleted.

- **Local:** Enter a relative directory such as `uploads/photos`. The server uses `FREESIA_FILE_ROOT` (default `${user.home}/.freesia/files`), a private, writable directory reserved for the service account. When selecting a local default or changing its directory, the server checks whether it can write to or create the directory. A failed check leaves the previous settings in place. This check writes no files and does not replace the read/write test. Compose mounts the persistent `file-data` volume at `/var/lib/freesia/files`, outside the static site. All instances must share the same directory. Migrate and verify the contents before changing the deployment root. Back up both the volume and the database.
- **Database:** File content occupies space in the application PostgreSQL database, its WAL and backups. The server commits blocks of at most 256 KiB without holding a transaction while waiting for the entire upload. Files are unreadable until registration completes.
- **FTP:** Configure the host, port, username, password, absolute directory and active or passive mode. Allow the corresponding data connections. The server must support UTF-8 paths, binary transfer and `SIZE`. Plain FTP is unencrypted; use it only on a controlled network.
- **SFTP:** Provide the host, port, username, password and an absolute directory visible to that account. Verify the complete OpenSSH host public key (type and Base64 value) independently. Never enter a private key. A mismatch rejects the connection. FTP and SFTP require permission to create directories and write, read and delete files. Paths cannot contain `..` segments or wildcards.
- **S3-compatible:** Use a private bucket. Set the endpoint, region, bucket, optional prefix, access key pair and optional session token. Select path-style access if required. The endpoint excludes the bucket, path and signing parameters. Use HTTPS in production. MinIO has been tested; other providers may differ. Proxy uploads buffer 5 MiB parts. Allow bucket checks, object reads, writes, copies and deletes, and multipart upload and abort operations.

**Remote credentials:** Supply `freesia.file.credentials.current` (for example `v1`) and `freesia.file.credentials.keys.v1` (32 random bytes in standard Base64) on each instance. Compose mounts `file-keys` read-only at `/run/secrets/freesia-file/`. Use the property names as filenames and keep the values out of source code and the frontend. Local and database storage work without these keys. Configuration responses omit login identities and secrets. On the same endpoint, leave both fields blank to retain the pair, or supply both to replace it. Clear an S3 session token explicitly. A new endpoint or SFTP host key requires fresh credentials. New connections for the same configuration and endpoint use the current credentials, including for historical files. Other endpoints do not inherit them. To rotate deployment keys, distribute both versions to all instances, select the new version, then re-enter and verify credentials. Retain keys needed by historical locations and backups separately.

**Storage management → Files** filters by name, type, size and upload time. The server counts actual bytes and enforces `freesia.file.max-size` (`FREESIA_FILE_MAX_SIZE`), default `100MB` (100 MiB). Each independent upload creates a new record with the uploader and their organization at registration. Matching names or bytes never merge records, and transfers between organizations do not reassign earlier uploads. Query, upload, download (including preview), publish and delete each have their own permission.

Files start private. Publishing an individual file from its details allows anonymous reads through its link. Making it private again restores access checks on that same link but cannot recall downloaded copies. References such as avatars do not prevent authorized deletion. Batch deletion reports each outcome. Files with failed deletions cannot be read; retry after restoring storage. Storage operations and database changes are not atomic together. If a failed upload also fails to clean up, a separate `file:object:cleanup` audit entry identifies the storage object. If cleanup fails or an outcome is uncertain, verify file and object state before retrying.

**S3 direct transfer and download:** When S3 is the default, choose direct upload in the upload dialog or continue through the proxy. Both browser and backend must reach the signing endpoint. Restrict bucket CORS to the actual frontend origin and allow `PUT` with `If-None-Match` and `Content-Type`. The service must support conditional writes, ETag-conditional copies and presigned downloads. The browser does not send Freesia credentials to storage. Completion rechecks the uploader, permission, current destination, expiration, object and actual size. After “Upload failed”, selecting “Upload” sends the file again. If the site cannot confirm whether the upload succeeded, selecting “Retry” finishes the original request without resending the file or creating a second record.

Signed PUT and download URLs default to 30 minutes (`freesia.file.signature-seconds`, in seconds). A new download requires current permission. Making a file private or revoking access cannot recall existing signatures; anyone holding a valid URL can use or forward it. Do not log or share signed query strings. Reserve `.freesia-pending/` under each prefix for staging only. By default the backend checks once per minute, allows five minutes after expiration and retries failed cleanup. Pending cleanup keeps the configuration referenced. Configure lifecycle expiration on each current and historical staging prefix beyond the signing and maximum in-flight transfer windows. Set a separate policy to abort incomplete multipart uploads. Never expire registered objects with the staging policy.

**Recovery after a process exits:** Disable the target and pause uploads, avatar writes, probes and deletions for it on every instance. Verify that the previous processes have exited and no operations are in flight. Disabling a target alone is not sufficient. Run once with the same database, file volume and deployment settings:

```sh
java -jar freesia-admin/freesia-server/target/freesia-admin.jar reconcile-file-operations \
  --config-id="$CONFIG_ID" --confirm-writers-stopped
```

The command processes interrupted operations across that target’s location history only. It never infers process exit from age. `cleaned` counts unregistered objects removed. `retryable` counts interrupted deletions marked for an authorized administrator to retry in File management; these files stay unreadable. A nonzero `failed` count causes a nonzero exit. Check storage and audit records, restore access to the original location and rerun. Do not run concurrent recoveries or re-enable the target during recovery.

### Mail configuration, templates and records

In **Mail management → Mailbox groups**, create a group. Then create an SMTP account in **Mailbox settings** and assign it to the group. **Mail templates** and **Send records** are also under Mail management. The two connection modes are implicit TLS and mandatory STARTTLS; both verify the certificate and hostname. A designated account test submits once. “Accepted by SMTP” does not mean delivered to an inbox. Account, group and template operations require their own permission. Records require `system:mail-record:query` separately. Send records, the masked account security field and sign-in verification prompts show the first and last characters of the local part separated by five asterisks: `q_w` → `q*****w`, `user` → `u*****r`, `a` → `a*****a`. Domains remain complete and lowercase. Older records use the same display format. Independent random target codes distinguish identical masks. Masking does not prevent inference. Records keep no separate original-recipient copy, sent content, attachments or raw server responses. Retrying delivery is distinct from persisting an outcome; uncertain acceptance is never automatically replayed.

Open **More → View Template** to edit a custom mail body or inspect a read-only built-in. Grant `system:mail-template:query` for the list and preview, and `system:mail-template:editor` for the editor. Saving a body does not require metadata edit permission. Creating a template starts from the matching built-in; copying uses the saved source. Ordinary roles do not inherit the editor permission.

Supply `freesia.mail.credentials.current` (a version such as `v1`) and `freesia.mail.credentials.keys.v1` (a random 32-byte key in standard Base64) to the backend. Do not put keys in the repository or management UI. Compose mounts a project-local `mail-keys` volume read-only. Populate it with files of these names, or mount the files read-only under `/run/secrets/freesia-mail/`, with the corresponding values as their contents. Use `freesia.mail.owner-directory` on a private POSIX local volume shared by instances **on the same host** to attest a former process has exited. Compose provisions `mail-owner` for this purpose and enables JDK 25 native access for the OS `flock(2)` call; for standalone JVMs opt in with `--enable-native-access=ALL-UNNAMED`, otherwise no exit is inferred. The lock follows the open file description, not other readers of the same inode. Never unlink, copy, replace or restore this directory while a worker might still run. Absence of a worker, a lost connection or a different filesystem is not exit evidence; uncertain mail is not replayed. Without a key the application still starts, template previews and record queries work, but affected credentials cannot be encrypted or decrypted. For rotation, select a new current version, keep the old key while replacing credentials through the existing edit form, and remove it only after confirming replacement. Safeguard backup keys separately from the database. An unchanged password field preserves a credential only for the same authenticated endpoint; re-enter it when changing the host, port, TLS mode or login name.

Callers of `notification.api.MailSender` supply a purpose, `zh` or `en`, source and content or template input. A custom template overrides only the built-in for that purpose and language. There is no bulk-send or replay HTTP endpoint. IAM consumes this public API for security-email verification, email login, MFA and password recovery. Historical registration mail remains readable, but registration templates cannot be created or sent. Use a verified side database when continuing a retained development database onto the new baseline; preserve the old database and volumes, never rewrite Flyway history.

## Checks

```sh
make check
make check-test-docker
make check-commits BASE_REF=origin/main HEAD_REF=HEAD
```

Backend integration tests use temporary PostgreSQL/Valkey containers, not the local development database. They run under `test` except for explicit profile checks such as production documentation closure. Frontend checks include ESLint, TypeScript and a production build.

Security HTTP regressions exercise audit rollback when disabling TOTP, MFA account lifecycle operations, and password or factor changes while a verified login awaits activation. They check both Access and Refresh revocation, retained factors and recovery codes, and unrelated sessions through public APIs.
Lifecycle coverage verifies fresh MFA login while an account is abnormal and checks that re-enabling an account preserves its factors without restoring old Access, Refresh, or pending challenges.
Response-loss regressions discard committed binding and recovery-code responses at an HTTP proxy, then verify that replay cannot retrieve the codes and a fresh authenticator proof can replace them. Administrator reset regressions pause Valkey after authorization for email-only and combined MFA accounts, check that no credentials escape during the outage, and verify recovery and explicit reset without restoring old sessions.
Email regressions cover administrator changes and clears, owner activation, password sign-in and MFA while pending, code expiry in Valkey, and single consumption under concurrent direct logins.

Two JVMs share PostgreSQL and Valkey in the verification tests. Extending the password window retains earlier failures. Lowering the MFA limit pauses verification on both instances; raising it allows a pending challenge to finish. Changing the email code limit on one instance counts previous errors on the other, and raising the limit cannot restore an invalidated code. The test waits for both clients to be ready, then submits two different challenges for the same TOTP binding and time step. One succeeds and the other returns a replay error.

## Documentation

- [Frontend development](./freesia-web/README.md)
- [Development specification](./specs/DEVELOPMENT_SPEC.md)
- [Commit specification](./specs/COMMIT_SPEC.md)
- [PR workflow](./specs/PR_SPEC.md)
- [Contributing](./CONTRIBUTING.md)

## License

See [backend LICENSE](./freesia-admin/LICENSE) and [frontend LICENSE](./freesia-web/LICENSE). Frontend builds include `LICENSE.txt`.
