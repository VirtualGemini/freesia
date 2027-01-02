<h1 align="center">Freesia · SQL & HTTP benchmarks</h1>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

Generate synthetic data against the repository's [English](../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) or [Chinese](../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql) V1 schema. **A verified row count is not a performance result.** Use `benchmark-sql` for database statements and `benchmark-http` for authenticated requests.

## Run

From the repository root with Git, Make, Python 3.9+ and a local Docker engine:

```sh
make benchmark-smoke                    # 10,000 API logs; automatic cleanup
make benchmark-smoke BENCH_LANGUAGE=zh
python3 -m unittest discover -s benchmarks -v
```

To inspect a dataset, retain a fresh instance and then remove it by its printed run ID:

```sh
make benchmark-prepare SCALE=100k
make benchmark-clean RUN=YOUR_RUN_ID
```

Each offline dataset uses one PostgreSQL 18.4 container (2 CPUs, 768 MiB), a private anonymous volume and a Unix socket. No network, published ports, external DSNs or application volumes. Failed runs are discarded. After an interrupted session, find the ID in `docker ps --filter label=org.freesia.benchmark=dataset` (the suffix of `freesia-bench-…`). Cleanup checks both the name and label.

## Scale and verification

- `SCALE` counts **only** `freesia.sys_api_log` rows: `10k`, `100k`, `1m`, `10m`, `100m`. For one million or more, use an approved isolated host and set `CONFIRM_LARGE` to the same scale. CI uses only `10k`.
- `INDEX_BUILD=during` maintains indexes throughout loading (default through `10m`). `INDEX_BUILD=after` (default at `100m`) builds secondary API log indexes after loading to reduce random writes. The primary key, constraints and WAL remain enabled. The runner verifies the V1 index definitions, comments and availability before reporting. Use the same `index_build` for comparisons: index density can differ. Neither loading time is a write benchmark.
- Before loading, both the checkout filesystem and Docker data volume must have 2 GiB plus 2,048 bytes per API row free (~193 GiB for `100m`). This is a planning floor, not a storage cap. Measure a smaller profile first; budget separately for snapshots and concurrent workloads.
- Seed 42, UTC window `[2025-09-03, 2026-01-01)`. The final day and the busiest account each cover 20% of events, 5% are anonymous and 0.1% fail. Equal timestamps cross a 20-row page boundary. The verifier compares ordered IDs from offset and cursor queries.
- Separate controls include 20 organizations, disabled accounts (10%, capped at 100k), login and operation logs, file metadata and mail messages (each 10%, capped at 1m). Mail includes retries and multiple recipients. No real files, email or login credentials are used.

Inspect `benchmarks/reports/<run-id>.json` for the commit, dirty flag, SQL input and page fingerprints, image, counts, checks, table and index sizes and WAL generated. WAL volume is cumulative, not peak disk usage. Compare clean revisions and identical profiles; the SQL fingerprint includes the selected migration. Local reports are ignored by Git.

## Measure API log queries

Use macOS or Linux. Replace `YOUR_RUN_ID` with the ID printed by prepare. Clean up the retained run even after a failed measurement.

```sh
make benchmark-prepare SCALE=10k
RUN=YOUR_RUN_ID
make benchmark-sql RUN="$RUN" CASE=latest CLIENTS=8 TRANSACTIONS=125
make benchmark-sql RUN="$RUN" CASE=detail BENCH_CACHE=restart
python3 benchmarks/sql_runner.py "$RUN" --case failureMiss --case failureDay --compare-baseline
make benchmark-clean RUN="$RUN"
```

[Scenarios](./queries.py) mirror the SQL in `LogQueries` and `LogConditions`, not the Java call path. Update them together. Omit `CASE` to run every available scenario.

