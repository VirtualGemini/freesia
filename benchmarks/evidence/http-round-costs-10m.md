# HTTP log costs · 10m rows · offline review

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Original timings and run conditions](./http-v1-10m-timeouts.md)

**Prioritize the exact total shared by first page, cursor and numbered jumps.** Those six cases missed v1 in all 18 rounds. Their PostgreSQL windows used 8,309.88 of 8,803.95 CPU seconds (94.39%) across the 33 completed rounds. The hot account used 245.23 seconds (2.79%). These shares describe this test schedule, not production traffic or the cost of any one SQL branch.

The run remains **incomplete**: 12 rounds within v1, 21 over, three timeouts and six skips. The failed-request filter and both URI searches lack complete windows. We cannot rank them by CPU. No new load, budget change or capacity claim.

## Is the hot account slower?

Both queries returned 20 rows and an exact total of two million. The account filter covers the full 120-day window. The time filter covers all accounts on its last UTC day. The cases ran sequentially, not as paired or randomized trials.

| Case | P95 by round (ms) | P99 by round (ms) | v1 P95/P99 (ms) | Within v1 | PG CPU ms/request |
| --- | --- | --- | ---: | ---: | ---: |
| Hot account | 449.55 / 422.50 / 414.87 | 611.65 / 453.06 / 484.10 | 400/800 | 0/3 | 81.743 |
| Recent day | 391.56 / 382.99 / 436.13 | 465.57 / 428.79 / 536.41 | 500/1000 | 3/3 | 73.907 |

- **Budget matters.** At 400/800 ms, the account passes zero rounds and the day passes two. At 500/1000 ms, both pass three. Only P95 missed the original account budget, by 14.87–49.55 ms. These comparisons use unrounded percentiles, not a new acceptance threshold.
- **Database work differs.** The account used 10.60% more PostgreSQL CPU per request across 3,000 requests per case. Every account round used more database CPU than any recent round. Yet the third recent P95 was higher than the third account P95. CPU does not explain every tail.
- **Little evidence for pool or quota tuning.** Across those six rounds, mean pool acquisition took 1.02–11.80 µs per acquisition. Only the second account round recorded PostgreSQL throttling (1,506 µs total). No lock waits were sampled. Means can hide spikes and polls can miss short waits.
- **Separate cross-check.** The [earlier interrupted run](./http-v1-10m.md) also had higher account CPU (81.226 vs 71.819 ms/request). At 400/800 ms the cases passed zero and three rounds respectively; at 500/1000 both passed three. Do not pool the two runs.

## What could page retrieval save?

The [independent SQL run](./log-plans-10m.md) used the same generator but different loader inputs. These are shared block visits from [full statements](./log-query-costs.md), not standalone count probes, physical reads or traces of JDBC plan selection.

| List | Mode | Root | Full count | Outside count | Outside % |
| --- | --- | ---: | ---: | ---: | ---: |
| hot | custom | 14,432 | 14,422 | 10 | 0.0693% |
| hot | generic | 14,402 | 14,393 | 9 | 0.0625% |
| recent | custom | 10,133 | 10,127 | 6 | 0.0592% |
| recent | generic | 10,124 | 10,118 | 6 | 0.0593% |

The account count used `ix_api_log_account`; the day count used `ix_api_log_time`. All four scans were index-only with zero heap fetches. Each counted two million entries, but the account count made about 42% more visits in either mode. Eliminating **all** work outside the count would save less than 0.07% of visits if the count stayed unchanged. This is not a latency bound.

For the six full-window cases, [the same calculation](../log_costs.py) leaves at most 17.70% outside the count, even at the midpoint. A page-only change cannot reach a 30% visit reduction on these fixed plans. Evaluate ways to reduce repeated counting without changing the snapshot, exact total, permissions or audit behavior before trying another page index.

## Reproduce the round table

Use the saved observed log report, not a new HTTP run. The [reviewer](../http_round_costs.py) verifies the report before printing. This file should exit **1** for the incomplete suite; invalid reports exit **2**. The original [strict reviewer](../http_baseline.py) still rejects it.

```sh
python3 benchmarks/http_round_costs.py LOGS_REPORT.json --scale 10m --revision 32aedec9cc729a1011cc56fd0fac2ae55b398dc3
```

- Subtract each case's [v1 limits](../http_budget.py) before rounding. Positive values are overruns. Do not average percentiles.
- Divide each [container CPU delta](../http_metrics.py) and PostgreSQL throttled time by 1,000 audited requests. Windows include setup and observation, not just list SQL. For the six-case share, sum unrounded PostgreSQL CPU for `latest`, `cursor`, `half`, `p90`, `last` and `offset800k`, then divide by the sum for all completed rounds.
- Pool time is the Hikari acquisition timer delta divided by its own count. Lock observations count active client sessions waiting on a lock across polls, not distinct events. No active samples means unavailable, not zero waits.

### INCOMPLETE: IncompleteSuite · logs · 10m · `32aedec9cc729a1011cc56fd0fac2ae55b398dc3`

33/42 audited rounds. No resource estimates for missing rounds. Diagnostic only, not an acceptance result.

