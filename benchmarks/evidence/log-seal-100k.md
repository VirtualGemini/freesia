# UUID log partitions with exact sealed counts

**Do not promote.** The [prototype](../log_seal.py) skipped historical count scans, but three stable write comparisons exceeded the 5% loss limit. Even when using the original predicate, account and trace lookups had to probe five partitions rather than one table. No application SQL, V1 or deployment changed.

Run `python3 benchmarks/seal_trial.py` from the root. Read `complete` (collection) separately from `write_gate` (all six stable and within budget) in the printed local report. This run at `8630f243` completed with a failed gate. Two sequential, offline PostgreSQL 18.4 clusters, 2 CPUs and 768 MiB each. English V1, seed 42, secondary indexes built after loading the source. No retries or discarded rounds.

## Reads · 100,000 events

Four historical UUID ranges and an open range, cut at the 25th, 50th, 75th and 99th percentiles of the fixture IDs. The 98,999 historical records yielded 451 groups; 1,001 remained active. Copy, seal and vacuum took 2.57 s. Source: 76,079,104 bytes; partition leaves: 93,315,072 bytes; metadata and summaries: 311,296 bytes. The copy maintained indexes during insert, so the size difference is not attributable solely to partitioning.

Only fully covered UTC **event** days use summaries. Raw edges, invalid leaves and active records stay in the same statement snapshot. Each group retains its newest 21 keys: the 22nd cannot make the first 21 when every member qualifies. Cursor retrieval still uses the ordered raw index. Restricted scopes, account and trace lookups bypass summaries. The [transaction tests](../test_log_seal.py) cover rollback, backfills, edits, deletion, truncation, resealing, stale writers and event times outside the UUID range.

All 32 prepared executions across two forced plan modes, two arms and eight cases matched the corresponding raw result including order, fields, lookahead and total. No measured plan spilled. Shared visits are hits plus reads from separate plans, not physical I/O. Timings below are **diagnostic only**: simple-protocol SQL, eight clients, one warmup each per arm, three alternating pairs of 1,000 requests per arm. Of 48 timed arms, 18 reported cgroup throttling (71,188 µs combined). Three individual samples logged zero µs (candidate: latest round 2, recent round 1, hot round 2). All observations are shown; do not infer a clean latency pass, HTTP percentiles or capacity.

| Case | V1 P95 ms | Sealed P95 ms | V1 P99 ms | Sealed P99 ms | Custom visits | Generic visits |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| latest | 19.64–20.70 | 14.36–14.98 | 23.10–26.56 | 17.46–19.56 | 717 → 98 | 501 → 63 |
| cursor | 19.90–20.90 | 14.82–16.21 | 23.24–24.00 | 19.13–21.29 | 717 → 98 | 501 → 63 |
| rare | 77.87–81.02 | 4.45–4.77 | 89.01–92.19 | 6.14–6.61 | 9188 → 145 | 7226 → 242 |
| textMiss | 95.59–99.15 | 5.35–6.07 | 102.66–106.19 | 6.65–9.57 | 5991 → 81 | 5991 → 97 |
| textMatch | 170.96–178.97 | 12.66–18.58 | 192.47–205.20 | 14.99–25.97 | 4599 → 145 | 5996 → 611 |
| recent | 5.85–6.16 | 4.52–5.58 | 6.97–7.51 | 5.51–8.41 | 107 → 95 | 107 → 60 |
| hot | 6.02–7.10 | 8.30–10.59 | 7.08–9.58 | 10.14–14.88 | 156 → 286 | 155 → 288 |
| none | 0.69–0.83 | 3.15–3.44 | 1.14–1.46 | 4.37–5.87 | 3 → 14 | 3 → 14 |

The custom first page counted 1,001 raw rows plus 451 groups, rather than 100,000 rows. The custom account count still visited 20,000 matching entries across five indexes. A missing trace probed all five. These costs matter even if broad counts improve.

## Single-event writes · 10,000 seed events

A and B are independent resets of V1. I inserts through the partitioned parent, not directly into the active leaf. Each arm restored mutable data, vacuumed, checkpointed, warmed with 2,000 events and timed 8,000 individual prepared inserts, 0.1% failures. All receipts, unique traces and final counts reconciled. No timed write arm reported throttling or zero durations. A stable pair requires B within ±5% of A; I must retain at least 95% of **both**. Rates rounded to events/s; ratios use unrounded TPS.

| Writers | Order | A | B | I | I vs A | I vs B | Stable |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | --- |
| 2 | AIB | 14498 | 14967 | 13948 | -3.80% | -6.81% | True |
| 2 | IBA | 15044 | 13876 | 15047 | +0.02% | +8.44% | False |
| 2 | BAI | 14551 | 15201 | 7951 | -45.36% | -47.69% | True |
| 8 | BIA | 33042 | 31659 | 30225 | -8.53% | -4.53% | True |
| 8 | IAB | 32594 | 33440 | 32153 | -1.35% | -3.85% | True |
| 8 | ABI | 33304 | 32906 | 33803 | +1.50% | +2.72% | True |

The slowest partition arm (BAI) recorded a 57.615 ms maximum and 0.605 ms P95. Its cause is unresolved. Even excluding it would not rescue AIB or BIA. The unstable IBA baseline is not a win. The write gate failed without relying on the read timings.

**Limits:** fixed fixture boundaries, low URI cardinality, no live partition rotation, no concurrent seal/cleanup load, no mixed traffic, no large sample and no deployment. A production design would also have to secure the metadata, coordinate partition changes and invalidate or rebuild summaries during restore. The result does not justify a schema migration.