| Purpose | CASE |
| --- | --- |
| Detail, latest page, next page across a timestamp tie | `detail`, `latest`, `cursor` |
| Hot account, one organization, empty scope | `hot`, `organization`, `denied` |
| Final day, cross-month | `recent`, `crossMonth` |
| Failure alone, with HTTP 500, also with business code 500 | `failure`, `failureStatus`, `rare` |
| Failure with HTTP 503 (no match), final-day failure with HTTP 500 | `failureMiss`, `failureDay` |
| Trace ID hit / miss, session ID | `trace`, `none`, `session` |
| URI substring, no matches / all rows | `textMiss`, `textMatch` |
| Numbered jumps | `half`, `p90` (90% depth), `last`, `offset800k` (1m+ only) |

The runner rechecks the manifest and live fixture. It verifies IDs, order and total before timing. Each list uses a 20+1 page, exact count and the complete single-snapshot query. **Never sum the separate timings.** The separate JSON EXPLAIN includes buffers and temporary blocks.

For jumps, `page` is a forward-only diagnostic without a total. Only `full` uses the exact count to select keys from the nearer end.

On the first page, substring, trace ID, session ID, result, HTTP status and business code filters reuse the page count only when there is no 21st row. Otherwise the query still counts all matches. At 100k, `failureDay` matches exactly 20 rows. Use `--compare-baseline` to compare complete statements (`full` and the previous `baseline`), not isolated parts.

- Use `CLIENTS=1` (default), then 8 and 32. Each of three rounds runs `TRANSACTIONS` per client (1–1,000; default 1) over a local read-only socket, simple protocol. Start small: a statement times out at 150 s, a pgbench process at 900 s.
- `BENCH_CACHE=warm` runs one unmeasured transaction per client before the three rounds. `restart` restarts only the fixture before each round and measures one transaction per client. This does **not** flush host caches.
- In `reports/<run>-sql-<UTC>.json`, use only complete runs. Each round includes TPS excluding initial connection, sample count and nearest-rank latencies. P95 needs 100 samples, P99 needs 1,000; otherwise the field is null. Never average percentiles. Available cgroup counters cover both PostgreSQL and pgbench; memory peak is for the cgroup lifetime, not the round.
- Failures or incomplete logs stop the run. CI checks correctness on 10k, not speed. Keep hardware, clean revisions, index build, client count and cache mode fixed for comparisons. These are repeated fixed inputs, not HTTP latency or mixed-load capacity.

## Explain the HTTP log lists

On a retained fixture, run `python3 benchmarks/sql_runner.py "$RUN" --suite log-plans` before cleanup. Repeat `--case` to select lists. See the [10k plan rehearsal](./evidence/log-plans-10k.md) and [10m SQL findings](./evidence/log-plans-10m.md).

- Unlike the simple-protocol suite, [these probes](./log_plans.py) bind the [HTTP time window and filters](./http_cases.py), cursor, limit and offsets. They check the 20+1 rows and exact total against an independent offset query and the verified fixture. A numbered `page` supplies that known total **only for diagnosis** so both directions remain available. Only `full` shows what actually ran together.
- Per list: page, count and full, each under forced custom and generic PostgreSQL plans. Each read-only session executes the prepared statement once for correctness and once for JSON EXPLAIN ANALYZE. Check `Actual Loops` before attributing work; zero means skipped. Use root shared hits + reads for logical block visits. Never add nested counters or subtract independent timings.
- Inspect only complete reports. No pgbench rounds, automatic JDBC plan selection, HTTP traffic or latency verdict. The historical filter is a benchmark input, not the UI default.

Replay a saved report offline with `python3 benchmarks/log_costs.py REPORT.json`. The [query cost analysis](./evidence/log-query-costs.md) separates the full count from all other shared visits in the same statement. A skipped count costs zero even if the standalone count probe was expensive.

Add `--buffers` to [split hits and reads](./evidence/log-buffers-10m.md) for the full statement, count and remaining work. Shared reads are not a measure of physical disk traffic.

