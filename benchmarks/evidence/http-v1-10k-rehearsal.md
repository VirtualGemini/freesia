# HTTP v1 · 10k rehearsal with timeout handling · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md)

**54/54 rounds within budget.** The [strict reviewer](../http_baseline.py) verified 39,000 log requests against operation audits and 15,000 hot reads against access logs. No errors, drops, timeouts, skips or retries. The highest round P95 was 32.55 ms (`textMatch`); the highest P99 was 77.67 ms (`localized`).

**What this verifies:** enabling `--continue-on-timeout` preserved normal log collection and strict review on this run. No round reached 15 minutes, so this did not exercise audit draining or continuation after a real timeout. The `rare` filter matched 10 records here, versus 10,000 in the [interrupted 10m run](./http-v1-10m.md). These results neither complete that run nor establish capacity. The 10k fixture does not include `offset800k`.

## Reproduce

Run the suites sequentially from the clean #115 revision below, each with its own disposable stack. Use the JSON path printed by each invocation for the corresponding review.

```sh
BASE=32aedec9cc729a1011cc56fd0fac2ae55b398dc3
python3 benchmarks/http_runner.py --suite logs --scale 10k --language en --index-build after --observe --clients 8 --transactions 125 --continue-on-timeout
python3 benchmarks/http_baseline.py LOGS_REPORT.json --suite logs --scale 10k --revision "$BASE"
python3 benchmarks/http_runner.py --suite hot --scale 10k --language en --index-build after --observe --clients 8 --transactions 125
python3 benchmarks/http_baseline.py HOT_REPORT.json --suite hot --scale 10k --revision "$BASE"
```

- English V1, seed 42, secondary indexes built after loading. Both runs passed all 16 dataset checks and authorization and response preflight. Log lists checked ordering, exact totals and 20-row pagination against the [SQL reference](../http_cases.py).
- Eight clients, one warmup per client per case, three rounds of 1,000 requests per case. Elapsed time including setup and teardown: about 95 s for logs and 45 s for hot reads. Warmups and 15 additional serial hot probes are excluded from the tables.
- Linux/arm64 Docker engine, 2 shared CPUs and 3.83 GiB RAM, existing test services running. PostgreSQL 18.4 and Admin each capped at 2 CPUs / 768 MiB, Valkey 8.1.6 at 1 CPU / 128 MiB and k6 1.6.1 at 1 CPU / 256 MiB.

## Per-round results

### logs · 10k · `32aedec9cc729a1011cc56fd0fac2ae55b398dc3`

13 cases, 39 rounds, 39,000 audited requests. Rounds over v1 limits: 0. No capacity verdict.

| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| detail | 1 | 10.32 | 26.42 | 41.51 | 70.58 | 631.31 | 150/300 | within |
| detail | 2 | 7.41 | 15.72 | 31.25 | 76.27 | 886.52 | 150/300 | within |
| detail | 3 | 6.34 | 14.97 | 28.21 | 82.81 | 978.47 | 150/300 | within |
| latest | 1 | 10.94 | 21.31 | 31.62 | 75.69 | 607.16 | 300/600 | within |
| latest | 2 | 9.43 | 18.85 | 25.24 | 80.67 | 682.13 | 300/600 | within |
| latest | 3 | 9.87 | 19.82 | 28.91 | 95.30 | 655.74 | 300/600 | within |
| cursor | 1 | 10.94 | 24.92 | 45.10 | 68.10 | 571.43 | 300/600 | within |
| cursor | 2 | 9.63 | 19.54 | 30.18 | 210.03 | 616.90 | 300/600 | within |
| cursor | 3 | 7.96 | 13.67 | 21.39 | 87.36 | 815.66 | 300/600 | within |
| hot | 1 | 6.84 | 13.87 | 19.75 | 79.25 | 885.74 | 400/800 | within |
| hot | 2 | 6.09 | 13.70 | 22.61 | 66.08 | 954.20 | 400/800 | within |
| hot | 3 | 6.42 | 14.38 | 22.65 | 69.71 | 919.12 | 400/800 | within |
| recent | 1 | 6.05 | 13.87 | 21.21 | 77.24 | 941.62 | 500/1000 | within |
| recent | 2 | 5.64 | 13.71 | 19.43 | 66.00 | 997.01 | 500/1000 | within |
| recent | 3 | 5.95 | 12.52 | 19.65 | 73.11 | 1003.01 | 500/1000 | within |
| crossMonth | 1 | 4.81 | 10.58 | 20.97 | 73.91 | 1146.79 | 500/1000 | within |
| crossMonth | 2 | 5.40 | 14.75 | 19.86 | 67.97 | 1008.06 | 500/1000 | within |
| crossMonth | 3 | 5.52 | 12.37 | 19.76 | 61.44 | 1055.97 | 500/1000 | within |
| rare | 1 | 8.75 | 17.16 | 25.84 | 91.87 | 746.83 | 600/1200 | within |
| rare | 2 | 9.21 | 17.95 | 26.49 | 66.74 | 741.29 | 600/1200 | within |
| rare | 3 | 8.29 | 21.04 | 72.26 | 96.32 | 722.02 | 600/1200 | within |
| none | 1 | 3.24 | 6.94 | 11.79 | 92.79 | 1838.24 | 600/1200 | within |
| none | 2 | 3.21 | 7.19 | 22.58 | 60.53 | 1858.74 | 600/1200 | within |
| none | 3 | 3.18 | 6.19 | 10.29 | 74.02 | 1984.13 | 600/1200 | within |
| textMiss | 1 | 16.00 | 26.95 | 42.72 | 82.03 | 464.04 | 600/1200 | within |
| textMiss | 2 | 15.40 | 25.95 | 34.21 | 83.61 | 487.09 | 600/1200 | within |
| textMiss | 3 | 17.14 | 26.76 | 39.82 | 86.72 | 447.83 | 600/1200 | within |
| textMatch | 1 | 19.33 | 32.55 | 42.42 | 87.29 | 377.36 | 600/1200 | within |
| textMatch | 2 | 17.82 | 29.65 | 43.27 | 94.94 | 402.74 | 600/1200 | within |
| textMatch | 3 | 18.25 | 29.59 | 57.06 | 118.59 | 391.85 | 600/1200 | within |
| half | 1 | 6.65 | 13.79 | 19.25 | 68.50 | 927.64 | 1500/3000 | within |
| half | 2 | 7.56 | 14.15 | 19.62 | 95.75 | 831.26 | 1500/3000 | within |
| half | 3 | 7.01 | 14.14 | 22.39 | 77.22 | 882.61 | 1500/3000 | within |
| p90 | 1 | 6.31 | 12.30 | 17.73 | 87.04 | 962.46 | 1500/3000 | within |
| p90 | 2 | 6.18 | 11.65 | 17.69 | 71.14 | 1005.03 | 1500/3000 | within |
| p90 | 3 | 6.04 | 12.62 | 19.23 | 69.94 | 982.32 | 1500/3000 | within |
| last | 1 | 6.02 | 11.58 | 17.82 | 63.78 | 1035.20 | 1500/3000 | within |
| last | 2 | 5.87 | 11.13 | 15.94 | 66.56 | 1034.13 | 1500/3000 | within |
| last | 3 | 6.09 | 12.02 | 18.69 | 71.42 | 994.04 | 1500/3000 | within |

