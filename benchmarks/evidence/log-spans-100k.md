# Exact API log pages on one unpartitioned table

**Keep this out of the application.** The [read model](../log_spans.py) passed the logical-work screen, including a change to the hottest day. The write gate failed: one stable eight-writer comparison lost 5.53% against B, and another pair had unstable baselines. No production migration, API, pagination or dependency change.

Run `python3 benchmarks/span_trial.py` from the repository root. The [runner](../span_trial.py) prints the local JSON path. These observations are from `ed238a57`, English V1, seed 42, indexes built after loading, two sequential offline PostgreSQL 18.4 containers (2 CPUs, 768 MiB). An earlier warmup stopped before the first timed sample because a simple-protocol timestamp literal lacked its type. The corrected run below includes all rounds.

## What changed

- No partition routing or per-insert counter. A [fixture-only guard](../datasets/log_spans.sql) checks the event timestamp. A late insert appends a change receipt, not a counter update. Edits and cleanup mark affected UTC days; truncation clears coverage. A receipt works even when the writer's snapshot predates publication.
- Advancing the boundary briefly requires a nonblocking writer barrier. A separate repeatable-read transaction rebuilds complete UTC days or a prefix of the newest day. It retires only receipts visible to that snapshot. An unguarded interval cannot be published.
- In one list statement, use only wholly contained, unchanged spans. Count the complement directly with time-index ranges. For filtered first pages and jumps, cumulative counts identify the spans intersecting the requested 21 ranks. Seek inside those spans and fetch details by primary key. The original literal URI test runs on distinct groups and relevant raw ranges, not just known routes. Unsupported predicates and restricted scopes retain the original SQL.
- [Correctness checks](../test_log_spans.py) include ties, cursor, jumps, missing coverage, partial bounds, rollback, an older writer crossing guard advancement, backfill, moves across days, deletion and truncation. This is not a restore protocol: bypassing triggers or restoring metadata separately can invalidate the proof.

## Reads · 100,000 events

120 spans, 442 groups, 99,166 covered events and 834 raw events. Setup including guard, aggregation, vacuum and analyze took 0.129 s. Model relations including indexes: 106,496 bytes; source including indexes: 76,079,104 bytes. This fixture uses only three URIs.

Each result matched V1 in both forced prepared plan modes, including total, projection, order and lookahead. Root shared hits plus reads, not physical I/O. No temp blocks. Required reduction: 30% per target. Controls (hot, none, recent and crossMonth) allow at most 5% more visits. All 24 comparisons passed.

| Case | Custom visits | Generic visits | V1 P95 ms | Model P95 ms | V1 P99 ms | Model P99 ms |
| --- | ---: | ---: | --- | --- | --- | --- |
| latest | 717 → 18 | 501 → 18 | 21.592 / 22.114 / 20.709 | 2.762 / 1.971 / 1.979 | 24.997 / 28.97 / 23.433 | 4.2 / 2.76 / 2.851 |
| cursor | 717 → 18 | 501 → 18 | 20.201 / 20.072 / 20.487 | 2.112 / 2.156 / 2.257 | 23.867 / 23.362 / 25.961 | 3.27 / 3.555 / 2.869 |
| hot | 156 → 156 | 155 → 155 | — | — | — | — |
| recent | 107 → 18 | 107 → 18 | — | — | — | — |
| crossMonth | 20 → 14 | 20 → 14 | — | — | — | — |
| rare | 9188 → 1391 | 7226 → 1391 | 85.364 / 85.021 / 84.02 | 12.615 / 11.493 / 11.171 | 169.655 / 98.555 / 92.688 | 15.174 / 14.149 / 14.388 |
| none | 3 → 3 | 3 → 3 | — | — | — | — |
| textMiss | 5991 → 62 | 5991 → 62 | 94.4 / 100.208 / 98.546 | 4.82 / 4.923 / 4.78 | 105.852 / 116.37 / 105.936 | 5.856 / 5.998 / 6.004 |
| textMatch | 4599 → 151 | 5996 → 151 | 174.041 / 176.139 / 174.504 | 5.339 / 5.101 / 5.728 | 193.12 / 206.191 / 188.204 | 6.083 / 6.041 / 9.267 |
| half | 969 → 103 | 753 → 103 | 29.063 / 28.247 / 27.641 | 2.97 / 3.151 / 2.957 | 34.86 / 30.453 / 31.402 | 3.727 / 4.404 / 4.181 |
| p90 | 770 → 102 | 554 → 102 | — | — | — | — |
| last | 720 → 100 | 504 → 100 | — | — | — | — |

Times are **diagnostic**, not an acceptance result. Six cases, simple protocol, eight clients, one warmup each per arm, three alternating pairs of 1,000 samples per arm. Of 36 timed arms, 18 recorded CPU throttling (16 V1, two model; 103,949 µs total). Two model samples reported zero µs (latest round 3 and textMiss round 2). Dashes indicate plan-only controls or jumps.

After a no-op update invalidated the day containing 20% of events, all eight additional comparisons met the +5% control limit and matched V1:

| Case | Custom visits | Generic visits |
| --- | ---: | ---: |
| latest | 718 → 114 | 502 → 114 |
| rare | 9,188 → 2,530 | 7,226 → 2,530 |
| textMatch | 4,599 → 1,294 | 5,996 → 1,294 |
| textMiss | 5,991 → 1,205 | 5,991 → 1,205 |

## Appends · 10,000 seed events

Each arm restored the same table, vacuumed, analyzed and checkpointed, warmed with 2,000 events and measured 8,000 single-event transactions (0.1% failures). All receipts and final counts reconciled. Appends left history clean. No throttling or zero durations in timed writes. Rates rounded to transactions/s; ratios use unrounded values. A and B are V1, I includes the model. Every B must be within ±5% of A and every I at least 95% of both.

| Writers | Order | A | B | I | I vs A | I vs B | Stable |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | --- |
| 2 | AIB | 15346 | 15568 | 15109 | -1.54% | -2.95% | True |
| 2 | IBA | 15411 | 15515 | 15586 | +1.14% | +0.46% | True |
| 2 | BAI | 15546 | 15404 | 14961 | -3.76% | -2.87% | True |
| 8 | BIA | 34304 | 35282 | 33330 | -2.84% | -5.53% | True |
| 8 | IAB | 31482 | 33946 | 32586 | +3.51% | -4.01% | False |
| 8 | ABI | 34265 | 34401 | 33292 | -2.84% | -3.23% | True |

**Decision:** four of six comparisons qualify. The 7.83% baseline spread in IAB does not invalidate the separate BIA loss. No rerun or threshold adjustment. Do not infer a sustained penalty of exactly 5.53% or a capacity win. More URI diversity, sustained late traffic, refresh under load, a growing raw tail and high offsets within a single busy day remain risks. No HTTP, mixed load, large dataset or deployment was tested.