Run `python3 benchmarks/log_residency.py --scale 100k` (default: 10k rehearsal) to [compare shared buffer budgets](./evidence/log-residency-100k.md). Requires Docker with cgroup v2. One disposable cluster restarts at 2, 16, 16 and 2 MiB. In `benchmarks/reports/*-log-residency.json`, require `complete` and check `matched` per comparison. Plan reads and 40-call batch costs are separate measurements, not HTTP percentiles.

## Observe JDBC plan reuse

Run `python3 benchmarks/failure_reuse.py` for 10k rows or add `--scale 100k` for the [combined failure study](./evidence/failure-reuse-100k.md). Requires JDK 25, pgJDBC 42.7.15 in the default local Maven cache and Docker access to `eclipse-temurin:25-jre-alpine`.

After socket-only loading, a temporary Java client shares the offline database's loopback. No ports are published. The runner replaces only its disposable fixture between controls and removes both containers. Inspect complete `benchmarks/reports/*-failure-reuse.json` files for actual plans and counter deltas, not timing.

## Screen a failure-only time index

With the same JDBC prerequisites, run `python3 benchmarks/failure_index.py` (10k) or add `--scale 100k`. Run `python3 benchmarks/failure_index_writes.py` separately for rotating write controls on a fresh 10k fixture. Neither command accepts a target database or keeps the temporary cluster.

See the [read and write results](./evidence/failure-index-100k.md). In `benchmarks/reports/*-failure-index*.json`, check `complete` before comparing paired calls or individual write rounds. Completion verifies execution, not acceptance.

## Check a single-column log time index

Run `python3 benchmarks/log_time_index.py --scale 100k` (default: 10k) to [compare the same lists before and after adding a time index](./evidence/log-time-index-100k.md). Four disposable databases run in sequence. In `benchmarks/reports/*-log-time-index.json`, check `complete` before `passed`. The comparison measures shared block visits, not latency.

## Separate log maintenance effects

Run `python3 benchmarks/log_maintenance.py --scale 100k` (default: 10k) to [compare ordered inserts and historical backfill](./evidence/log-maintenance-100k.md) before and after deletion. Each disposable fixture supplies independent copies for no maintenance, ANALYZE, VACUUM and both. Require `complete` in `benchmarks/reports/*-log-maintenance.json`. The results measure query work, not maintenance cost or latency.

## Screen daily log summaries

Run `python3 benchmarks/slice_summaries.py --scale 100k` with the JDBC prerequisites above (default: 10k). It uses only a disposable fixture. In `benchmarks/reports/*-slice-summaries.json`, require `complete` before interpreting `passed`. The [static read comparison](./evidence/slice-summaries-100k.md) includes raw tails, detail lookups and separate build costs, not write maintenance.

Compare routing rules offline with `python3 benchmarks/slice_routing.py REPORT.json` on a complete saved report. The [routing analysis](./evidence/slice-routing-100k.md) counts fallback as zero savings, not a passing target.

## Check URI first pages

Run `python3 benchmarks/uri_scan.py` on a disposable 10k fixture or add `--scale 100k` to reproduce the [URI window comparison](./evidence/uri-scan-100k.md). The runner marks a few URIs for boundary cases and removes its own fixture. Inspect only complete `benchmarks/reports/*-uri-scan.json` reports. Completion verifies results, not performance.

Run `python3 benchmarks/uri_cover.py --scale 100k` (default: 10k) to [separate the effects of fetching keys first and adding a covering index](./evidence/uri-cover-100k.md). Two disposable databases run in sequence. In `benchmarks/reports/*-uri-cover.json`, check `complete` before reading each pair’s `passed` flag. This compares shared block visits, not latency.

## Compare filter plans and index costs

```sh
python3 benchmarks/filter_runner.py codes --scale 100k --clients 8 --transactions 15
python3 benchmarks/filter_runner.py uri --scale 100k --clients 8 --transactions 15
```

Each [trial](./filter_runner.py) creates a fresh offline fixture (`10k` or `100k`, `after`) and discards it before the next one. No run ID or external database is accepted. The runner checks ordered rows and exact totals against the current query before timing each trial. The example gives 120 samples per round, enough for SQL P95, not P99.

