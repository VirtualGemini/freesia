# HTTP log list SQL · 10k plan rehearsal · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [10m HTTP observations](./http-v1-10m-timeouts.md)

**72 verified plans, not an HTTP retest.** The same empty result can require two block visits or 606. The cursor limits retrieval, not the exact count. Midpoint jumps read more keys than later pages. These are observations on 10,000 synthetic rows, not proof of the plan chosen during an HTTP timeout.

## Work by statement

Each cell is **custom / generic** root shared block visits (hits + reads, excluding planning). Single values mean both were equal. Each column is an independent statement, not a breakdown to sum. In particular, a standalone count runs even where the complete query skipped it.

| List | Matches | Page | Count | Full |
| --- | ---: | ---: | ---: | ---: |
| latest | 10,000 | 5 | 52 | 57 |
| cursor | 10,000 | 5 | 52 | 57 |
| hot | 2,000 | 11 / 9 | 17 | 28 / 26 |
| recent | 2,000 | 5 | 12 | 17 |
| crossMonth | 201 | 4 | 4 | 8 |
| rare | 10 | 458 / 606 | 458 / 606 | 458 / 606 |
| none | 0 | 2 | 2 | 2 |
| textMiss | 0 | 606 | 458 / 606 | 606 |
| textMatch | 10,000 | 5 | 458 / 606 | 463 / 611 |
| half | 10,000 | 31 | 52 | 83 |
| p90 | 10,000 | 12 | 52 | 64 |
| last | 10,000 | 6 | 52 | 58 |

## Which branches ran?

- **First and next page:** both returned 21 rows before dropping the lookahead. Their time-index-only count scans visited all 10,000 entries without a heap fetch. The generic plan estimated 50 rows for that scan. The custom plan estimated 10,000. Neither estimate changed the result or reduced the work.
- **Empty results:** the trace-ID miss used the trace index. Both URI miss plans followed the time index and rejected all 10,000 rows. Neither miss executed the extra count. Optimizing only the count cannot remove this search.
- **All URIs match:** the page stopped after 21 rows. The count scanned 10,000 rows sequentially under the custom plan and through the time index under the generic plan. This is a different problem from the URI miss.
- **Combined failure:** both plans removed 9,990 rows to find ten. The custom plan used a sequential scan and sort, the generic plan a time-index scan. Both skipped the extra count. At 10m, 10,000 matches exceed the 20-row page, so that shortcut cannot apply. The 10k result does not establish the larger plan.
- **Jumps:** the midpoint tie chose forward (5,021 keys). The 90% position and last page chose reverse (1,000 and 20 keys). The other branch never ran. All three counts still scanned 10,000 entries. At 10m the same [branch logic](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/management/query/LogConditions.java) requests 5,000,021, 1,000,000 and 20 ordered keys respectively, including skipped keys. That arithmetic predicts relative work, not elapsed time.

## Reproduce

Clean `d0571c7e47dd1a7c6b3e98ab554801379a90aab4`, English V1, seed 42, PostgreSQL 18.4, 2 CPUs / 768 MiB. All 16 dataset checks passed. One offline instance with serial read-only sessions. No application or concurrent clients. `offset800k` is unavailable at 10k; detail is not a list. Each type of plan was forced, not observed in a connection pool. Cache state and optimizer statistics may vary.

```sh
make benchmark-prepare SCALE=10k INDEX_BUILD=after BENCH_LANGUAGE=en
RUN=YOUR_RUN_ID
python3 benchmarks/sql_runner.py "$RUN" --suite log-plans
make benchmark-clean RUN="$RUN"
```

- Dataset: `cdfc1ad038c9658f4b10b6a45e72c1d8e501cf74db35e2c8880668ba9956c7ee`
- Cursor page: `669615e06111ae1a781be000d651c01f0b8a04287e8c2d3b25b343d2d544b071`
- PostgreSQL image: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
