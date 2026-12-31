# HTTP v1 · 10m log diagnostics after timeouts · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md)

**Incomplete.** All 14 cases started. Of 42 planned rounds, 12 stayed within both v1 limits, 21 exceeded at least one, 3 timed out and 6 were skipped. The runner exited 1 after teardown. [Strict review](../http_baseline.py) rejected the run (exit 2); diagnostic review accounted for every slot (exit 1). There is no suite latency verdict or capacity claim.

## Findings

- **Seven previously unmeasured cases:** after `rare`, the trace-ID miss and four deep jumps completed all 15 rounds. Both URI searches timed out. This is one fresh run, not a continuation of the [earlier 10m measurements](./http-v1-10m.md).
- **Filter choice mattered even for empty results.** Both `none` and `textMiss` matched zero rows. The trace-ID miss finished at 8.97–20.78 ms P95. The URI miss completed only 152 requests in 15 minutes. The URI full match (10m rows) and combined failure filter (10,000 rows) also timed out.
- **Page depth alone did not predict cost.** The midpoint had higher P95 in every round than the 90% position or last page. All four deep jumps missed the 1,500 ms P95 limit. The first page and cursor missed both limits across all rounds. The hot account missed P95 only. Detail, recent, cross-month and trace-ID miss passed both limits in every round.
- **Timeout accounting:** 453 completed responses, 24 client interruptions and 2,523 unstarted iterations across the three timed-out rounds. All 477 starts had distinct successful operation audits before the next case. An audit does not prove client delivery. No percentiles or throughput are reported for those rounds. Each timeout skipped two further rounds without retrying. The 33 complete rounds had zero errors or drops.

## Run conditions

Same clean revision as the [10k rehearsal](./http-v1-10k-rehearsal.md). One isolated stack, 2 h 13 min 45 s including setup and teardown. English V1, seed 42, secondary indexes built after loading. All 16 fixture checks and authorization and response preflight passed. The dataset and reference page fingerprints matched the earlier 10m run. Lists checked order, exact totals and 20-row pagination against the [SQL reference](../http_cases.py).

- Eight clients, one warmup per client per case, three planned rounds of 125 iterations per client. Each measured round had a 15-minute limit. Authorization, response checks and synchronous auditing remained enabled.
- Linux/arm64 Docker engine with two shared CPUs and 3.83 GiB RAM. Existing test services stayed up. PostgreSQL 18.4 and Admin each capped at 2 CPUs / 768 MiB, Valkey 8.1.6 at 1 CPU / 128 MiB and k6 1.6.1 at 1 CPU / 256 MiB.

### INCOMPLETE · logs · 10m · `32aedec9cc729a1011cc56fd0fac2ae55b398dc3`

33/42 audited rounds (33,000 requests). 3 timed out, 6 skipped. **Not a valid baseline.**

- `rare` round 1: 186/1,000 completed, 806 dropped, 8 interrupted; 194 server audits. Skipped 2.
- `textMiss` round 1: 152/1,000 completed, 840 dropped, 8 interrupted; 160 server audits. Skipped 2.
- `textMatch` round 1: 115/1,000 completed, 877 dropped, 8 interrupted; 123 server audits. Skipped 2.

Diagnostic comparisons for complete rounds only:

| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| detail | 1 | 9.49 | 22.08 | 33.60 | 86.80 | 684.46 | 150/300 | within |
| detail | 2 | 7.09 | 15.27 | 31.77 | 65.48 | 909.92 | 150/300 | within |
| detail | 3 | 6.19 | 14.69 | 33.45 | 66.90 | 1018.33 | 150/300 | within |
| latest | 1 | 1836.11 | 2195.05 | 2702.70 | 3418.79 | 4.27 | 300/600 | exceeded |
| latest | 2 | 1708.47 | 1902.66 | 2002.65 | 2197.58 | 4.68 | 300/600 | exceeded |
| latest | 3 | 1718.32 | 1918.57 | 2053.38 | 2224.53 | 4.63 | 300/600 | exceeded |
| cursor | 1 | 1837.95 | 2248.06 | 2763.92 | 3242.43 | 4.26 | 300/600 | exceeded |
| cursor | 2 | 1798.03 | 1960.20 | 2042.52 | 2267.60 | 4.42 | 300/600 | exceeded |
| cursor | 3 | 1803.29 | 1951.47 | 2040.09 | 2175.82 | 4.43 | 300/600 | exceeded |
| hot | 1 | 354.51 | 449.55 | 611.65 | 721.69 | 22.31 | 400/800 | exceeded |
| hot | 2 | 352.80 | 422.50 | 453.06 | 542.15 | 22.77 | 400/800 | exceeded |
| hot | 3 | 332.81 | 414.87 | 484.10 | 560.40 | 23.75 | 400/800 | exceeded |
| recent | 1 | 309.62 | 391.56 | 465.57 | 629.39 | 25.58 | 500/1000 | within |
| recent | 2 | 309.53 | 382.99 | 428.79 | 526.69 | 25.81 | 500/1000 | within |
| recent | 3 | 318.80 | 436.13 | 536.41 | 572.63 | 24.31 | 500/1000 | within |
| crossMonth | 1 | 35.87 | 54.23 | 83.53 | 103.99 | 207.00 | 500/1000 | within |
| crossMonth | 2 | 38.58 | 57.99 | 71.58 | 109.44 | 198.89 | 500/1000 | within |
| crossMonth | 3 | 36.82 | 58.61 | 81.47 | 111.66 | 200.16 | 500/1000 | within |
| none | 1 | 4.43 | 9.45 | 13.97 | 72.68 | 1418.44 | 600/1200 | within |
| none | 2 | 4.95 | 8.97 | 18.43 | 64.97 | 1353.18 | 600/1200 | within |
| none | 3 | 8.09 | 20.78 | 79.28 | 111.67 | 735.29 | 600/1200 | within |
| half | 1 | 2638.97 | 3900.94 | 4794.28 | 5468.49 | 2.84 | 1500/3000 | exceeded |
| half | 2 | 2486.98 | 2794.92 | 2928.65 | 3123.83 | 3.18 | 1500/3000 | exceeded |
| half | 3 | 2495.19 | 2776.51 | 2993.71 | 3306.32 | 3.17 | 1500/3000 | exceeded |
| p90 | 1 | 1856.09 | 1971.18 | 2040.33 | 2139.47 | 4.30 | 1500/3000 | exceeded |
| p90 | 2 | 1862.72 | 2006.45 | 2185.49 | 2692.49 | 4.27 | 1500/3000 | exceeded |
| p90 | 3 | 1898.34 | 2285.74 | 2470.58 | 2710.39 | 4.14 | 1500/3000 | exceeded |
| last | 1 | 1681.47 | 2305.73 | 2952.41 | 3211.18 | 4.55 | 1500/3000 | exceeded |
| last | 2 | 1680.15 | 2128.43 | 2415.61 | 2543.26 | 4.52 | 1500/3000 | exceeded |
| last | 3 | 1647.20 | 1916.86 | 2068.95 | 2176.42 | 4.79 | 1500/3000 | exceeded |
| offset800k | 1 | 1803.32 | 1958.62 | 2028.84 | 2165.14 | 4.43 | 1500/3000 | exceeded |
| offset800k | 2 | 1785.63 | 1919.64 | 2001.29 | 2076.98 | 4.47 | 1500/3000 | exceeded |
| offset800k | 3 | 1802.76 | 1994.64 | 2153.67 | 2514.68 | 4.40 | 1500/3000 | exceeded |

## Resource observations

| Service | CPU seconds | Throttled seconds | Lifetime peak MiB |
| --- | ---: | ---: | ---: |
| PostgreSQL | 8,803.95 | 0.207 | 768.25 |
| Admin | 57.42 | 0 | 448.55 |
| Valkey | 6.63 | 0 | 11.74 |
| k6 | 28.72 | 0 | 23.12 |

CPU deltas include setup for the 33 complete rounds only. Memory peaks cover container lifetimes through the last reading, including intervening timeouts. Pool acquisition totaled 2,055.43 ms over 101,208 acquisitions. No lock waits were sampled in 19,434 polls; short waits remain possible.

For the first page, cursor and midpoint, PostgreSQL used 1,262.92, 1,309.12 and 1,867.11 CPU seconds across three rounds each, versus 10.36, 7.26 and 6.01 for Admin. Investigate database work on these paths before changing JVM settings. These counters cannot isolate counts from page retrieval or explain the three timed-out filters; those windows have no separate CPU measurements.

<details>
<summary>Reproduction and fingerprints</summary>

Only on an approved isolated host, from the clean revision below. Substitute the local JSON path printed by the runner. The last two commands review the same file without running more load.

```sh
BASE=32aedec9cc729a1011cc56fd0fac2ae55b398dc3
python3 benchmarks/http_runner.py --suite logs --scale 10m --confirm-large 10m --language en --index-build after --observe --clients 8 --transactions 125 --continue-on-timeout
python3 benchmarks/http_baseline.py LOGS_REPORT.json --suite logs --scale 10m --revision "$BASE"
python3 benchmarks/http_baseline.py LOGS_REPORT.json --suite logs --scale 10m --revision "$BASE" --diagnose-interruption
```

- dataset_sha256: `9f9efd5b2c9ae3a528682fdc5f3869309b867073aa0a52740dfe5c46538421f0`
- page_sha256: `b20de25efaec202bff8dceef94254e3e2e2b5d4bf622af50eff7ce13ccfa327b`
- postgres: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
- admin: `sha256:87ab384bf65adebb7959f85248622957236c403afb8c2af90cf41d2a737cd539`
- valkey: `sha256:1cb6b20b70d927560cc4cc5397b5f045e74aa603ff7696274778880bb6fadc75`
- k6: `sha256:a5ad6bc089a08d77c3ec49f3db8c6fa7a148e4073efcac44c675dbaf3568d8e1`

</details>
