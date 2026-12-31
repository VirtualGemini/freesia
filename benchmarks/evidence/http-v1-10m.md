# HTTP v1 · 10m API logs · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md)

**Incomplete.** One run, 48 min 19 s including provisioning and teardown. All 16 dataset checks and the authorization and response preflight for all 14 cases passed. Preflight is not a timed round. The [strict reviewer](../http_baseline.py) rejected this report.

- Clean #112, English V1, seed 42, secondary indexes built after loading. The historical window contains 10,000,000 API logs. Each list request checks 20-row pagination, order and exact total against the [SQL reference](../http_cases.py).
- Linux/arm64 Docker engine: 2 shared CPUs, 3.83 GiB, existing test services running. PostgreSQL 18.4 and Admin each capped at 2 CPUs / 768 MiB, Valkey 8.1.6 at 1 CPU / 128 MiB and k6 1.6.1 at 1 CPU / 256 MiB.
- Observed run: 8 clients × 125 iterations, one warmup per client per case, three rounds planned per case. All 18 completed rounds matched the operation audit with zero invalid or dropped iterations. Nine exceeded v1: both tails for the first and cursor pages, P95 alone for the hot account.
- The first combined failure filter (10,000 matches) reached the [15-minute limit](../k6/trial.ts). No retries. Its remaining two rounds and all timed rounds for `none`, `textMiss`, `textMatch`, `half`, `p90`, `last` and `offset800k` did not run.

### INCOMPLETE · logs · 10m · `bcf22ce450575fd3a12aabc903ed75918c3a0053`

18/42 audited rounds (18,000 requests). 23 rounds not started. **Not a valid baseline.**

Stopped at `rare` round 1: 185/1,000 iterations, 0 errors, 807 dropped, 8 unaccounted for. No latency or audit result for this round.

Earlier rounds only (diagnostic comparisons):

| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| detail | 1 | 9.81 | 24.58 | 42.13 | 82.77 | 644.33 | 150/300 | within |
| detail | 2 | 5.97 | 11.81 | 23.76 | 68.16 | 1082.25 | 150/300 | within |
| detail | 3 | 6.79 | 17.56 | 26.50 | 85.48 | 892.06 | 150/300 | within |
| latest | 1 | 1647.09 | 1883.23 | 2650.30 | 2937.26 | 4.76 | 300/600 | exceeded |
| latest | 2 | 1651.28 | 1777.46 | 1838.70 | 1882.83 | 4.84 | 300/600 | exceeded |
| latest | 3 | 1671.58 | 1887.07 | 2197.47 | 2368.89 | 4.74 | 300/600 | exceeded |
| cursor | 1 | 1734.91 | 1984.71 | 2666.99 | 2966.06 | 4.53 | 300/600 | exceeded |
| cursor | 2 | 1756.23 | 1840.52 | 1888.25 | 1923.24 | 4.56 | 300/600 | exceeded |
| cursor | 3 | 1764.26 | 1867.00 | 1956.68 | 1986.46 | 4.53 | 300/600 | exceeded |
| hot | 1 | 342.51 | 438.80 | 605.55 | 789.07 | 22.94 | 400/800 | exceeded |
| hot | 2 | 345.54 | 417.48 | 442.14 | 459.44 | 23.14 | 400/800 | exceeded |
| hot | 3 | 344.34 | 424.91 | 482.82 | 529.30 | 23.42 | 400/800 | exceeded |
| recent | 1 | 307.63 | 395.54 | 457.25 | 530.02 | 25.96 | 500/1000 | within |
| recent | 2 | 304.53 | 378.85 | 407.09 | 430.15 | 26.25 | 500/1000 | within |
| recent | 3 | 300.77 | 365.33 | 390.78 | 407.50 | 26.39 | 500/1000 | within |
| crossMonth | 1 | 37.09 | 55.27 | 71.99 | 107.25 | 205.17 | 500/1000 | within |
| crossMonth | 2 | 37.22 | 55.10 | 64.89 | 105.45 | 205.30 | 500/1000 | within |
| crossMonth | 3 | 36.46 | 58.22 | 72.97 | 107.83 | 206.40 | 500/1000 | within |

### Resource observations

| Completed windows only | CPU seconds | Throttled seconds | Lifetime peak MiB |
| --- | ---: | ---: | ---: |
| PostgreSQL | 2,934.70 | 0.033 | 633.48 |
| Admin | 31.26 | 0 | 435.95 |
| Valkey | 2.62 | 0 | 6.45 |
| k6 | 12.84 | 0 | 23.07 |

CPU windows include setup. Peaks are container lifetime readings through the last completed round. Pool acquisition totaled 604.90 ms across 54,803 acquisitions. No lock waits were sampled in 6,816 polls. These observations neither isolate a specific SQL statement nor exclude short waits. No resource or percentile estimates for the interrupted round.

<details>
<summary>Reproduction fingerprints</summary>

- dataset_sha256: `9f9efd5b2c9ae3a528682fdc5f3869309b867073aa0a52740dfe5c46538421f0`
- page_sha256: `b20de25efaec202bff8dceef94254e3e2e2b5d4bf622af50eff7ce13ccfa327b`
- postgres: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
- admin: `sha256:e0750a08247bf25b3d2ee0ae64df78c57813de7ef4d19754e6fa7d2951444618`
- valkey: `sha256:1cb6b20b70d927560cc4cc5397b5f045e74aa603ff7696274778880bb6fadc75`
- k6: `sha256:a5ad6bc089a08d77c3ec49f3db8c6fa7a148e4073efcac44c675dbaf3568d8e1`

</details>
