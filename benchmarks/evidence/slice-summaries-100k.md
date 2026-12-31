# Exact daily counts and newest keys · 100k API logs

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Why test both branches?](./log-query-costs.md)

**Do not deploy this query.** All 1,184 results were exact and no read spilled. **365/390 targets** saved at least 30% of root shared block visits; **202/202 controls** stayed within +5%. All 25 misses occurred when 60,334 rows were outside the summary. In that case the UI query did more work than the original on every call.

## Where coverage mattered

Same linked distribution and heap, 10,000 matching failures, 16 successive failure calls per comparison. The UI binds result and HTTP status without dates; the benchmark adds business code and the inclusive 120-day window. All filters retain the same total in this table.

| Raw tail | UI: V1 → trial | Passed | Benchmark: V1 → trial | Passed |
| ---: | ---: | ---: | ---: | ---: |
| 0 | 4,610–4,616 → 122 | 16/16 | 4,610–6,392 → 116 | 16/16 |
| 20,000 | 4,610–4,616 → 1,222 | 16/16 | 4,610–6,392 → 1,219–1,392 | 16/16 |
| 60,334 | 4,610–4,616 → 4,697 | 0/16 | 4,610–6,392 → 3,955–4,694 | 7/16 |
| No coverage (control) | unchanged | 16/16 | unchanged | 16/16 |

With the largest partial tail, 3,967 failures were summarized and 6,033 remained raw:

- **UI, named custom, call 5:** 4,610 → 4,697 (+1.89%). The tail scan touched all 4,594 heap blocks, rejecting 93,967 rows. Add three visits before the covered interval, 16 for the summary and 84 for the 21 detail lookups. Fewer raw matches did not mean fewer heap blocks.
- **Benchmark, call 5:** 4,610 → 4,694 (+1.82%). Same full heap scan, no leading edge. **Call 11:** both plans were generic, 6,392 → 3,955 (−38.13%). The candidate used 3,855 visits on the time index path, including heap access. Only the seven generic pairs passed. Do not infer a universal coverage threshold or force a plan from these observations.

## Other targets

Full fixture coverage. Each cell shows total matches and the observed range of root hits + reads before → after. All 310 pairs passed, including empty results and all automatic plan modes observed. The last day is a bounded triple, not a separate UI filter.

| Distribution | UI (23 pairs) | Benchmark (31 pairs) | Last day (8 pairs) |
| --- | --- | --- | --- |
| Original | 100: 5,829–9,194 → 106 | 100: 7,226–9,194 → 100 | 20: 1,026–1,199 → 96 |
| Linked | 10,000: 4,610–4,616 → 122 | 10,000: 4,610–6,392 → 116 | 2,000: 1,292–2,206 → 116 |
| Independent | 1,000: 4,725–4,731 → 154 | 100: 5,908–7,690 → 148 | 20: 1,103–1,276 → 144 |
| Recovered | 10,000: 10,336–10,342 → 106 | 10,000: 10,336–12,118 → 100–106 | 0: 1,103–1,276 → 16 |
| Many codes | 10,000: 4,610–4,616 → 282 | 100: 7,652–9,194 → 276 | 20: 1,103–1,276 → 272 |

- **Partial edges:** independent triple, noon UTC September 3 through noon December 31, 2025. The partial first and last days stayed raw. 89 matches, 5,921–7,041 → 730–807; 16/16 passed.
- **Controls:** all 90 success pairs improved (4,599–4,605 → 100–288). All 80 unfiltered pairs and 32 no-coverage pairs used the original statement with unchanged visits.
- The first three profiles reuse the [sparse, correlated and independent distributions](./failure-reuse-100k.md). Recovered puts all failures in the oldest tenth. Many codes gives 10,000 failures 9,901 distinct business codes. These are synthetic stress cases, not a model of production frequency.

## Build work is separate

The [builder](../slice_queries.py) creates a logged table without indexes. It sorts all qualifying events and trims ordered arrays **after** aggregation. The stored-key cap does not bound build memory. Each build used 4,600 shared visits. Six builds wrote temporary blocks even though none of the reads did.

| Profile / coverage | Covered rows | Groups | Stored keys | KiB | Temp blocks written | Build ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Original | 100,000 | 200 | 2,620 | 136 | 713 | 58.695 |
| Linked | 100,000 | 240 | 5,040 | 264 | 713 | 55.700 |
| Linked before Dec 31 | 80,000 | 238 | 4,998 | 264 | 570 | 46.775 |
| Linked before Nov 1 | 39,666 | 118 | 2,478 | 136 | 0 | 26.528 |
| Independent | 100,000 | 920 | 12,403 | 520 | 713 | 67.019 |
| Recovered | 100,000 | 121 | 2,541 | 136 | 713 | 55.768 |
| Many codes | 100,000 | 10,101 | 12,520 | 1,544 | 713 | 58.787 |

Size uses total relation bytes. Time is one instrumented CREATE TABLE AS execution per row above, excluding grants and ANALYZE, not an ongoing refresh cost or write benchmark.

## Protocol and limits

Run `python3 benchmarks/slice_summaries.py --scale 100k`. The [runner](../slice_summaries.py) uses a fresh physical connection per arm and history. It compares the same call positions, not the best plans. Both arms read the same static heap under automatic planning. Per profile: UI and benchmark each run 16 failures and a separate history of nine successes then seven failures. The benchmark also alternates wide and final-day failures for 16 calls. Add 16 unfiltered controls. Extra coverage and partial-edge trials use steady failures only. These are logical visits including repeated hits, not physical reads, throughput or HTTP latency.

- A complete UTC event day groups by result, HTTP status and nullable business code. Its 22nd key cannot reach the global top 21 because all 21 predecessors also qualify. The [trial SQL](../slice_queries.py) merges group keys and raw edges, sums exact counts, then retrieves the original projection in one statement. An independently counted and sorted raw page checks every returned field, NULL, timestamp, total and ordered ID, including lookahead and the zero-total sentinel. [10k tests](../test_slice_queries.py) cover 0/20/21/22, ties, out-of-order events, gaps, nullable codes, out-of-window rows and inclusive edges.
- Only global first pages of size 20 were studied. Coverage is one known contiguous interval, supplied by the fixture, not inferred from stored groups. No cursor, jump, restricted scope, arbitrary substring or other page size is accelerated. A missing coverage interval uses raw SQL. The actual application is untouched.
- Clean inputs at `e4f6a6293146de19de21a8679929a04cc19f9d9f`. English V1, seed 42, indexes after load. PostgreSQL 18.4 Linux arm64, 2 CPUs, 768 MiB, 128 MB shared buffers, 4 MB work memory. Java 25.0.5.1, 1 CPU, 256 MiB; pgJDBC 42.7.15, prepare threshold 5. Dataset and driver SHA-256 match the [reuse study](./failure-reuse-100k.md). An earlier incomplete run stopped at an invalid empty parameter list in the unfiltered oracle; no calls from it are included.

**Stop at the read screen.** A production design would also have to prove same-transaction invalidation for late arrivals, deletes exposing a former 22nd key, creation-time cleanup, backfills and restores. Neither snapshot-safe fallback under concurrent writes nor the 5% write-loss limit was tested. No larger run or capacity claim follows.
