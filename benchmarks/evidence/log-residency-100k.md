# Does keeping the log indexes in shared buffers help?

[Runner](../log_residency.py) · [Earlier 10m observations](./log-buffers-10m.md) · [HTTP baseline](./http-v1-10m-timeouts.md)

**Yes for repeated wide scans here, not for reducing the amount scanned.** On a maintained 100k fixture, moving from 2 to 16 MiB eliminated the observed shared reads on wide queries. All 12 case/mode combinations used at least 10% less CPU and elapsed time in both orders. None reduced logical visits. Do not change the deployment default or claim HTTP gains.

## Matched comparisons · 100k

Each row compares 16 MiB against 2 MiB, first when the smaller budget ran first, then when it ran last. Visits and reads are whole-statement blocks per plan, not per batch. Visits were identical throughout each row. Read time is the root plan's shared I/O read time in milliseconds at 2 MiB; all 16 MiB medians were zero. CPU and elapsed changes use separate 40-call batches. Each value is based on the median of three rounds per arm.

| Page | Plan | Visits | Reads (2 → 16 MiB) | Read ms (forward / reverse) | CPU change | Elapsed change |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| latest | custom | 717 | 715 → 0 | 0.605 / 0.582 | -14.84% / -15.38% | -14.79% / -15.25% |
| latest | generic | 501 | 497 → 0 | 0.452 / 0.471 | -11.47% / -10.58% | -12.00% / -11.20% |
| cursor | custom | 717 | 715 → 0 | 0.557 / 0.604 | -14.16% / -14.68% | -14.15% / -14.67% |
| cursor | generic | 501 | 497 → 0 | 0.381 / 0.401 | -11.54% / -11.89% | -11.67% / -11.86% |
| offset8pct | custom | 760 | 758 → 0 | 0.583 / 0.599 | -14.07% / -14.16% | -14.00% / -14.11% |
| offset8pct | generic | 544 | 500 → 0 | 0.371 / 0.407 | -10.08% / -11.38% | -10.06% / -11.26% |
| half | custom | 969 | 966 → 0 | 0.790 / 0.836 | -14.51% / -14.05% | -14.46% / -14.01% |
| half | generic | 753 | 751 → 0 | 0.578 / 0.564 | -11.51% / -11.90% | -11.48% / -10.11% |
| p90 | custom | 770 | 768 → 0 | 0.597 / 0.628 | -12.68% / -14.52% | -12.63% / -14.50% |
| p90 | generic | 554 | 501 → 0 | 0.384 / 0.396 | -10.83% / -11.27% | -10.78% / -11.24% |
| last | custom | 720 | 717 → 0 | 0.598 / 0.589 | -13.47% / -15.67% | -13.43% / -15.56% |
| last | generic | 504 | 500 → 0 | 0.397 / 0.397 | -12.75% / -12.12% | -12.71% / -11.94% |
| recent | custom | 107 | 0 → 0 | 0.000 / 0.000 | +0.09% / -0.84% | -0.09% / -0.85% |
| recent | generic | 107 | 0 → 0 | 0.000 / 0.000 | +1.35% / -1.10% | +1.40% / -1.09% |
| hot | custom | 156 | 0 → 0 | 0.000 / 0.000 | -0.75% / -0.18% | -0.84% / -0.24% |
| hot | generic | 155 | 0 → 0 | 0.000 / 0.000 | -1.46% / +0.10% | -2.88% / +0.04% |

- **First page, custom:** 711 of the 715 median reads came from the count. That scan still processed 100,000 entries, with zero heap fetches, at either budget. The first pair's median elapsed time fell from 134.737 to 114.808 ms **per 40 executions**. In the reverse pair it fell from 134.504 to 113.990 ms.
- **All six wide lists:** every custom count used the organization index; every generic count used the time index. All scanned 100,000 entries without heap fetches. The generic 8% jump barely cleared the time threshold in the first pair (125.854 → 113.195 ms, 10.06%). Two orders are a repeatability check, not a confidence interval.
- **Controls:** both counted 20,000 entries. Median reads were zero at either budget, not necessarily every observation: the first hot custom plan at 2 MiB read ten blocks in each order. Absolute CPU and elapsed changes stayed below 3%. At 10k, none of the wide queries had any shared reads in either arm; that run checks the protocol only.

## Protocol and decision

The [comparison](../log_residency.py) was fixed before the run. Require at least 80% fewer root reads from a nonzero baseline, plus at least 10% lower CPU **and** elapsed time in both orders for every wide target. Reject a control if CPU or elapsed time increases by more than 10% in both orders. Reject unmatched plans, temporary blocks or CPU throttling. All 16 comparisons matched. The independent [30% logical visit screen](./log-query-costs.md) passed **0/12** targets.

- Clean revision `87fd687d8c079a77f33b3ef2cf2043f3e06dd1ae`. English V1, seed 42, secondary indexes after load. One offline PostgreSQL 18.4 Linux arm64 container per scale, 2 CPUs, 768 MiB. The 100k time and organization indexes occupied 4,079,616 and 5,873,664 bytes. Index size is not the working set.
- Restart the same cluster for each arm: 2, 16, 16, 2 MiB. No OS cache flush. Fix WAL buffers at 1 MiB, disable autovacuum after fixture maintenance, disable parallel query and enable I/O timing for all four arms. Recheck container limits, indexes, live fixture, settings and content fingerprint. Neither the larger budget nor the serial plans reproduce the original 10m environment.
- One socket session per case and forced plan mode per arm. Warm with a checked execution against an independent offset query, including full projection, exact total, order and lookahead. Then run three rounds, each with one JSON plan followed by 40 ordinary executions of the same prepared statement. Per scale: 64 checked warm-ups, 192 plan snapshots and 7,680 timed executions. No selective retries.
- PostgreSQL reads can hit the OS cache. Plan counters do not cover the timed batches. Container CPU includes PostgreSQL, psql and background work; wall time includes local result transfer and client processing. Both include sampling overhead, not connection establishment. Read timing itself can add cost. These are not disk measurements, per-request percentiles or concurrent throughput.

**Next decision:** keep residency as a secondary factor. Before considering more memory, test the same pages under concurrent readers with the normal parallel planner and I/O timing off for timed calls. Keep the same resource ceiling and exact totals. Do not extrapolate to the 10m HTTP shortfall: even fully cached counts still traverse every matching index entry.
