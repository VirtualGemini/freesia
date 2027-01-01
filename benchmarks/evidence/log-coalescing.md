# Can simultaneous API log reads share a statement?

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [10m round costs](./http-round-costs-10m.md)

**Do not introduce a batching delay or reuse in-flight results.** The best case removes seven of eight list statements. With the same eight clients and identical inputs, a 25 ms gap between authorized callers removes none at any tested wait. These are synthetic upper bounds, not measured savings.

## What the HTTP run cannot tell us

The [k6 trial](../k6/trial.ts) logs in once and resolves one path in setup. All eight clients reuse that session and path for 125 iterations each. This maximizes key reuse, but clients run independently. The [saved round metrics](../k6_runner.py) lack individual authorization and dispatch timestamps. Overlap in HTTP duration, a high P95 or eight active connections cannot establish that two callers were ready **before** either SQL statement started.

For example, the first statement takes its snapshot at 5 ms, a matching insert commits at 6 ms, and a second request arrives at 7 ms. Even if the first result arrives at 500 ms, returning it to the second reader could omit the insert from both the page and the exact total. Reusing only the total can also give a numbered jump the wrong reverse offset.

## What would have to remain true

- Each request must pass [session and permission checks](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/management/service/LogManagement.java) independently, under its own [grant lock](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/iam/internal/authorization/service/GlobalAccess.java). No permission decision, token or HTTP response is shared. Waiting inside this path holds transactions and connections, potentially delaying grant changes.
- The model restricts sharing to one instance, the same synthetic actor and session, effective scope, locale and complete API list parameters. [Locations](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/location/service/LocationLocalizer.java) depend on locale. Even with [global access](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/iam/internal/authorization/service/AuditAuthorization.java), the model does not merge across users. Labels stand for equality, not credentials.
- Seal the group **before** dispatch. Only the [single statement](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/management/query/LogConditions.java) for the entire page, lookahead and exact total is a candidate. No late joins, result cache, split counts or cross-page sharing. The model assumes no prior writes or existing transaction snapshots that require a different view.
- Every timed search still needs its own trace, [audit and commit outcome](../../freesia-admin/freesia-system/src/main/java/com/freesia/system/audit/internal/operation/service/AuditedTransactions.java). Passive reads retain their original behavior. Cancellation of one caller must not cancel another's work; individual deadlines, rollback and unknown commit outcomes cannot be inherited from a leader. The model assumes successful reads and verifies neither transaction isolation nor cancellation in the application.

## How much could grouping save?

Run `python3 benchmarks/log_coalescing.py` from the repository root. The [model](../log_coalescing.py) uses 125 separate waves of eight authorized requests each. These are **not** reconstructed k6 waves. A letter identifies an actor/session querying the same [historical first page](../http_cases.py). The gap separates successive ready times. Columns are maximum added wait, **not SQL duration**. Entries are the minimum number of list statements left out of 1,000. The number of required audits does not fall.

Within each wave, start with the earliest ungrouped caller. At its deadline, include every identical caller already ready, including ties. No legal group containing the first caller can include anyone later. Moving eligible callers into this group cannot add a group, so repeating the rule minimizes statements under the model. The [tests](../test_log_coalescing.py) independently enumerate legal partitions. Real scheduling, pool contention and the effect of earlier responses on later arrivals are excluded.

- At a 1 ms gap and 1 ms wait, `AABBCCDD` saves 50% and `ABCDABCD` saves nothing. Across all 105 ways to place four pairs, just seven reach 30%. The second table weights each ordering equally; this is **not** a probability estimate for production.
- With one actor, [six different list requests](../http_cases.py) (first page, cursor, midpoint, 90%, last and offset 800k) plus repeats of the first page and cursor save at most 25%, even when all are ready together. They use the same count predicate but require different page results.
- To eliminate 300 of 1,000 statements with groups of at most eight, at least **343** requests must participate in non-singleton groups (300 saved plus at least 43 executions). With pairs only, at least **600** must participate. This screens statement counts only, not CPU, block visits, write regressions or HTTP latency.

| Ready order | Gap (ms) | 0 ms | 1 ms | 5 ms | 10 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| AAAAAAAA | 0 | 125 | 125 | 125 | 125 |
| AAAAAAAA | 1 | 1000 | 500 | 250 | 125 |
| AAAAAAAA | 5 | 1000 | 1000 | 500 | 375 |
| AAAAAAAA | 25 | 1000 | 1000 | 1000 | 1000 |
| AAAAAAAA | 200 | 1000 | 1000 | 1000 | 1000 |
| ABABABAB | 0 | 250 | 250 | 250 | 250 |
| ABABABAB | 1 | 1000 | 1000 | 500 | 250 |
| ABABABAB | 5 | 1000 | 1000 | 1000 | 500 |
| ABABABAB | 25 | 1000 | 1000 | 1000 | 1000 |
| ABABABAB | 200 | 1000 | 1000 | 1000 | 1000 |
| ABCDABCD | 0 | 500 | 500 | 500 | 500 |
| ABCDABCD | 1 | 1000 | 1000 | 500 | 500 |
| ABCDABCD | 5 | 1000 | 1000 | 1000 | 1000 |
| ABCDABCD | 25 | 1000 | 1000 | 1000 | 1000 |
| ABCDABCD | 200 | 1000 | 1000 | 1000 | 1000 |
| AABBCCDD | 0 | 500 | 500 | 500 | 500 |
| AABBCCDD | 1 | 1000 | 500 | 500 | 500 |
| AABBCCDD | 5 | 1000 | 1000 | 500 | 500 |
| AABBCCDD | 25 | 1000 | 1000 | 1000 | 1000 |
| AABBCCDD | 200 | 1000 | 1000 | 1000 | 1000 |
| ABCDEFGH | 0 | 1000 | 1000 | 1000 | 1000 |
| ABCDEFGH | 1 | 1000 | 1000 | 1000 | 1000 |
| ABCDEFGH | 5 | 1000 | 1000 | 1000 | 1000 |
| ABCDEFGH | 25 | 1000 | 1000 | 1000 | 1000 |
| ABCDEFGH | 200 | 1000 | 1000 | 1000 | 1000 |

| Pair order sensitivity (1 ms gap) | Min saved | Max saved | Mean saved | At least 30% |
| --- | ---: | ---: | ---: | ---: |
| 0 ms | 0.0% | 0.0% | 0.00% | 0/105 |
| 1 ms | 0.0% | 50.0% | 12.50% | 7/105 |
| 5 ms | 25.0% | 50.0% | 44.64% | 102/105 |
| 10 ms | 50.0% | 50.0% | 50.00% | 105/105 |

Six list queries, two repeats, one actor, all ready: 750 statements per 1000 reads.

## Decision

The [previous review](./http-round-costs-10m.md) identifies expensive full-window counts, not evidence of repeated eligible arrivals. Keep the current query and v1 limits. Before reconsidering, measure eligible overlap without making requests wait, with distinct sessions and pages as controls. Aggregate counts only, without exporting identities, parameters or tokens. Even a favorable bound would still require independent correctness, cancellation, audit, pool and latency tests. No new load was run here.
