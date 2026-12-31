# URI first pages · 100k rows · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Previous SQL diagnosis](./log-plans-10m.md)

**Keep the current query.** Counting matches with `count(*) OVER ()` before fetching the first 21 rows by primary key returned the right data in all 24 comparisons. It saved about half the shared block visits when the only 21 matches were the oldest rows. It did not solve the miss and spilled to temporary files on broad searches.

## Decision criteria

Set before the run, applied per pair without averaging:

- Reduce shared visits by at least 30% for each full-window miss and for `old21`. Only the two `old21` pairs passed out of six.
- Limit increases elsewhere to 5%. Four of 18 exceeded that limit: both modes of `dayAll` and `tie`. The latter cost just 12 extra visits.
- No temporary blocks or second full scan to fetch details. The candidate used at most 21 primary-key lookups, but all four `all` plans wrote 416 temporary blocks each. They read 522 each under custom plans and 107 each under generic plans. The current query used no temporary blocks.

## Shared block visits

Current → window, using root shared hits + reads of each complete statement. Visits include repeated accesses, not just physical reads. Percentages are changes in visits, **not latency**. Compare within a row only.

| Stage | Case | Matches | Forced custom | Forced generic |
| --- | --- | ---: | ---: | ---: |
| original | miss | 0 | 5,991 → 4,594 (-23.32%) | 5,991 → 5,991 (+0.00%) |
| original | all | 100,000 | 4,599 → 4,678 (+1.72%) | 5,996 → 6,075 (+1.32%) |
| original | brand | 5,000 | 4,622 → 4,678 (+1.21%) | 6,019 → 6,075 (+0.93%) |
| original | dayMiss | 0 | 1,199 → 1,026 (-14.43%) | 1,199 → 1,199 (+0.00%) |
| original | dayAll | 20,000 | 1,031 → 1,110 (+7.66%) | 1,204 → 1,283 (+6.56%) |
| original | tie | 3 | 4 → 16 (+300.00%) | 4 → 16 (+300.00%) |
| edges | miss | 0 | 5,999 → 4,596 (-23.39%) | 5,999 → 5,999 (+0.00%) |
| edges | all | 100,000 | 4,601 → 4,680 (+1.72%) | 6,004 → 6,083 (+1.32%) |
| edges | old20 | 20 | 5,999 → 4,676 (-22.05%) | 5,999 → 6,079 (+1.33%) |
| edges | old21 | 21 | 10,595 → 4,680 (-55.83%) | 11,998 → 6,083 (-49.30%) |
| edges | old22 | 22 | 10,594 → 4,680 (-55.82%) | 11,997 → 6,083 (-49.30%) |
| edges | new22 | 22 | 4,601 → 4,680 (+1.72%) | 6,004 → 6,083 (+1.32%) |

## Why the result changes

- **Miss:** the current extra count never executed. Both queries rejected 100,000 rows. The custom candidate switched from the time index to a sequential scan; the generic candidate kept the time index.
- **Location matters:** the current query can infer the total for 20 matches. At 21 it counts separately. Finding 21 near the oldest end already requires traversing almost the entire time index, so avoiding a second pass helps. With 22 recent matches the page stops early; the same number of matches at the opposite end produces a different outcome.
- **Dense results:** the limit bounds detail lookups, not the input to the window function. Both modes fed 100,000 matches to `WindowAgg` for `all`, even when it returned only 21 keys.

## Reproduction

Run `python3 benchmarks/uri_scan.py --scale 100k --language en`. The [runner](../uri_scan.py) binds the [historical HTTP bounds](../http_cases.py) and fixed literal URI substrings. The original stage also checks the last day and a single timestamp shared by three rows. The edges stage marks just the oldest and newest 22 URIs each, then vacuums and analyzes the disposable table. The manifest describes the original stage.

Each stage is static during comparisons. Each variant returns the exact total and page in one statement. An independent count and ordered page using `position` check the entire CSV, including NULLs, tie order, lookahead and the zero-total row. All 16 fixture checks and 48 plans passed correctness checks. This is one diagnostic run, not automatic JDBC plan selection, an HTTP test or evidence at larger scales.

- Clean inputs at `883d13781b4b9c29b2f5c9257577f0d1d0509ea5`, English V1, seed 42, secondary indexes built after loading.
- PostgreSQL 18.4, Linux arm64, 2 CPUs, 768 MiB, `shared_buffers=128MB`, `work_mem=4MB`.
- Image: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
- Dataset SHA-256: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`
