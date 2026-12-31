# URI substring search · 100k rows

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Filter collector](../filter_runner.py) · [Offline reviewer](../uri_costs.py)

**Keep V1 and literal substring search.** Only the miss cut shared block visits by at least 30% versus the current query. GIN did not help the all-match count. All three corresponding write batches lost more than 5% throughput. These are retrospective checks on the saved #101 experiment, not a new acceptance run.

## What changed in each plan?

The first two statements ran on V1. The third repeated the same `LIKE` on a separate fixture with a GIN index on `lower(request_uri)`. Both fixtures were analyzed. Index availability and actual use are different:

- **No match (`/absent`):** GIN found no candidates on the page. The second bitmap scan appeared in the plan but never ran: fewer than 21 rows meant no extra count.
- **All matches (`api`) and short term (`ro`):** neither plan used GIN. Each full count still visited 4,594 blocks. Lower SQL P95 was already visible with plain `LIKE`.
- **5% match (`brand`):** only the count used GIN. It visited 4,499 exact heap blocks plus 15 index blocks. Despite the lower P95, total visits fell just 1.73%.
- **Common term (`account`):** plain `LIKE` scanned the table twice. The indexed fixture returned to the time index for the page and a sequential scan for the count. No GIN scan ran. Comparing only the last two P95s would misattribute the improvement to a GIN lookup.

Root visits are shared hits plus reads, including repeats. Page and full-count subtrees are included, not additive to the root. Other work stays in the root. Temp columns are blocks read and written. Each statement has **one separate** analyzed plan, not a trace of every timed call.

| Term | Matches | SQL | Root (page / count) | GIN used | Temp R/W | SQL P95 by round (ms) |
| --- | ---: | --- | ---: | --- | ---: | ---: |
| /absent | 0 | strpos | 5,997 (5,991 / 0) | none | 0 / 0 | 108.198 / 98.874 / 148.138 |
| /absent | 0 | LIKE | 4,600 (4,594 / 0) | none | 0 / 0 | 123.367 / 100.187 / 94.707 |
| /absent | 0 | LIKE + GIN | 15 (9 / 0) | page | 0 / 0 | 2.344 / 2.902 / 1.819 |
| api | 100,000 | strpos | 4,605 (5 / 4,594) | none | 0 / 0 | 164.059 / 156.992 / 159.123 |
| api | 100,000 | LIKE | 4,605 (5 / 4,594) | none | 0 / 0 | 100.949 / 98.013 / 94.909 |
| api | 100,000 | LIKE + GIN | 4,605 (5 / 4,594) | none | 0 / 0 | 96.820 / 115.602 / 93.002 |
| brand | 5,000 | strpos | 4,628 (28 / 4,594) | none | 0 / 0 | 142.169 / 142.446 / 158.974 |
| brand | 5,000 | LIKE | 4,628 (28 / 4,594) | none | 0 / 0 | 90.597 / 89.616 / 89.845 |
| brand | 5,000 | LIKE + GIN | 4,548 (28 / 4,514) | count | 0 / 0 | 15.754 / 18.187 / 20.420 |
| ro | 31,667 | strpos | 4,608 (8 / 4,594) | none | 0 / 0 | 164.589 / 180.057 / 167.987 |
| ro | 31,667 | LIKE | 4,608 (8 / 4,594) | none | 0 / 0 | 105.342 / 96.028 / 85.315 |
| ro | 31,667 | LIKE + GIN | 4,608 (8 / 4,594) | none | 0 / 0 | 89.884 / 96.683 / 96.548 |
| account | 63,333 | strpos | 4,605 (5 / 4,594) | none | 0 / 0 | 162.970 / 171.431 / 168.619 |
| account | 63,333 | LIKE | 9,194 (4,594 / 4,594) | none | 0 / 0 | 260.756 / 250.570 / 261.407 |
| account | 63,333 | LIKE + GIN | 4,605 (5 / 4,594) | none | 0 / 0 | 101.014 / 99.406 / 94.750 |

## Write cost

The ordinary index build held a table lock before commit. Its size and WAL are separate from replay; elapsed time is not online migration downtime.

Build: 2,048,000 bytes, 69.1 ms, 1,697,464 WAL bytes, locks: ShareLock.

| Batch | V1 rows/s | GIN rows/s | Change | V1 WAL bytes | GIN WAL bytes |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 86,905 | 79,769 | -8.21% | 30,381,856 | 34,265,136 |
| 2 | 95,416 | 74,928 | -21.47% | 18,746,928 | 23,410,544 |
| 3 | 114,385 | 90,236 | -21.11% | 11,825,480 | 16,190,456 |

Throughput loss at most 5%: 0/3 batches. Replay WAL: 60,954,264 → 73,866,136 bytes (+21.18%).

After one checkpoint per fixture, one writer committed three successive 10,000-row batches on the growing table. Compare matching positions, not the best rates. WAL is cluster-wide. These are not independent repetitions, a stability control or a sustained mixed workload.

## Reproduce and interpret

Run `python3 benchmarks/uri_costs.py REPORT.json` on a complete URI filter report. The reviewer reads JSON only. The collector checked every projected column, order, lookahead and exact total before timing. The report retains totals and plans, not the original rows.

- Original command: `python3 benchmarks/filter_runner.py uri --scale 100k --clients 8 --transactions 15`. Five terms × three statements × three warmed rounds × 120 transactions = 5,400 SQL samples. No round has enough samples for P99.
- Clean revision `bd029523dc124ecce985a20c2ebf45ba62f9b126`, English V1, seed 42, secondary indexes after load. PostgreSQL 18.4 arm64, 2 CPUs, 768 MiB, `shared_buffers=128MB`, `work_mem=4MB`.
- Dataset SHA-256: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`
- Local report SHA-256: `272b034263ff3f1b3662f18fccb5921e979825968aa3ef1e2dd6cd60e954bd38`

The [fixture](../datasets/generate.sql) has only three routes. These [queries](../filter_queries.py) use fixed ASCII literals without date bounds. They do not test JDBC plan reuse or prove that replacing `strpos` with `LIKE` preserves literal `%`, `_`, the escape character or multilingual inputs.

The [10m HTTP run](./http-v1-10m-timeouts.md) with historical bounds completed only 152/1,000 miss and 115/1,000 all-match requests before timeout. Neither has a valid percentile. The [10m plans](./log-plans-10m.md) put the miss cost in retrieval and the all-match cost in counting. The [window rewrite](./uri-scan-100k.md) also missed its targets. These are separate experiments. No extrapolation to larger datasets or HTTP latency.
