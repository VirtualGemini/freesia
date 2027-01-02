# Can a sparse index replace the late-insert trigger?

**No.** The indexed delta preserved the busy day on a late insert, but it did not clear the write budget and it requires a stronger lock than the [trigger alternative](https://github.com/VirtualGemini/freesia/pull/134). Keep it out of the application.

[Runner](../late_trial.py) · [Queries](../late_index.py) · [Fixture DDL](../datasets/late_index.sql) · [Transaction checks](../test_late_index.py)

Run `python3 benchmarks/late_trial.py` with no arguments. Revision `beeb2475`, clean tree. English V1, seed 42, indexes after load. Two sequential offline PostgreSQL 18.4 containers, each limited to 2 CPUs and 768 MiB. No application changes.

## Mechanism and trade-offs

- Keep the event table unpartitioned. A timestamp default records the most recent fence at insertion. An unvalidated check rejects stale explicit values on new writes without rewriting old rows. Only rows with `api_time < accepted_from` enter the partial index. There is no INSERT trigger. Ordinary appends still pay for a column, a check and an index predicate.
- A separate repeatable-read build counts only non-deltas before the fence. Combine fully covered UTC spans with matching indexed deltas and the raw complement in one statement. The prefix end is exclusive. Rank the spans for jumps, then seek the actual keys on the original table. The time index remains available. Unsupported filters and restricted scopes keep the original query.
- Edits move the new row into the delta set. Deleting or changing a non-delta invalidates its original day in the same transaction. Missing and invalid days use raw counts. Rebuilding a day does not absorb its deltas: they remain indexed until deleted. Truncation clears the summaries.
- **Operational cost:** advancing the fence now requires an exclusive table lock even against ordinary readers. The 10k test held an open read and verified that advancement failed immediately. After releasing that lock, the same older snapshot inserted under the new default. An explicit obsolete fence failed the check. The test also checked rollback, prefix boundaries, late edits and deletes, bulk removal, missing coverage, truncation and exact projections. No attempt to estimate how often a busy service would allow advancement.

## Reads · 100,000 events

The fixture had 120 spans, 442 groups and just three route strings. 99,166 events were covered; 834 remained raw. Setup took 0.179 s. Before new appends the partial index used 8,192 bytes and summary relations 106,496 bytes, in addition to the original 76,079,104 bytes. This does not measure steady-state storage after writes.

Compare original SQL and model SQL on the same instrumented fixture. Count root shared hits plus reads, not distinct blocks. Require at least 30% fewer visits per target, at most 5% more for hot account, trace miss, recent and cross-month controls, and no temp blocks. Compare complete results, exact totals, order and lookahead in both forced plan modes. The SQL timing probe uses the simple protocol, eight clients, one warm-up per client and three alternating pairs of 1,000 calls per arm. Times are milliseconds; dashes are plan-only comparisons.

| Case | Custom visits | Generic visits | Original P95 | Model P95 | Original P99 | Model P99 |
| --- | --- | --- | --- | --- | --- | --- |
| latest | 717 → 20 | 501 → 258 | 24.039 / 24.567 / 24.105 | 3.325 / 3.116 / 2.883 | 27.46 / 33.84 / 27.992 | 4.423 / 4.186 / 4.016 |
| cursor | 717 → 20 | 501 → 258 | 24.381 / 24.607 / 25.089 | 3.447 / 2.855 / 2.883 | 27.561 / 27.597 / 29.008 | 4.764 / 3.695 / 3.642 |
| hot | 156 → 156 | 155 → 155 | — | — | — | — |
| recent | 107 → 20 | 107 → 20 | — | — | — | — |
| crossMonth | 20 → 20 | 20 → 20 | — | — | — | — |
| rare | 9188 → 1393 | 7226 → 1631 | 84.76 / 89.301 / 87.74 | 11.821 / 10.921 / 10.918 | 97.534 / 108.512 / 108.705 | 13.912 / 13.637 / 14.046 |
| none | 3 → 3 | 3 → 3 | — | — | — | — |
| textMiss | 5991 → 64 | 5991 → 302 | 100.93 / 99.527 / 98.47 | 6.238 / 5.389 / 5.56 | 108.425 / 111.177 / 104.014 | 7.683 / 8.885 / 7.417 |
| textMatch | 4599 → 153 | 5996 → 391 | 178.126 / 176.284 / 176.007 | 6.017 / 6.132 / 6.065 | 193.965 / 195.931 / 194.991 | 7.435 / 7.516 / 7.829 |
| half | 969 → 105 | 753 → 343 | 32.618 / 30.296 / 33.724 | 3.909 / 3.945 / 3.908 | 50.544 / 32.335 / 44.466 | 5.353 / 5.52 / 5.556 |
| p90 | 770 → 104 | 554 → 342 | — | — | — | — |
| last | 720 → 102 | 504 → 340 | — | — | — | — |

All 24 comparisons passed the logical work screen. Timings are diagnostic only: CPU throttling in 19/36 arms, three samples reporting zero microseconds. The generic first page probed an empty delta index 120 times, accounting for 240 of 258 visits. The custom plan probed once. A generic plan can pay per day even with no late traffic.

### Late insert and edit

To stay within 100k, remove one event from the unsummarized tail, refresh, then insert a single late failure just before the fence. The day remains eligible. Next, edit an ordinary event on that same busy day, forcing raw fallback. The latter is a control (5% limit), not a claim of 30% savings. All eight comparisons in each state passed, including the output check.

| Case | After late insert · custom | Generic | After edit · custom | Generic |
| --- | --- | --- | --- | --- |
| latest | 723 → 28 | 503 → 348 | 726 → 125 | 504 → 441 |
| rare | 9188 → 1358 | 7171 → 1678 | 9188 → 2477 | 7171 → 2794 |
| textMatch | 4599 → 159 | 5998 → 479 | 4599 → 1304 | 5998 → 1621 |
| textMiss | 5993 → 70 | 5993 → 390 | 5993 → 1215 | 5993 → 1532 |

## Single-event appends

For every arm, copy the same 10k seed into a fresh table with all V1 indexes, vacuum, analyze and checkpoint. A and B use V1, I adds the model. Warm with 2,000 appends and time 8,000 single-event prepared transactions with 0.1% failures. Check receipts, counts and traces. Ordinary inserts must leave the delta index logically empty and all summaries valid. Require B within ±5% of A, I at least 95% of both, no throttling and no zero durations. TPS rounded for display.

| Writers | Order | A | B | I | I vs A | I vs B | Stable |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | --- |
| 2 | AIB | 15213 | 15769 | 15362 | +0.98% | -2.58% | True |
| 2 | IBA | 15325 | 14790 | 15466 | +0.93% | +4.57% | True |
| 2 | BAI | 14518 | 15638 | 14550 | +0.23% | -6.95% | False |
| 8 | BIA | 34002 | 33645 | 31878 | -6.25% | -5.25% | True |
| 8 | IAB | 34057 | 34310 | 33508 | -1.61% | -2.34% | True |
| 8 | ABI | 33473 | 33286 | 33256 | -0.65% | -0.09% | True |

**Decision: 4/6 qualified.** All receipts reconciled, with no throttled or zero-duration timed writes. BAI drifted 7.72% between baselines and is inconclusive. In BIA the eight-writer candidate lost 6.25% and 5.25% against stable baselines. Neither a retry nor averaging with the faster rounds is justified. These are separate runs from the trigger experiment, not a paired estimate of the difference between the two models.

The exclusive lock, growing delta set and failed write screen rule out adopting this model. Stop before any migration or scale-up. This does not validate sustained refresh, selective restore, bypassed triggers, diverse routes, HTTP, mixed traffic or large datasets.