- `codes`: compare the current first page with a window count on V1, then run the current query with a composite index or a failure-only partial index. Inspect `bound_plans` for forced custom and generic plans on the same failure filter. These are diagnostics, not the JDBC driver's actual plan choices.
- `uri`: compare literal substring and LIKE on V1, then the **same LIKE** with a trigram GIN index. Only this disposable fixture enables `pg_trgm`. [Fixed search terms](./filter_queries.py) contain no wildcards; this does not establish equivalence for arbitrary user input.

In complete `reports/*-filters.json` files, compare plans and warmed pgbench rounds separately from writes. `build` records ordinary index creation time, WAL and size, plus table locks held before commit, not online migration downtime. After one checkpoint, `writes` replays three consecutive 10,000-row batches with fresh IDs and traces. Compare the same batch number across trials: table growth and full-page writes affect later batches. WAL deltas cover the cluster. This single-writer probe does not measure sustained or mixed-load throughput.

Run `python3 benchmarks/uri_costs.py REPORT.json` on a complete URI report to [review the three plans per term and paired writes offline](./evidence/uri-costs-100k.md). The reviewer reports GIN use only for scans that actually ran. SQL P95 is unavailable below 100 samples per round.

## Measure authenticated HTTP queries

Run from a clean checkout. No local k6, Node installation, retained dataset or running application is needed.

```sh
make benchmark-http                                          # 10k, all available cases
make benchmark-http SCALE=100k INDEX_BUILD=after BENCH_LANGUAGE=zh CASE=cursor CLIENTS=8 TRANSACTIONS=125
```

The [runner](./http_runner.py) builds the backend from this checkout. It starts PostgreSQL 18.4 and the test-profile backend (each 2 CPUs, 768 MiB), Valkey 8.1.6 (1 CPU, 128 MiB) and k6 1.6.1 (1 CPU, 256 MiB) on an internal Docker network. No host ports, external targets or shared volumes. Flyway and `bootstrap-admin` run before loading. Only the disposable database starts with a 365,000-day cleanup threshold to retain the historic fixture. The scale, space and confirmation rules above apply.

- [Preflight](./k6/preflight.ts) creates a reader via HTTP. Verify anonymous 401, 403 before granting access, then global API log access but no operation log access. SQL includes additional scope and filter combinations; the [HTTP case list](./http_cases.py) is separate. All lists use the fixed historical window to exclude live traffic.
- Each case gets one untimed request per virtual user, then three [fixed-work rounds](./k6/trial.ts). Use 1, 8 or 32 clients, 1–1,000 requests each (both default to 1). Each round shares one fresh reader session. Login and fetching the real cursor are outside timing. Each HTTP request has a 150 s timeout and each measured round a 15 min limit.
- Every sample checks HTTP and business status, ordered IDs, event results and, for lists, page metadata and exact total against [independent SQL](./http_cases.py). Log routes exclude recursive access logging. Filtered queries and details must each commit one successful operation audit with a distinct trace. Errors, missing or dropped iterations and audit mismatches invalidate the run.
- Use only complete `reports/<run>-http.json` files. Latency is k6 response duration (send, wait, receive), not connection setup, proxy or browser time. Throughput uses scenario start through final validation. k6 trend percentiles use the same sample floors as SQL, not its nearest-rank estimator. CPU counters include setup; memory peaks cover container lifetime. A completed run is not a capacity or latency pass. Compare deep jumps separately; never average percentiles.

The runner removes its own containers, anonymous volumes and network on exit. After a hard kill, inspect `docker ps -a --filter label=org.freesia.http=freesia-http-<run>` and the matching network. Remove only verified resources of that run, including anonymous volumes. Keep reports and credentials local.

## Measure sent message pagination

