# API log lists: which work has to change?

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [10m SQL plans](./log-plans-10m.md) · [10m HTTP diagnostics](./http-v1-10m-timeouts.md)

**Stop tuning page retrieval in isolation.** On the historical first page and cursor, even free retrieval would save less than 0.006% of shared visits if the count stayed unchanged. On a URI miss, a free count would save nothing. Combined failures need attention on **both** branches. Keep the application and V1 unchanged.

## Replay the evidence

Run `python3 benchmarks/log_costs.py REPORT.json` on a saved, complete [log-plans](../log_plans.py) report. No database is needed. The following rows are from the 10m report, not a new load test.

| List | Mode | Root | Full count | Outside count | Outside % |
| --- | --- | ---: | ---: | ---: | ---: |
| latest | custom | 127,464 | 127,458 | 6 | 0.0047% |
| latest | generic | 117,154 | 117,148 | 6 | 0.0051% |
| cursor | custom | 127,470 | 127,464 | 6 | 0.0047% |
| cursor | generic | 117,154 | 117,148 | 6 | 0.0051% |
| rare | custom | 926,396 | 463,198 | 463,198 | 50.0000% |
| rare | generic | 2,274,243 | 2,272,976 | 1,267 | 0.0557% |
| none | custom | 4 | 0 | 4 | 100.0000% |
| none | generic | 4 | 0 | 4 | 100.0000% |
| textMiss | custom | 2,272,976 | 0 | 2,272,976 | 100.0000% |
| textMiss | generic | 2,272,976 | 0 | 2,272,976 | 100.0000% |
| textMatch | custom | 463,204 | 463,198 | 6 | 0.0013% |
| textMatch | generic | 2,272,982 | 2,272,976 | 6 | 0.0003% |
| half | custom | 152,648 | 127,466 | 25,182 | 16.4968% |
| half | generic | 142,330 | 117,148 | 25,182 | 17.6927% |

For one full statement, let `R` be root shared hits + reads and `C` the inclusive aggregate for the full count. Use the final aggregate once, not its parallel children. For a materialized first page use the conditional count subplan, not the aggregate over the page. Zero loops means zero extra visits. `R − C` includes retrieval, joins and other work outside that count. It is **not** the standalone page probe.

At the [30% work screen](./failure-index-100k.md), a change leaving the count untouched needs `C ≤ 0.70 × R` even if all other work disappears. A count-only change needs `C ≥ 0.30 × R` if the rest stays fixed. Neither is sufficient. These bounds apply to the observed plan with the specified work held constant, not to changed plans, elapsed time, physical reads or [HTTP acceptance](../http_budget.py). Forced modes do not identify the plan used by a timed-out request.

## Three different limits

1. **Exact totals.** [Pagination](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/management/query/LogConditions.java) uses the same statement snapshot for the authorized total and ordered page. A cursor limits only retrieval. With no exact summary, the full-window index-only counts visited 10m entries even with zero heap fetches. An older matching row can change the total without changing the first 21 keys. All four numbered jumps still counted the window. Even at the midpoint, where retrieval traversed 5,000,021 keys, the work outside the count was at most 17.6927% of visits in these plans.
2. **Literal URI search.** A qualifying first page with fewer than 21 matches proves the total. Both empty searches skipped the extra count, but the trace-ID miss took just four visits. With no [V1](../../freesia-admin/freesia-system/src/main/resources/db/migration/en/V1__create_product_schema.sql) path to exclude an arbitrary substring, the ordered URI search rejected all 10m rows. One unseen match would invalidate that empty result. When every URI matched, retrieval stopped at 21 and the count had to examine all 10m. A [window count](./uri-scan-100k.md) passed only 2/6 targets, both oldest-21 cases, and spilled in four broad plans. Prefixes, wildcards and the current route list cannot substitute for literal matching on stored values.
3. **Combined failures.** The [10k rehearsal](./log-plans-10k.md) found ten matches and skipped the extra count. At 10m, 10,000 matches triggered it. Custom scanned twice; generic found 21 matches after rejecting 20,294, then scanned the whole window for the count. Do not force a global plan or ship the tested index: [JDBC reuse](./failure-reuse-100k.md) reversed the winner across distributions. A generic plan cannot infer `result=0` from a parameter that can also mean success. The [partial index](./failure-index-100k.md) helped none of 49 generic failure calls; even when used, the dense UI count touched every heap block. Only 59/186 failure pairs met the screen, and one comparable write round exceeded the 5% loss limit.

