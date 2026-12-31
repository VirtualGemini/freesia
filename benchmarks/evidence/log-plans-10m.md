# HTTP log list SQL · 10m plan attribution · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [10k rehearsal](./log-plans-10k.md) · [Earlier HTTP run](./http-v1-10m-timeouts.md)

**78 verified plans, not an HTTP retest.** First page and cursor retrieval stopped at 21 rows, but both still counted 10 million. A URI miss did the opposite: the page examined every row and the extra count never ran. These paths need different fixes.

## Where the work went

The observations below come from executed branches of the **full statement**, not subtraction of separate probes.

- **First page and cursor:** retrieval used six shared block visits each. Counting took 127,458 and 127,464 visits respectively with the custom parallel organization-index scan, or 117,148 each with the generic time-index scan. Both were index-only, with zero heap fetches, and still traversed 10 million entries. The generic count scan estimated 49,971. The cursor predicate narrows only the page.
- **Combined failure:** 10,000 rows matched result 0, HTTP 500 and business code 500. Unlike the 10k rehearsal, both plans needed the extra count. The custom plan estimated one match, scanned the table twice and sorted for the page. The generic time-index scan rejected 20,294 rows before finding 21, then checked all 10 million for the count. Faster retrieval alone would not fix this path.
- **Two empty results:** the trace-ID lookup needed four visits. Searching for `/absent` followed the time index and rejected all 10 million rows in either mode (2,272,976 visits). Neither empty result ran the extra count.
- **All URIs match:** searching for `api` stopped after 21 rows on the page. Counting all matches took a parallel sequential scan under the custom plan or a time-index scan under the generic plan. The two plans visited 463,198 and 2,272,976 blocks respectively for the count.
- **Numbered jumps:** the 800k offset and midpoint read 800,021 and 5,000,021 ordered keys forward. The 90% position and last page read 1,000,000 and 20 in reverse. In both modes only the selected branch executed. All four jumps still counted 10 million entries.

## Shared block visits

Root shared hits + reads, **custom / generic** (one value if equal). Visits include repeated accesses, not just physical reads. Each column is a separate statement. Do not add the columns or nested plan counters. The isolated jump page uses the verified fixture total, never a cached application total.

| List | Matches | Page | Count | Full |
| --- | ---: | ---: | ---: | ---: |
| latest | 10,000,000 | 6 | 127470 / 117148 | 127464 / 117154 |
| cursor | 10,000,000 | 6 | 127465 / 117148 | 127470 / 117154 |
| hot | 2,000,000 | 10 / 9 | 14422 / 14393 | 14432 / 14402 |
| recent | 2,000,000 | 6 | 10126 / 10118 | 10133 / 10124 |
| crossMonth | 201,681 | 6 | 1001 / 998 | 1007 / 1004 |
| rare | 10,000 | 463198 / 1267 | 463198 / 2272976 | 926396 / 2274243 |
| none | 0 | 4 | 4 | 4 |
| textMiss | 0 | 2272976 | 463198 / 2272976 | 2272976 |
| textMatch | 10,000,000 | 6 | 463198 / 2272976 | 463204 / 2272982 |
| half | 10,000,000 | 25182 | 127454 / 117148 | 152648 / 142330 |
| p90 | 10,000,000 | 10091 | 127471 / 117148 | 137557 / 127239 |
| last | 10,000,000 | 20 | 127475 / 117148 | 127487 / 117168 |
| offset800k | 10,000,000 | 4132 | 127474 / 117148 | 131599 / 121280 |

<details>
<summary>Single EXPLAIN execution times in milliseconds</summary>

One observation per statement and plan mode (custom / generic), after executing the prepared statement once to check its result. Custom ran before generic. Cache state, parallel workers and execution order can affect these figures. They are neither percentiles nor estimates of HTTP latency. Do not subtract times to infer costs or use them to choose a global plan mode.

| List | Page | Count | Full |
| --- | ---: | ---: | ---: |
| latest | 0.02 / 0.01 | 504.68 / 486.86 | 491.30 / 492.58 |
| cursor | 0.02 / 0.02 | 477.20 / 502.94 | 488.85 / 501.55 |
| hot | 0.02 / 0.02 | 52.97 / 82.28 | 54.11 / 87.71 |
| recent | 0.02 / 0.01 | 50.32 / 79.79 | 47.95 / 80.12 |
| crossMonth | 0.02 / 0.01 | 5.95 / 7.42 | 6.51 / 7.54 |
| rare | 2,398.97 / 1.54 | 2,422.22 / 33,607.18 | 2,908.57 / 29,585.90 |
| none | 0.01 / 0.01 | 0.02 / 0.01 | 0.02 / 0.02 |
| textMiss | 30,611.21 / 32,340.73 | 2,211.18 / 31,764.62 | 31,430.38 / 31,812.42 |
| textMatch | 0.03 / 0.03 | 2,576.04 / 31,667.10 | 3,030.86 / 32,227.85 |
| half | 222.90 / 251.57 | 544.83 / 482.19 | 815.28 / 742.02 |
| p90 | 35.41 / 36.56 | 476.56 / 495.87 | 716.08 / 583.85 |
| last | 0.05 / 0.03 | 552.05 / 526.81 | 533.61 / 506.97 |
| offset800k | 30.22 / 29.07 | 468.22 / 499.44 | 528.06 / 528.65 |

</details>

## Scope and reproduction

Clean `3c961f7eb29178a170ae4a963e50694fcea33007`, English V1, seed 42, PostgreSQL 18.4 on Linux/arm64, 2 CPUs / 768 MiB, 128 MB shared buffers, 4 MB work memory. One offline instance, one client, secondary indexes built after loading. All 16 fixture checks passed. For each of the 13 lists, [the runner](../log_plans.py) checked the page order, lookahead and exact total against reference results and verified the forced plan mode. The detail endpoint is not a list.

The [historical window](../http_cases.py) spans September 3 through December 31, 2025 UTC. The fixture generator, cursor page fingerprint and PostgreSQL image match the earlier HTTP run. The input hashes differ: the [offline loader](../benchmark.py) and [HTTP loader](../http_stack.py) use different isolation guards and schema provisioning. These are separate runs. Neither forced plan identifies the one selected by JDBC during an HTTP timeout. No new HTTP, concurrency or capacity verdict.

Run only on an approved isolated host. Clean up even on failure:

```sh
make benchmark-prepare SCALE=10m CONFIRM_LARGE=10m INDEX_BUILD=after BENCH_LANGUAGE=en
RUN=YOUR_RUN_ID
python3 benchmarks/sql_runner.py "$RUN" --suite log-plans
make benchmark-clean RUN="$RUN"
```

- Dataset: `1ec268cb43bda47c3082d6b972b352b5a8f2b4e85eba64777f0b64787296f9dc`
- Cursor page: `b20de25efaec202bff8dceef94254e3e2e2b5d4bf622af50eff7ce13ccfa327b`
- PostgreSQL image: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`
