# Failure-only time index · 100k reads and small write controls · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Automatic plan baseline](./failure-reuse-100k.md)

**Keep V1 unchanged.** With sparse failures the UI query needed about 98% fewer shared block visits. At 10% failures the index still had to visit every heap block to count matches. Only **59 of 186** failure pairs saved at least 30%. All **102** success and unfiltered controls were unchanged. One of eight write rounds with comparable baselines exceeded the 5% loss limit against both baselines.

The **only** extra index in the isolated candidate arm was `(api_time DESC,id DESC) WHERE result=0`. Unlike the [earlier partial index](../filter_runner.py), it does not store HTTP status or business code. No query, plan setting or application schema change is proposed.

## Reads

[Run the comparison](../failure_index.py) with `python3 benchmarks/failure_index.py --scale 100k`. Each profile uses the same heap before and after index creation. Each arm opens six new JDBC connections, with 16 calls each:

- **UI:** result and HTTP status, no date range or business code, as supported by the [search form](../../freesia-web/src/views/system/log/modules/api-log-search.vue). One history uses only failures; one switches to failures after nine successes.
- **Benchmark:** adds business code and inclusive historical bounds. Same two histories plus a third alternating the full window and final day.
- **Unfiltered:** one history of first pages. No dates. No optional conditions.

The [observer](../failure_reuse.py) checked all 576 results against independent counts, ordered IDs including lookahead and outcome values. No temporary blocks. The screen requires **each** failure pair to save at least 30% of root shared hits + reads, and each control to increase by at most 5%. Pair by profile, SQL shape, history and call number, not by which plan was chosen. Repetitions are not independent estimates of user traffic. These are logical visits including repeats, **not latency or disk reads**.

### Where the work went

Named custom → named custom examples, V1 → indexed, from the steady history (call 5) or alternating history (call 6 for the last day). The last column includes **all** modes and histories for that row. Branch values are inclusive, not costs to add to the root. Some first calls also incurred six root visits outside these branches.

| Profile | Filter | Total | Page | Extra count | Root | Change | Passed |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Original | UI | 100 | 4,594 → 22 | 4,594 → 101 | 9,188 → 123 | −98.66% | 23/23 |
| Original | Benchmark | 100 | 4,594 → 22 | 4,594 → 101 | 9,188 → 123 | −98.66% | 24/31 |
| Original | Last day | 20 | 1,026 → 21 | Skipped | 1,026 → 21 | −97.95% | 8/8 |
| Linked | UI | 10,000 | 16 → 13 | 4,594 → 4,645 | 4,610 → 4,658 | +1.04% | 0/23 |
| Linked | Benchmark | 10,000 | 16 → 13 | 4,594 → 4,645 | 4,610 → 4,658 | +1.04% | 0/31 |
| Linked | Last day | 2,000 | 1,103 → 13 | 1,103 → 950 | 2,206 → 963 | −56.35% | 4/8 |
| Independent | UI | 1,000 | 131 → 98 | 4,594 → 4,645 | 4,725 → 4,743 | +0.38% | 0/23 |
| Independent | Benchmark | 100 | 1,314 → 980 | 4,594 → 4,645 | 5,908 → 5,625 | −4.79% | 0/31 |
| Independent | Last day | 20 | 1,103 → 950 | Skipped | 1,103 → 950 | −13.87% | 0/8 |

- **Original:** all three conditions coincide on 0.1% of events. The UI also improved when V1 used a generic plan and the candidate stayed custom (5,829 → 123). But after nine successes the full benchmark stayed generic in both arms: all seven failures still cost 7,226 visits.
- **Linked and independent:** 10% per condition, coincident or independently distributed. In both UI count plans the candidate bitmap touched all 4,594 heap blocks plus 51 index blocks. The independent count rejected 9,000 of the 10,000 failures on HTTP status. This synthetic control intentionally breaks normal outcome correlations.
- **Reuse:** 49 failure calls used generic plans in the candidate. None used the partial index or reduced visits. Of the other 137, all used it but only 59 passed. Index selection alone is not a useful success criterion.
- **Build:** the original index occupied 16 KiB (69,336 bytes of build WAL); both denser indexes occupied 416 KiB (368,728 bytes each). All builds took a ShareLock. This is not an online rollout test.