The [UI](../../freesia-web/src/views/system/log/modules/api-log-search.vue) does not require dates or send a business code. The [HTTP cases](../http_cases.py) deliberately bound history; `rare` also binds business code. A global row count cannot stand in for a time window. HTTP status alone does not determine result or nullable business code.

## Which path first?

Use the [constant-rate profile](../mixed_reads.py) as weights, not as observed traffic. For each mode separately, multiply each 10m root by its scheduled starts: `5 latest + 3 cursor + 2 hot + 2 recent + 2 rare + 2 none`. Only the 16 list starts are modeled. Four detail starts, URI searches, jumps, auditing, writes and contention are outside this calculation.

| Forced mode | Weighted visits | Two combined failure lists | Eight first / cursor lists |
| --- | ---: | ---: | ---: |
| Custom | 2,921,660 | 1,852,792 (63.42%) | 1,019,730 (34.90%) |
| Generic | 5,534,778 | 4,548,486 (82.18%) | 937,232 (16.93%) |

These are two scenarios, not bounds on actual traffic or throughput. The separate [HTTP run](./http-v1-10m-timeouts.md) finished only 33/42 rounds. The first page, cursor and four jumps exceeded their P95 limits in all 18 rounds. The three timeouts have no valid percentiles; omitting them would hide the failure filter and both URI extremes.

## Next decision: can exact historical summaries pay for themselves?

Test **one read-side hypothesis** on a disposable small fixture before designing write maintenance. For complete, covered UTC event-time slices, group by result, HTTP status and nullable business code. Store exact counts **and the newest 21 ordered keys per group**. Limit the trial to authorized global first pages of size 20 with only these filters or time bounds.

1. Sum exact counts for the matching groups and count raw matches in uncovered intervals and partial edges.
2. Merge the group keys with the newest 21 raw matches, ordered by `(api_time, id)` descending. A group's 22nd row already has 21 matching predecessors, so cannot reach the global top 21. This argument fails if any predicate can exclude an individual predecessor within the group.
3. Fetch details for the final keys and return the total even if the page is empty, all in one statement snapshot.

This targets both failure scans without assuming correlated outcomes. It is not a URI, cursor or deep-jump solution.

- First compare against raw SQL on a static snapshot. Include both UI and benchmark inputs, ties, NULLs, 0/20/21/22 matches, sparse, dense and recovered failures, many distinct codes, and a growing unsummarized tail. The [fixture](../datasets/generate.sql) puts 20% of rows on the final day: leaving that day open still requires evaluating 2m rows for a full-window failure count on 10m, with the current access paths. Never infer historical density from the newest rows. Keep unsupported shapes and restricted scopes on the original query.
- Reject any mismatch in totals, lookahead, order or projection, spills, less than 30% savings on any target or over 5% more visits on controls. Include summary and detail reads, storage and build work. If even this optimistic read test fails, stop.
- **Not deployable on read results alone.** A time boundary does not make rows immutable. A later [insert](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/access/mapper/ApiLogWrites.java), backfill, restore or [cleanup](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/lifecycle/mapper/ArchiveWrites.java) by creation time can invalidate a slice. Deleting a top key can require the former 22nd row. Require transactionally enforced invalidation or exact replacement, no overlap or gaps, and same-snapshot fallback to raw rows. Stop if those guarantees or the 5% write-loss limit cannot be met. No cached totals, weaker search, schema rollout or larger run follows from this analysis.
