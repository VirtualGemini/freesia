# Can shared buffers explain the cost of exact log counts?

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Original plans](./log-plans-10m.md) · [After writes](./log-maintenance-100k.md)

**Test buffer residency separately; do not increase production memory on this evidence.** Across the first page, cursor and four jumps, all 12 unfiltered historical counts processed ten million entries with zero heap fetches, but still read 45,326–70,880 shared blocks each. Conversely, both hot-account counts had zero reads and still processed two million entries. Converting reads to hits would not remove the scans.

## Where the reads occurred

All 26 **full statements** at 10m, one observation per forced mode. The count is the inclusive final aggregate, not the standalone count query. Other = root minus count, separately for hits and reads. This includes page retrieval and any detail lookups.

| List | Mode | Root hits | Root reads | Count hits | Count reads | Other hits | Other reads |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| latest | custom | 56,578 | 70,886 | 56,578 | 70,880 | 0 | 6 |
| latest | generic | 67,878 | 49,276 | 67,878 | 49,270 | 0 | 6 |
| cursor | custom | 56,584 | 70,886 | 56,584 | 70,880 | 0 | 6 |
| cursor | generic | 67,878 | 49,276 | 67,878 | 49,270 | 0 | 6 |
| hot | custom | 14,432 | 0 | 14,422 | 0 | 10 | 0 |
| hot | generic | 14,402 | 0 | 14,393 | 0 | 9 | 0 |
| recent | custom | 10,132 | 1 | 10,126 | 1 | 6 | 0 |
| recent | generic | 10,124 | 0 | 10,118 | 0 | 6 | 0 |
| crossMonth | custom | 1,007 | 0 | 1,001 | 0 | 6 | 0 |
| crossMonth | generic | 1,004 | 0 | 998 | 0 | 6 | 0 |
| rare | custom | 31,834 | 894,562 | 15,951 | 447,247 | 15,883 | 447,315 |
| rare | generic | 1,761,558 | 512,685 | 1,761,359 | 511,617 | 199 | 1,068 |
| none | custom | 4 | 0 | 0 | 0 | 4 | 0 |
| none | generic | 4 | 0 | 0 | 0 | 4 | 0 |
| textMiss | custom | 1,760,294 | 512,682 | 0 | 0 | 1,760,294 | 512,682 |
| textMiss | generic | 1,760,290 | 512,686 | 0 | 0 | 1,760,290 | 512,686 |
| textMatch | custom | 15,660 | 447,544 | 15,654 | 447,544 | 6 | 0 |
| textMatch | generic | 1,760,297 | 512,685 | 1,760,296 | 512,680 | 1 | 5 |
| half | custom | 57,128 | 95,520 | 56,586 | 70,880 | 542 | 24,640 |
| half | generic | 68,415 | 73,915 | 67,879 | 49,269 | 536 | 24,646 |
| p90 | custom | 61,740 | 75,817 | 56,586 | 70,880 | 5,154 | 4,937 |
| p90 | generic | 77,956 | 49,283 | 67,874 | 49,274 | 10,082 | 9 |
| last | custom | 56,597 | 70,890 | 56,587 | 70,880 | 10 | 10 |
| last | generic | 67,887 | 49,281 | 67,875 | 49,273 | 12 | 8 |
| offset800k | custom | 56,769 | 74,830 | 56,587 | 70,880 | 182 | 3,950 |
| offset800k | generic | 72,001 | 49,279 | 71,822 | 45,326 | 179 | 3,953 |

- **First page and cursor:** only six reads each outside the count. Count hits were about 44% of count visits under custom plans and 58% under generic plans. Both counted the entire historical window. The cursor narrows retrieval only.
- **Jumps:** at the midpoint, the generic count and page both used the time index. The count read 49,269 blocks; the ordered scan of 5,000,021 keys read another 24,640, and the detail lookup read six. At the 90% position both modes scanned one million keys in reverse with 10,077 visits each, yet the key scans read 4,931 blocks under custom and just three under generic. Similar scan work need not imply similar reads. Neither comparison isolates a cache effect.
- **Controls:** the hot account and last day each matched two million rows. The account count used 14,393–14,422 visits, all hits. The day count used 10,118–10,127 visits with at most one read. These SQL observations cannot establish the cache state of the [separate HTTP account run](./http-round-costs-10m.md).
- **Different paths:** on a URI miss the extra count never ran. All reads were outside it. The combined failure filter read heavily on both branches under custom and mostly on the count under generic. Neither should be treated as an index-only count.

## Capacity is not residency

The [recorded](../sql_runner.py) time and organization indexes occupied 386.96 and 557.26 MiB respectively, versus 128 MiB of shared buffers in a 768 MiB container. The generic full-window count used the former; the custom parallel count used the latter. These are whole index sizes, **not** measured working sets. The 557.18 MiB account index also exceeded the buffer pool, yet its filtered count needed no shared reads in either observation.

[PostgreSQL buffer counters](https://www.postgresql.org/docs/18/sql-explain.html) include child work and repeated accesses. A read can be served by the operating system. Do not convert these counts into distinct pages, SSD traffic or latency savings. The plans lack read times and residency snapshots. Each prepared statement ran once for correctness before measurement; this was neither a controlled cold start nor a steady-state concurrency test.

## Decision and stopping rule

A small isolated comparison is justified for the first page, cursor and jumps, **not** a new large run. Use the same maintained fixture and memory limit, varying only the shared buffer budget across a measured index-size boundary. Repeat in both orders with equal warm-up. Match plan shape, worker count, index, ordered results and total; separate any plan changes. Include already-hot filters as controls.

Measure shared reads, total visits, read time, CPU and elapsed time separately. If reads fall but elapsed time and CPU do not improve reproducibly, stop pursuing memory as the fix. A change in the hit/read mix alone cannot meet the [30% visit reduction screen](./log-query-costs.md). No SQL, HTTP budget or deployment change follows from this replay.

## Reproduce offline

Run `python3 benchmarks/log_costs.py --buffers REPORT.json` on a complete saved [log-plans](../log_plans.py) report. The default output remains the original totals. Do not add parallel child counters or multiply shared counters by loops.

Verified all 78 prepared statements at 10m and 72 at [10k](./log-plans-10k.md). For each of the 50 full plans, the executed page limit and any primary-key lookup independently accounted for all hits and reads outside the count. All 24 full plans at 10k had zero reads; that scale is not a controlled comparison with 10m. No database was started for this analysis.
