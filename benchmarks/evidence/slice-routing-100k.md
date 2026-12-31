# Can we choose the summary before executing the query?

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Original read trial](./slice-summaries-100k.md)

**Keep V1. Stop this summary experiment.** A conservative rule avoided every observed regression, but left 179 of 390 targets on the original SQL. Even choosing the better statement after seeing both results could pass only 365. No rule choosing between these two recorded costs can meet the original per-call requirement.

## Replay with the original denominators

Run `python3 benchmarks/slice_routing.py REPORT.json` with a complete saved [slice-summaries](../slice_summaries.py) report. The [reviewer](../slice_routing.py) needs no database. This replay uses the original 100k report from `e4f6a6293146de19de21a8679929a04cc19f9d9f` (file SHA-256 `5fbc421c302067116cc93a6567608d2581a4c191f70ceffc5267aebd9d61da53`).

- All 37 paired histories, 16 calls each. The reviewer checks the matrix, filters, reference consistency, SQL, prepared statement counters, result sizes, root counters and verdicts. It rejects read spills. The collector checked projected values against the oracle at execution; the saved plans alone cannot repeat that check.
- A target needs at least 30% fewer root shared hits + reads. Selecting V1 saves zero and **never** reclassifies a target as a control. Success, unfiltered and no-coverage calls remain controls with a +5% limit. Increased visits are a subset of selected misses **for these targets**.
- Only the filter values and known contiguous UTC coverage enter the decision. Global authorization, first page and size 20 are fixed. Neither the data distribution nor actual tail size, connection history, plan mode or observed cost is an input.

| Rule | Passed targets | Selected misses | Increased visits | V1 targets | Passed controls |
| --- | ---: | ---: | ---: | ---: | ---: |
| V1 | 0/390 | 0 | 0 | 390 | 202/202 |
| Any coverage | 365/390 | 25 | 25 | 0 | 202/202 |
| Contained | 211/390 | 0 | 0 | 179 | 202/202 |
| Whole days | 195/390 | 0 | 0 | 195 | 202/202 |

- **Any coverage** reproduces the collected comparison: use the trial wherever it has at least one complete covered day. The 25 misses all increased visits.
- **Contained** requires both date bounds inside coverage, allowing partial days to be evaluated on raw rows. It keeps 155 full-window, 40 final-day and 16 partial-day wins. It misses 154 other wins: 115 unbounded UI requests on a fully summarized fixture, 32 calls with a one-day tail and seven with a longer tail. An unbounded request cannot assume there are no events outside the fixture.
- **Whole days** also requires the start and the instant one microsecond after the inclusive end to be UTC midnights. It loses the 16 partial-day wins too.

## One request, opposite decisions

In the linked fixture the same 120-day request (`result=0`, HTTP 500, business code 500) matched the same 10,000 rows every time. Coverage stopped just before November 1, 2025 UTC. Even exact knowledge of the 60,334 uncovered rows and 6,033 uncovered matches would not separate these calls.

| Observed V1 / trial plans | Calls | Example root visits | Verdict |
| --- | ---: | --- | --- |
| Unnamed / unnamed | 4 | 4,610–4,616 → 4,694 | Miss |
| Custom / custom | 5 | 4,610 → 4,694 | Miss |
| Generic / generic | 7 | 6,392 → 3,955 | Pass |

For a fixed request and coverage, selecting the trial accepts nine regressions; selecting V1 forfeits seven wins. The minimum number of wrong selections across groups is the sum of `min(wins, misses)`: **7**. If no selected target may miss, even a lookup table built with hindsight can retain at most **358/390** wins. That bound is not a proposed cutoff. A rule may safely skip the entire group in this replay; it cannot distinguish its members.

The [JDBC observations](./failure-reuse-100k.md) describe executed plans, not a reliable signal for the next call. Changing routes would also change statement reuse. This comparison holds the recorded plans fixed, assigns V1 its paired baseline cost and charges no routing overhead. It does not measure a routed workload. Forcing plans, probing with extra SQL or maintaining new state would be different experiments.

Only two nonempty partial tails were observed. One day contained 20% of all events. Time coverage alone does not bound raw work: keeping dates fixed while moving events into the open day changes how many rows remain to check. Neither a universal time threshold nor a row fraction follows from these samples.

**Scope:** logical visits, not disk reads, latency or throughput. No write trial, schema change or larger run. Exact unfiltered totals and literal URI searches remain [separate problems](./log-query-costs.md).