```sh
make benchmark-prepare SCALE=100k INDEX_BUILD=after
RUN=YOUR_RUN_ID
python3 benchmarks/sql_runner.py "$RUN" --suite mail --compare-baseline --clients 8 --transactions 125
make benchmark-clean RUN="$RUN"
python3 benchmarks/http_runner.py --suite mail --scale 100k --clients 8 --transactions 40
```

The `100k` fixture contains **10,000 messages**, not 100,000. Every tenth message has two recipients and every twentieth has a retry. No mail is sent. Use `--case` to select the first page (`mailFirst`), next page (`mailNext`), numbered jumps (`mailHalf`, `mail90`, `mailLast`), continuation after 90% (`mailContinue`), sender filter (`mailSender`) or no matches (`mailEmpty`).

- [SQL](./mail_queries.py) compares complete statements with exact totals. Where the query changed, `baseline` uses forward OFFSET. Cursor queries fetch one extra message. The [independent reference](./mail_records.py) checks message order, latest sender, attempt count and ordered masked recipients outside timing.
- HTTP obtains the previous page's cursor before timing, checks permissions and validates each response and its asynchronous access log. These are diagnostic runs: there is no mail latency budget, and 320 samples per round do not establish P99.

## Measure brand and template reads

```sh
make benchmark-hot BENCH_LANGUAGE=zh CLIENTS=8 TRANSACTIONS=125
python3 benchmarks/http_runner.py --observe --case latest --case cursor --clients 8 --transactions 125
```

The [hot suite](./hot_reads.py) uses only the 10k fixture. Compare anonymous branding (`brand`), login template detail (`builtin`), all built-ins (`catalog`), one language (`localized`) and an empty custom list (`custom`). Preflight sets distinct product names, grants only template queries and checks denial of brand administration. Validate template identities, subjects and language against the shipped catalogs. Each probe and timed request must have a matching asynchronous access log with a distinct trace.

- After checking that login alone reads no brand, run three isolated single requests per case before timing. For the database-enforced singleton, `serial` reports SELECT calls per probe and the duplicate share `sum(max(calls_i - 1, 0)) / sum(calls_i)` (null if none). This is not a latency saving. Concurrent totals cannot identify per-request duplicates or infer general keys from normalized SQL.
- [Observation](./http_metrics.py) is automatic for hot reads and optional for logs. Only the isolated stack enables statement statistics and Actuator metrics. Hot rounds record singleton calls, shared blocks and execution time. The application-wide `gc_pause` reports JVM pause count and cumulative milliseconds per window, not pauses attributable to a particular request. Hikari acquisition time includes more than queueing. PostgreSQL samples active TCP sessions and lock waits at 100 ms intervals plus polling cost. No active samples means null; zero observed waits does not rule out contention. Windows include setup and may include audit or background work. Compare like instrumentation only.

## Compare mixed reads with and without business writes

```sh
python3 benchmarks/http_runner.py --suite mixed --language zh
python3 benchmarks/http_runner.py --suite mixed --scale 100k --index-build after --seconds 50
python3 benchmarks/http_runner.py --suite mixed --scale 100k --index-build after --seconds 50 --writes
```

The [constant-rate profile](./mixed_reads.py) schedules 20 starts/s: first page 5, detail 4, cursor 3, hot account, final day, combined failures and no match 2 each. Each [k6 stream](./k6/mixed.ts) has four dedicated virtual users and a staggered start. Requests do not wait for previous responses to schedule the next arrival. One 5 s warmup precedes three rounds of 10–600 s each (default 10). Each round gets a fresh reader session and real cursor outside timing. Reads still write operation audits.

With `--writes`, a separate session and four additional VUs create two disabled mail groups per second through the real HTTP API. The seven read rates stay unchanged. The writer has only the create permission. No mail is sent. Including warmup, constant-rate runs create at most 3,610 groups in the disposable database.

