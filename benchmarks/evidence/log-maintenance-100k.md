# What does maintenance change after log writes?

[English guide](../README.md) · [Chinese guide](../README.zh-CN.md) · [Runner](../log_maintenance.py) · [Earlier index trial](./log-time-index-100k.md)

**Vacuum removed much of the extra work after writes. It did not remove the full count.** On unchanged V1, all 48 targets used at least 30% fewer shared block visits after plain vacuum. None did after statistics collection alone. This does not justify changing production maintenance settings or scheduling vacuum after each batch.

## Matched results · 100k starting rows

Each comparison starts from an independent copy of the same post-write database. The target is a reduction of at least 30% in whole-statement visits, with at most 5% growth per control. No temporary blocks in either plan. Count each pair separately against its untouched copy, never against the previous treatment.

| Maintenance | Targets | Target change | Controls | Control change |
| --- | ---: | ---: | ---: | ---: |
| ANALYZE | 0/48 | 0 to +82.42% | 24/24 | 0 to +4.62% |
| VACUUM | 48/48 | −91.81% to −68.92% | 24/24 | −94.17% to −38.71% |
| VACUUM (ANALYZE) | 48/48 | −91.81% to −68.92% | 24/24 | −94.17% to −38.71% |

First page, full historical window. Cells give root shared hits + reads for **custom / generic** plans. The final column counts heap fetches for the **generic count** only.

| Write order | Live rows | Untouched | ANALYZE | VACUUM | VACUUM (ANALYZE) | Heap fetches: untouched → vacuum |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Ordered | 120,000 | 3,192 / 3,192 | 5,522 / 3,192 | 978 / 677 | 978 / 677 | 34,314 → 0 |
| Ordered, then delete | 100,000 | 3,027 / 3,027 | 5,522 / 3,027 | 848 / 580 | 848 / 580 | 30,943 → 0 |
| Backfill | 120,000 | 5,524 / 6,270 | 5,524 / 6,270 | 948 / 702 | 948 / 702 | 36,495 → 0 |
| Backfill, then delete | 100,000 | 5,524 / 6,166 | 5,524 / 6,166 | 819 / 605 | 819 / 605 | 34,441 → 0 |

- **Statistics alone:** 36 targets were unchanged and 12 grew. After ordered inserts and deletion the custom first page switched from an index-only count (3,022 visits) to a sequential count (5,517); other work stayed at five visits. The generic count still fetched from the heap 30,943 times. A sequential scan has no index-only heap-fetch counter; absence is not zero.
- **Vacuum:** all 48 target counts used index-only scans with zero heap fetches. Custom used the organization index and generic used the time index. Both still processed every live entry in the window. All 72 root visit totals matched the combined treatment. That does not make their estimates identical: after backfill the two treatments reported 120,002 and 120,000 catalog tuples respectively, both returning exactly 120,000.
- **Catalog versus data:** after ordered inserts, the untouched catalog still reported 4,627 pages, all visible, while the heap occupied 5,517. ANALYZE reported 3,916 of 5,517 as all-visible; both vacuum treatments reported 5,517. These are catalog counters, not direct visibility-map measurements. Plain vacuum can also refresh relation statistics and clean up dead index entries. The experiment does not isolate those mechanisms.

## Why write order matters for jumps

Same surviving rows, same midpoint, generic plan after deleting the oldest 20,000. Both index-only scans used the time index: 100,000 entries for the count and 50,021 ordered keys for the page. The final lookup added five visits in all four cases.

| Order | Maintenance | Count visits | Key visits | Root visits | Count / key heap fetches |
| --- | --- | ---: | ---: | ---: | ---: |
| Ordered | None | 3,022 | 2,359 | 5,386 | 30,943 / 24,617 |
| Backfill | None | 6,156 | 5,405 | 11,566 | 34,441 / 26,218 |
| Ordered | VACUUM | 575 | 327 | 907 | 0 / 0 |
| Backfill | VACUUM | 595 | 347 | 947 | 0 / 0 |

Backfill added **114.74%** to the untouched midpoint, affecting both count and retrieval. After vacuum the gap was **4.41%**. Heap fetches and block visits are not interchangeable. The separate [10m plans](./log-plans-10m.md) already had zero count heap fetches on the first page and cursor but still walked ten million entries. Do not project the reductions above onto the [incomplete HTTP run](./http-v1-10m-timeouts.md).

## Reproduce

```sh
python3 benchmarks/log_maintenance.py --scale 10k --language zh
python3 benchmarks/log_maintenance.py --scale 100k --language en
```

- Clean revision `651afa137a6b3372fd24d1b8eb8860f08cfafe98`, PostgreSQL 18.4 Linux arm64, two CPUs, 768 MiB, 128 MB shared buffers, 4 MB work memory. English 100k [fixture](../datasets/generate.sql) input SHA-256 before writes: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`.
- Load and verify four isolated fixtures per scale, one at a time. Build secondary indexes after loading. Disable automatic maintenance only on the disposable log table. Map the last day's events to two half-days, preserving timestamp ties and updating UUID time prefixes. Seed the morning or alternate timestamp groups across the two halves. Cluster by primary key and vacuum with statistics before writing the other fifth in event and ID order. In the ordered case all new keys follow the seed; for backfill 19,997 of 20,000 events predate the seed maximum. In separate fixtures delete the oldest fifth of the original scale by creation time and ID. No intervening maintenance.
- Freeze each post-write database as a template. Clone it separately for each treatment. Check the digest of all ordered rows across copies and write patterns within each stage. Read in the same order in each copy: first page, cursor, 8% offset (not literal 800k), midpoint, 90%, last page; then last UTC day, cross-month and unbounded first pages. Reads within a copy can affect subsequent scans.
- [Probe](../log_page_probe.py) one forced custom and one forced generic plan per case. Verify the prepared mode and compare the full ordered projection, exact total and up to 21 rows against independent offset SQL. All 288 plans at each scale matched, with no temporary blocks in those statements. The separate Chinese 10k smoke run passed 0/48 targets and 20/24 controls after ANALYZE; each vacuum treatment passed 48/48 and 24/24.
- Require `complete` in `benchmarks/reports/*-log-maintenance.json`. Under `results → profile.stage`, see `catalog`, `data` and `pairs → case.mode`. Count the inclusive aggregate once, not its children again. See `explain` for loops and individual scans. Visits include repeated accesses, not elapsed time or physical disk reads. No maintenance cost, concurrent writers, HTTP, VM or larger sample measured here.