## Single-event writes

Run [the separate write probe](../failure_index_writes.py) with `python3 benchmarks/failure_index_writes.py`. A and B use V1, I adds the candidate. Each arm resets the table to the same 10k original rows in one socket-only cluster, runs a checkpoint, then commits 2,000 warmup and 8,000 measured events. The percentages below describe **new events**, not the whole table. Prepared pgbench, two worker threads, one transaction per event. Order rotates within each group.

All 288,000 measured and 72,000 warmup events reconciled. No failed transactions or zero-duration samples. Compare unrounded TPS per round: B/A must be within ±5%, then I must lose no more than 5% against **either** baseline. WAL is the cluster insert-LSN delta over each measured phase, excluding the build. Percentages are relative changes; TPS is rounded for display.

| Failure rate | Writers | Order | TPS A / B / I | B vs A | I vs A | I vs B | WAL I vs A | I P95 / P99 ms |
| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 0.1% | 2 | AIB | 15,279 / 14,987 / 15,366 | -1.92% | +0.57% | +2.53% | +0.01% | 0.146 / 0.172 |
| 0.1% | 2 | IBA | 15,321 / 15,306 / 14,823 | -0.10% | -3.25% | -3.16% | +0.01% | 0.159 / 0.220 |
| 0.1% | 2 | BAI | 15,282 / 15,194 / 15,236 | -0.58% | -0.30% | +0.28% | +0.01% | 0.147 / 0.174 |
| 0.1% | 8 | BIA | 29,563 / 34,250 / 32,168 | +15.85% | +8.81% | -6.08% | +0.01% | 0.354 / 0.464 |
| 0.1% | 8 | IAB | 28,129 / 32,876 / 33,575 | +16.88% | +19.36% | +2.12% | +0.01% | 0.338 / 0.421 |
| 0.1% | 8 | ABI | 34,212 / 34,359 / 33,500 | +0.43% | -2.08% | -2.50% | +0.01% | 0.333 / 0.416 |
| 10% | 2 | AIB | 15,075 / 14,679 / 15,300 | -2.63% | +1.49% | +4.23% | +0.88% | 0.147 / 0.168 |
| 10% | 2 | IBA | 14,942 / 15,028 / 15,277 | +0.58% | +2.24% | +1.66% | +0.88% | 0.149 / 0.180 |
| 10% | 2 | BAI | 15,076 / 15,190 / 15,157 | +0.76% | +0.54% | -0.22% | +0.88% | 0.148 / 0.194 |
| 10% | 8 | BIA | 32,092 / 34,767 / 33,035 | +8.33% | +2.94% | -4.98% | +0.90% | 0.341 / 0.458 |
| 10% | 8 | IAB | 32,070 / 34,200 / 33,365 | +6.64% | +4.04% | -2.44% | +0.89% | 0.339 / 0.429 |
| 10% | 8 | ABI | 34,456 / 33,825 / 30,834 | -1.83% | -10.51% | -8.84% | +0.89% | 0.342 / 0.614 |

Seven rounds passed both checks. Four rounds had unstable baselines, all with eight writers. In the remaining round (10%, eight writers, ABI), I lost 10.51% and 8.84% against baselines just 1.83% apart. Its P99 was 0.614 ms vs 0.423 and 0.418 ms. This short screen cannot establish steady-state overhead or isolate host noise. It does not exercise the application queue.

## Reproduction inputs

- Read revision `72bcc63cee98f98093e044449c5487ded1cafbad`; write revision `dc345cb534a0eeb2162d2616a1e9bd48e523fc6c`. Both clean, English V1, seed 42, secondary indexes restored after loading, 16 initial checks each.
- PostgreSQL 18.4 Linux arm64, 2 CPUs, 768 MiB, shared buffers 128 MB, work memory 4 MB. JDBC reads: Java 25.0.5.1, 1 CPU, 256 MiB, pgJDBC 42.7.15, prepare threshold 5, automatic planning.
- Initial dataset SHA-256: reads `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`; writes `cdfc1ad038c9658f4b10b6a45e72c1d8e501cf74db35e2c8880668ba9956c7ee`.
- First pages only. No HTTP, remote host, mixed load, production deployment or larger-scale claim.