- [Reconciliation](./mixed_writes.py) runs after warmup and each round. Each returned UUID and trace must match the committed group, creator, operation audit and POST access log. Only asynchronous access logs may arrive late (up to 10 s). Never retry writes. Only aggregate metrics are saved for `createGroup`, never receipt IDs.
- Run the last two commands sequentially with the same clean revision, fixture, hardware and duration. Compare corresponding rounds per read stream; report write latency and throughput separately. This measures one configuration command, not general write capacity.
- In `reports/*-http.json`, inspect `warmup` separately from `results[].cases`. Compare planned starts with completed iterations, HTTP requests and validated successes per second. All three rates use the full window, extended through the last validation if needed. P95 requires 100 samples and P99 requires 1,000 **per stream per round**. The 50 s example supports P95 only.
- Missing or extra requests, dropped iterations, timeouts, other HTTP failures, invalid responses and mismatched audit counts invalidate the run. Missing k6 cgroup counters, CPU throttling, CPU usage or lifetime peak memory at 90% of the limit, or a start delay of 100 ms or more also stop the run. These checks cannot rule out host contention.
- Observation includes setup. PostgreSQL reports the oldest sampled open transaction in milliseconds, including idle transactions, not the duration of every transaction. This is not the fixed-concurrency v1 test below. A complete report is not a capacity verdict.

### Compare mixed writes with and without archiving

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --archive control
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --archive run
```

Run sequentially on the same clean revision and hardware. Match the dataset hash, language, scale, index build, profile and resource limits. Both arms add [three older UTC days](./datasets/archive.sql) of 30,001 API logs each **in addition to** the primary scale. The dataset statistics describe the primary fixture before this addition. Foreground queries still cover September–December 2025 only. Both arms use the built-in PostgreSQL storage target and the same separate account with only API log query and archive permissions.

- Only `run` submits one archive at +1 s in each measured round, never in warmup. A dedicated k6 user submits it via HTTP without retries. The regular worker processes August 1, 2 and 3, 2025 respectively by **creation time**. The submission is outside foreground rates. Allow up to 30 s of additional polling after foreground reconciliation.
- [Checks](./mixed_archive.py) match the submission trace, manual and system audits, source digest, coverage and ordered events in all 31 ZIP parts per round, including object and manifest checksums. Control must produce no archives. No online rows are removed.
- Compare each stream across whole rounds. In `results[].archive`, distinguish `queue_ms` from `running_ms`. Both `overlapping_reads` and `overlapping_writes` must be positive: these count this round’s operation audit transaction starts within the worker interval, not requests in the queue. A brief overlap does not establish tail latency during archiving, sustained capacity or cleanup performance.

### Compare mixed writes with and without scheduled cleanup

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --cleanup control
python3 benchmarks/http_runner.py --suite mixed --writes --scale 100k --index-build after --seconds 50 --cleanup run
```

Use the same revision, hardware, dataset hash and UTC schedule date. Run sequentially, separately from `--archive`. Both arms enable PostgreSQL commit timestamps and add [96,005 older API logs](./datasets/cleanup.sql) outside the primary scale. The minimum and default window here is 20 s.

- After the first committed group creation in each measured round, the [runner](./mixed_cleanup.py) resets the last completed schedule date in the disposable HTTP database only. This simulates a missed 03:00 UTC run without changing clocks. Retention stays at 180 days. The cleanup age must be strictly greater and places the cutoff at 03:00 UTC on August 2, 3 and 4, 2025 respectively. Avoid crossing 03:00 UTC during the experiment.
- Both arms require the regular worker to advance the watermark (up to 30 s of extra polling). Cleanup is disabled in `control`. In `run`, the worker alone deletes 32,001 rows per round: 32 full batches and one single-row tail. No automatic archiving. Check every system receipt, the three primary log counts and ordered digests of retained cohorts. Rows created exactly at and one microsecond after the cutoff must survive even though their event times precede it.
- In `results[].cleanup`, `cycle_ms` includes gaps between polls; `batch_ms` sums deletion transactions from start to commit, not just DELETE statements. Count foreground operation audit starts in each interval separately. Require both reads and writes during the cycle and at least one read **or** write inside a batch. Zero `batch_writes` means no direct write overlap was observed. Whole-round percentiles are not cleanup-only latency or capacity estimates.