### hot · 10k · `32aedec9cc729a1011cc56fd0fac2ae55b398dc3`

5 cases, 15 rounds, 15,000 audited requests. Rounds over v1 limits: 0. No capacity verdict.

| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| brand | 1 | 3.31 | 9.35 | 16.70 | 71.04 | 1818.18 | 100/200 | within |
| brand | 2 | 2.74 | 7.16 | 10.41 | 18.11 | 2409.64 | 100/200 | within |
| brand | 3 | 2.47 | 5.83 | 7.84 | 12.00 | 2754.82 | 100/200 | within |
| builtin | 1 | 6.39 | 14.39 | 20.11 | 63.60 | 1015.23 | 150/300 | within |
| builtin | 2 | 5.14 | 13.68 | 21.29 | 81.60 | 1182.03 | 150/300 | within |
| builtin | 3 | 4.76 | 9.56 | 27.06 | 67.90 | 1375.52 | 150/300 | within |
| catalog | 1 | 5.78 | 11.77 | 17.21 | 69.13 | 1102.54 | 150/300 | within |
| catalog | 2 | 7.13 | 16.48 | 28.32 | 98.57 | 869.57 | 150/300 | within |
| catalog | 3 | 6.32 | 12.96 | 20.48 | 88.35 | 1004.02 | 150/300 | within |
| localized | 1 | 5.63 | 13.94 | 35.79 | 74.62 | 1070.66 | 150/300 | within |
| localized | 2 | 5.00 | 10.56 | 77.67 | 101.85 | 1123.60 | 150/300 | within |
| localized | 3 | 4.75 | 10.28 | 15.84 | 71.10 | 1307.19 | 150/300 | within |
| custom | 1 | 4.00 | 9.62 | 13.12 | 71.30 | 1540.83 | 150/300 | within |
| custom | 2 | 4.12 | 11.02 | 19.64 | 81.67 | 1453.49 | 150/300 | within |
| custom | 3 | 4.13 | 11.28 | 27.93 | 71.55 | 1377.41 | 150/300 | within |

## Resource observations

| Service | Logs CPU seconds | Hot CPU seconds | Logs peak MiB | Hot peak MiB |
| --- | ---: | ---: | ---: | ---: |
| Admin | 37.60 | 16.52 | 472.04 | 442.74 |
| PostgreSQL | 44.15 | 5.99 | 222.91 | 117.92 |
| Valkey | 2.35 | 0.56 | 11.58 | 11.43 |
| k6 | 17.99 | 2.92 | 31.04 | 23.95 |

CPU totals include round setup. Memory peaks cover container lifetimes through the last observation. No cgroup throttling was recorded. No lock waits were sampled in 333 log and 90 hot polls; short waits may go undetected.

Each serial probe read the brand row once for `brand`, `builtin`, `catalog` and `localized`, and never for `custom`. Hot timing windows recorded 12,000 brand reads and 50 JVM GC pauses totaling 1,191 ms. These are aggregate observations, not causes assigned to individual requests.

<details>
<summary>Reproduction fingerprints</summary>

- dataset_sha256: `a19c52dd4154432748182d998331832f5decfadeaae1cf25a2c7a8ed505d1abd`
- page_sha256: `669615e06111ae1a781be000d651c01f0b8a04287e8c2d3b25b343d2d544b071`
- postgres: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
- valkey: `sha256:1cb6b20b70d927560cc4cc5397b5f045e74aa603ff7696274778880bb6fadc75`
- k6: `sha256:a5ad6bc089a08d77c3ec49f3db8c6fa7a148e4073efcac44c675dbaf3568d8e1`
- Admin (logs): `sha256:5b813fd87f7e8771defb625e57cf79ff09dba2024501c4822a1c1d28012dfa45`
- Admin (hot): `sha256:8ed12dbf1b944b74d03645fea6a04f0d9a9e055ea8c5a3aa14a1722dab46e0b0`

</details>
