# Does a narrower time index make exact API log counts cheaper?

[English guide](../README.md) · [Chinese guide](../README.zh-CN.md) · [Runner](../log_time_index.py) · [Why these six lists?](./http-round-costs-10m.md)

**Keep V1 unchanged.** Adding a B-tree on `api_time` passed **46/96 targets** and **48/48 controls** at 100k rows. It helped on freshly maintained data, but none of the 48 targets between append and maintenance passed. Eleven used more shared block visits than V1. Stop before write or latency testing.

## What changed?

The [list SQL](../log_plans.py) still counts the full authorized window and retrieves an ordered page in the same statement. The trial adds one index **without removing** `(api_time DESC, id DESC)`. Two different effects matter:

- **Count:** All 96 trial counts used the extra index. On the initial tied first page the custom count fell from 712 visits on the organization index to 202, but still scanned 100,000 entries. After appending, the trial count scanned 120,000 entries with 34,314 heap fetches. Even the best count reduction across the append and delete stages was only 10.01%. Holding all work outside the count at its V1 value would still pass zero of those 48 targets.
- **Retrieval:** The planner can use the extra index for more than counting. On the tied midpoint after appending, the generic plan replaced an index-only scan of 60,021 ordered keys with an index scan of 60,022 rows and an incremental sort. Count visits fell by 333 but retrieval added 12,781. With unique timestamps the same jump also regressed: 10,141 → 21,523 visits.

| Tied midpoint after append · generic | V1 | Extra index |
| --- | ---: | ---: |
| Count | 5,463 | 5,130 |
| Selected jump branch | 4,737 | 17,518 |
| Remaining visits | 5 | 5 |
| Whole statement | 10,205 | 22,653 (+121.98%) |

## Results

A target must cut **whole-statement** shared block visits by at least 30%. Each control may add at most 5%. No temporary reads or writes in either plan. Every pair must pass separately; no averaging. The six targets are the historical first page, cursor, 8% offset, midpoint, 90% position and last page. The 8% offset scales with current rows; it is **not** a literal 800k jump. Controls are the last UTC day, a cross-month window and an unbounded first page.

| Timestamps | Stage | Targets | Controls | First page, custom | First page, generic | Trial count heap fetches | Extra index KiB |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| tied | initial | 12/12 | 6/6 | 717 → 208 | 501 → 208 | 0 | 1,616 |
| tied | appended | 0/12 | 6/6 | 5,527 → 5,140 | 5,473 → 5,140 | 34,314 | 2,256 |
| tied | deleted | 0/12 | 6/6 | 5,527 → 4,975 | 5,308 → 4,975 | 30,945 | 2,256 |
| tied | vacuumed | 12/12 | 6/6 | 801 → 253 | 606 → 253 | 0 | 2,256 |
| unique | initial | 11/12 | 6/6 | 717 → 280 | 501 → 280 | 0 | 2,208 |
| unique | appended | 0/12 | 6/6 | 5,441 → 5,165 | 5,441 → 5,165 | 34,314 | 3,080 |
| unique | deleted | 0/12 | 6/6 | 5,276 → 5,000 | 5,276 → 5,000 | 30,943 | 3,080 |
| unique | vacuumed | 11/12 | 6/6 | 783 → 341 | 574 → 341 | 0 | 3,080 |

First page cells are V1 → trial. Heap fetches refer only to the count, identical across all 12 trial targets per row. Index sizes are extra relation space, not write costs.

| List | Passing pairs | Best change | Worst change |
| --- | ---: | ---: | ---: |
| latest | 8/16 | -70.99% | -5.07% |
| cursor | 8/16 | -70.99% | -5.09% |
| offset8pct | 8/16 | -67.11% | +36.64% |
| half | 6/16 | -52.74% | +121.98% |
| p90 | 8/16 | -66.23% | +2.79% |
| last | 8/16 | -70.83% | -5.07% |
| recent | 16/16 | -57.28% | -2.18% |
| crossMonth | 16/16 | -31.58% | -19.35% |
| unbounded | 16/16 | -46.94% | -1.51% |

Only the unique generic midpoint missed on maintained data: 751 → 531 initially and 885 → 652 after vacuum. The separate Chinese 10k smoke run passed 42/96 targets and 40/48 controls. Its eight tied cross-month controls all went from 8 to 10 visits. Do not pool scales.

## Reproduction

```sh
python3 benchmarks/log_time_index.py --scale 10k --language zh
python3 benchmarks/log_time_index.py --scale 100k --language en
```

- Clean runner revision `69d8da2d6924f209d5cdfc5245e7774ab806fa0b`, PostgreSQL 18.4 Linux arm64, 2 CPUs, 768 MiB, 128 MB shared buffers, 4 MB work memory. English 100k input SHA-256: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`.
- Four private databases per scale, one at a time. Verify the [fixture](../datasets/generate.sql) with indexes built after loading. Keep the original ties (up to three rows) or separate them by microseconds in ID order. Repack all four by primary key and vacuum before adding the trial index. Check that ordered IDs match across profiles.
- Disable autovacuum only on the disposable log table. Copy the newest fifth with new IDs and a 10 µs timestamp shift, interleaving with existing history rather than modeling strictly increasing writes. Delete the oldest fifth of the original scale by creation time and ID. Then run `VACUUM (ANALYZE)`. Do not rebuild indexes between stages. These synthetic states do not predict production maintenance intervals.
- One forced custom and one forced generic plan per case and arm. Check prepared plan counters and compare the complete ordered CSV, exact total and 20 rows plus lookahead where available against an independent offset query. All 288 plans per scale matched; no temporary blocks in those plans. Count shared hits plus reads at the root; take count visits from the inclusive final or simple aggregate. Do not sum nested nodes.
- In `benchmarks/reports/*-log-time-index.json`, require `complete` before reading `passed`. The full plans under `results → profile.stage → pairs → case.mode` include unexecuted branches. Ignore zero-loop nodes when identifying the chosen path.

These are execution visits including repeat hits, not planning costs, physical reads, JDBC plan frequencies or latency. No application change, write throughput test, HTTP rerun, mixed load or larger dataset. The [10m HTTP result](./http-v1-10m-timeouts.md) remains incomplete.
