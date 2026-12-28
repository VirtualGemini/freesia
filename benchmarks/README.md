<h1 align="center">Freesia · Benchmark datasets</h1>
<p align="center">English | <a href="./README.zh-CN.md">简体中文</a></p>

Generate synthetic data against the repository's [English](../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) or [Chinese](../freesia-admin/freesia-system/src/main/resources/db/migration/zh/V1__create_product_schema.sql) V1 schema. **A verified row count is not a performance result.** These commands do not time SQL or send HTTP traffic.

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

Each run uses one PostgreSQL 18.4 container (2 CPUs, 768 MiB), a private anonymous volume and a Unix socket. No network, published ports, external DSNs or application volumes. Failed runs are discarded. After an interrupted session, find the ID in `docker ps --filter label=org.freesia.benchmark=dataset` (the suffix of `freesia-bench-…`). Cleanup checks both the name and label.

## Scale and verification

- `SCALE` counts **only** `freesia.sys_api_log` rows: `10k`, `100k`, `1m`, `10m`, `100m`. For one million or more, use an approved isolated host and set `CONFIRM_LARGE` to the same scale. CI uses only `10k`.
- `INDEX_BUILD=during` maintains indexes throughout loading (default through `10m`). `INDEX_BUILD=after` (default at `100m`) builds secondary API log indexes after loading to reduce random writes. The primary key, constraints and WAL remain enabled. The runner verifies the V1 index definitions, comments and availability before reporting. Use the same `index_build` for comparisons: index density can differ. Neither loading time is a write benchmark.
- Before loading, both the checkout filesystem and Docker data volume must have 2 GiB plus 2,048 bytes per API row free (~193 GiB for `100m`). This is a planning floor, not a storage cap. Measure a smaller profile first; budget separately for snapshots and concurrent workloads.
- Seed 42, UTC window `[2025-09-03, 2026-01-01)`. The final day and the busiest account each cover 20% of events, 5% are anonymous and 0.1% fail. Equal timestamps cross a 20-row page boundary. The verifier compares ordered IDs from offset and cursor queries.
- Separate controls include 20 organizations, disabled accounts (10%, capped at 100k), login and operation logs, file metadata and mail messages (each 10%, capped at 1m). Mail includes retries and multiple recipients. No real files, email or login credentials are used.

Inspect `benchmarks/reports/<run-id>.json` for the commit, dirty flag, SQL input and page fingerprints, image, counts, checks, table and index sizes and WAL generated. WAL volume is cumulative, not peak disk usage. Compare clean revisions and identical profiles; the SQL fingerprint includes the selected migration. Local reports are ignored by Git.