| Case | Round | P95 Δ ms | P99 Δ ms | v1 | PG ms | Admin ms | Throttled µs | Pool µs | Polls | Locks / active |
| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| detail | 1 | -127.92 | -266.40 | within | 0.552 | 2.411 | 0.000 | 1.66 | 11 | 0 / 1 |
| detail | 2 | -134.73 | -268.23 | within | 0.443 | 1.634 | 0.000 | 3.09 | 8 | 0 / 1 |
| detail | 3 | -135.31 | -266.55 | within | 0.449 | 1.392 | 0.000 | 1.35 | 7 | 0 / 1 |
| latest | 1 | +1895.05 | +2102.70 | exceeded | 440.214 | 6.125 | 13.693 | 23.50 | 977 | 0 / 7679 |
| latest | 2 | +1602.66 | +1402.65 | exceeded | 409.134 | 2.213 | 12.352 | 42.88 | 919 | 0 / 7289 |
| latest | 3 | +1618.57 | +1453.38 | exceeded | 413.573 | 2.022 | 3.522 | 30.92 | 927 | 0 / 7320 |
| cursor | 1 | +1948.06 | +2163.92 | exceeded | 446.152 | 2.375 | 9.463 | 43.79 | 1015 | 0 / 7977 |
| cursor | 2 | +1660.20 | +1442.52 | exceeded | 431.880 | 2.281 | 9.153 | 47.21 | 977 | 0 / 7719 |
| cursor | 3 | +1651.47 | +1440.09 | exceeded | 431.088 | 2.601 | 5.431 | 47.08 | 961 | 0 / 7630 |
| hot | 1 | +49.55 | -188.35 | exceeded | 83.800 | 1.915 | 0.000 | 6.49 | 185 | 0 / 1396 |
| hot | 2 | +22.50 | -346.94 | exceeded | 82.508 | 1.418 | 1.506 | 11.80 | 181 | 0 / 1388 |
| hot | 3 | +14.87 | -315.90 | exceeded | 78.921 | 1.301 | 0.000 | 3.60 | 171 | 0 / 1314 |
| recent | 1 | -108.44 | -534.43 | within | 73.279 | 1.304 | 0.000 | 2.29 | 161 | 0 / 1222 |
| recent | 2 | -117.01 | -571.21 | within | 72.666 | 1.237 | 0.000 | 1.02 | 161 | 0 / 1240 |
| recent | 3 | -63.87 | -463.59 | within | 75.776 | 1.951 | 0.000 | 4.24 | 165 | 0 / 1248 |
| crossMonth | 1 | -445.77 | -916.47 | within | 7.515 | 1.065 | 0.000 | 0.34 | 21 | 0 / 129 |
| crossMonth | 2 | -442.01 | -928.42 | within | 8.060 | 0.903 | 0.000 | 0.64 | 23 | 0 / 137 |
| crossMonth | 3 | -441.39 | -918.53 | within | 8.140 | 0.879 | 0.000 | 1.01 | 21 | 0 / 144 |
| none | 1 | -590.55 | -1186.03 | within | 0.491 | 0.743 | 0.000 | 0.23 | 6 | 0 / 3 |
| none | 2 | -591.03 | -1181.57 | within | 0.507 | 0.775 | 0.000 | 1.54 | 5 | 0 / 6 |
| none | 3 | -579.22 | -1120.72 | within | 0.968 | 1.296 | 0.000 | 2.58 | 7 | 0 / 8 |
| half | 1 | +2400.94 | +1794.28 | exceeded | 666.676 | 2.301 | 17.672 | 33.47 | 1405 | 0 / 11143 |
| half | 2 | +1294.92 | -71.35 | exceeded | 600.228 | 2.009 | 12.261 | 11.93 | 1293 | 0 / 10274 |
| half | 3 | +1276.51 | -6.29 | exceeded | 600.211 | 1.695 | 18.412 | 39.12 | 1298 | 0 / 10323 |
| p90 | 1 | +471.18 | -959.67 | exceeded | 442.556 | 1.576 | 12.854 | 36.80 | 974 | 0 / 7742 |
| p90 | 2 | +506.45 | -814.51 | exceeded | 445.560 | 1.568 | 11.700 | 31.10 | 991 | 0 / 7872 |
| p90 | 3 | +785.74 | -529.42 | exceeded | 459.339 | 1.578 | 6.697 | 21.03 | 1017 | 0 / 8085 |
| last | 1 | +805.73 | -47.59 | exceeded | 416.573 | 1.540 | 9.967 | 37.76 | 926 | 0 / 7352 |
| last | 2 | +628.43 | -584.39 | exceeded | 420.421 | 1.486 | 7.611 | 21.61 | 923 | 0 / 7302 |
| last | 3 | +416.86 | -931.05 | exceeded | 397.479 | 1.366 | 11.122 | 33.27 | 865 | 0 / 6878 |
| offset800k | 1 | +458.62 | -971.16 | exceeded | 430.082 | 1.536 | 13.228 | 36.14 | 943 | 0 / 7477 |
| offset800k | 2 | +419.64 | -998.71 | exceeded | 426.672 | 1.373 | 15.570 | 45.16 | 937 | 0 / 7452 |
| offset800k | 3 | +494.64 | -846.33 | exceeded | 432.041 | 1.546 | 15.103 | 37.77 | 953 | 0 / 7520 |

Δ = measured minus v1 limit. CPU and PostgreSQL throttling per audited request; pool time per acquisition. Locks count sampled waiting sessions, not distinct waits.

Same limits for both lists (2,000,000 matches each). Diagnostic only:

| P95/P99 ms | Hot rounds within | Recent rounds within |
| --- | ---: | ---: |
| 400/800 | 0 | 2 |
| 500/1000 | 3 | 3 |