### Diagnose recovery after sustained load

```sh
python3 benchmarks/http_runner.py --suite mixed --writes --recovery --language zh
python3 benchmarks/http_runner.py --suite mixed --writes --recovery --scale 100k --index-build after --seconds 50
```

Run separately from archive and cleanup. After a 5 s warmup, each of three rounds has [seven continuous windows](./mixed_recovery.py). `--seconds` is **per window** (10–90, default 10). The second command schedules 350 s and 13,200 requests per round. This is a bounded probe, not a search for the breaking point.

| Window | Baseline | Step | Peak | Hold | Recovery 1–3 (each) |
| --- | ---: | ---: | ---: | ---: | ---: |
| Reads/s | 20 | 40 | 60 | 60 | 20 |
| Writes/s | 2 | 4 | 6 | 6 | 2 |

- One [k6 schedule](./k6/steps.ts) per stream, four VUs each, `GOMAXPROCS=1`. Unlike constant-rate runs, streams start together with the first arrival one interval in. Steps share sessions and a cursor. No pause, restart or audit query between windows. Check receipts after each round, including up to 6,490 group creations across the run with warmup.
- Use `results[].windows[].cases` for individual streams. Attribute requests to scheduled starts, including the right boundary. Rates include each window's drain; these durations can overlap. Compare counts with round totals. Dropped iterations invalidate the entire series: their stream is known but later window assignments are unreliable. Generator checks still apply. CPU, connection pool and database observations cover the **whole round**, including setup.
- `results[].recovery` uses only the seven read P95 references below. Dirty inputs or any missing read P95 mean `insufficient`; use at least 50 s for 100 samples in every stream. `first_exceedance` identifies a window, not an exact instant. A high baseline, no exceedance or a hold already within the references cannot establish recovery.
- Only a healthy baseline followed by an exceedance in the hold can qualify. Require two consecutive clear windows after reducing load with no subsequent relapse. `confirmed_after_ms` measures from the planned reduction through the second clear window, including outstanding validations; otherwise it is null. This is confirmation at window resolution, not a write or P99 budget, fixed-concurrency acceptance or proof of capacity.

## HTTP latency budgets · v1

[Targets](./http_budget.py) in milliseconds, not measured capacity. Use a clean revision, fixed resources, warmup, 8 clients and three rounds of at least 1,000 requests **each per case**. Lists return up to 20 rows with an exact total.

| Case | P95 | P99 |
| --- | ---: | ---: |
| Public brand | 100 | 200 |
| Log detail and all template cases | 150 | 300 |
| First page and cursor continuation | 300 | 600 |
| Hot account | 400 | 800 |
| Time ranges | 500 | 1,000 |
| Combined filters and no matches | 600 | 1,200 |
| Deep jumps, evaluated separately | 1,500 | 3,000 |

In a complete report, `latency_budget.cases` compares both tails per round in order: `within`, `exceeded` if either limit is exceeded, or `insufficient` for dirty inputs, different concurrency or too few samples. Never average rounds. A small fixture only validates the tool. Capacity claims require all relevant cases at both 10m and 100m on the same revision and hardware with `INDEX_BUILD=after`, plus separate mixed-load validation.

### Reproduce and review the v1 baseline

Run in a **clean checkout** of `bcf22ce450575fd3a12aabc903ed75918c3a0053` (#112). Run the two 10k rehearsals sequentially. Keep the JSON files local.

```sh
python3 benchmarks/http_runner.py --suite logs --scale 10k --language en --index-build after --observe --clients 8 --transactions 125
python3 benchmarks/http_runner.py --suite hot --scale 10k --language en --index-build after --observe --clients 8 --transactions 125
```

From the checkout containing the [offline reviewer](./http_baseline.py), supply each report path, the expected suite and the pinned revision:

```sh
BASE=bcf22ce450575fd3a12aabc903ed75918c3a0053
python3 benchmarks/http_baseline.py LOGS_REPORT.json --suite logs --scale 10k --revision "$BASE"
python3 benchmarks/http_baseline.py HOT_REPORT.json --suite hot --scale 10k --revision "$BASE"
```

The reviewer checks fixture fingerprints, service limits, complete case and round coverage, audit counts and v1 comparisons. It rejects incompatible evidence but **prints valid over-budget rounds**. Compare unrounded values; Markdown rounds to two decimals. Record hardware, image IDs and resource observations separately. A report cannot prove host isolation.

- **10k:** 13 log cases and 5 hot cases, 54,000 timed requests. This tests the procedure, not capacity.
- **10m and 100m:** only with separate approval, use the logs command with matching `--scale` and `--confirm-large`, then review at that scale. Each requires 14 cases including `offset800k` (42,000 timed requests). Hot reads stay at 10k. Keep timeouts and incomplete runs visible; never replace them with a smaller successful subset.
- Investigate budget misses with database and runtime diagnostics. Block counts alone do not establish a user-visible regression. Preserve exact pagination, authorization and audit checks. Evaluate mixed load separately.

### Interrupted runs

[10m diagnostic, 2026-12-31](./evidence/http-v1-10m.md): 18 of 42 rounds completed. First page, cursor and hot account exceeded v1 in all three rounds. Detail, recent and cross-month reads stayed within both limits. The combined failure filter hit the 15-minute limit with 185/1,000 completed, 807 dropped and 8 unaccounted for. The final 23 rounds did not start. **No capacity claim.**

For a report ending in `InvalidTrial`, append `--diagnose-interruption` to the offline review command with the matching scale. It prints only earlier audited rounds and the rejected trial counts, then exits **1**. The default reviewer still rejects incomplete runs without printing a table.

### Collect later log cases after a timeout

[10k rehearsal on #115](./evidence/http-v1-10k-rehearsal.md): all 54 rounds passed strict review and stayed within v1. No real timeout occurred. The interrupted 10m run remains incomplete.

[10m timeout diagnostic on #115](./evidence/http-v1-10m-timeouts.md): all 14 cases started. Of 42 rounds, 12 stayed within v1, 21 exceeded it, 3 timed out and 6 were skipped. The combined failure filter and both URI searches timed out. All 477 starts in those rounds had successful audits. **Strict review rejected the run.**

[Round costs and shared limits](./evidence/http-round-costs-10m.md): run `python3 benchmarks/http_round_costs.py REPORT.json --scale 10m --revision COMMIT` on a saved observed log report. Use its scale and full runner commit. The table compares CPU, throttling and pool acquisition with each round’s v1 gap. Incomplete reports exit **1**; invalid reports exit **2**. This does not replace strict review.

[Can identical reads share one statement?](./evidence/log-coalescing.md) Run `python3 benchmarks/log_coalescing.py` offline to compare synthetic arrival orders and wait limits. The table bounds list statements, not HTTP latency or observed duplicate rates.

On a **new clean revision** containing this option, append `--continue-on-timeout` to the logs runner command above. Rehearse at 10k first. Use that revision for review; do not splice results into the #112 baseline. Default runs still stop on the first invalid round.

- Only a measured 15-minute limit with consistent k6 counts and no validation errors qualifies. The runner waits for a distinct successful operation audit for **every started request**, including interrupted ones (150 s polling deadline). It then skips the remaining rounds of that case without retrying and warms the next one. Preflight, warmup, request, audit and process failures still stop the run.
- Any such timeout leaves `complete: false`, no suite budget and a nonzero exit. If traversal finishes, `--diagnose-interruption` checks every slot in the full report, lists timeouts and skips separately, and prints comparisons only for fully audited rounds (exit **1**). An audit confirms server work, not a completed client response.
