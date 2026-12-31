# Combined failure filters · automatic JDBC plans · 2026-12-31

[English guide](../README.md) · [中文说明](../README.zh-CN.md) · [Earlier forced plans](./log-plans-10m.md)

**Do not force either plan globally.** In this 100k run, switching to the generic plan reduced shared visits for the original full window but increased them for the final day. With more failures, the direction reversed. Every full-window failure count still examined all 100,000 rows.

## What changed on reuse

Nine new connections each ran 16 calls with automatic planning. Calls 1–4 were unnamed, 5–9 used named custom plans and 10–16 used generic plans on all nine connections. This is an observation, not a rule about the tenth call. Each distribution used three histories: failures throughout, nine successes then seven failures, and alternating full-window and final-day failures.

Root shared hits + reads for **named** failure calls, including repeated visits. The page and extra count columns show their respective branch visits, custom → generic. They are not additional work to add to the root. Changes are **not latency**.

| Distribution | Window | Matches | Page | Extra count | Entire statement | Change |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Original | Full | 100 | 4,594 → 1,235 | 4,594 → 5,991 | 9,188 → 7,226 | −21.35% |
| Original | Last day | 20 | 1,026 → 1,199 | Skipped | 1,026 → 1,199 | +16.86% |
| Linked | Full | 10,000 | 16 → 16 | 4,594 → 6,376 | 4,610 → 6,392 | +38.66% |
| Linked | Last day | 2,000 | 1,103 → 16 | 1,103 → 1,276 | 2,206 → 1,292 | −41.43% |
| Independent | Full | 100 | 1,314 → 1,314 | 4,594 → 6,376 | 5,908 → 7,690 | +30.16% |
| Independent | Last day | 20 | 1,103 → 1,276 | Skipped | 1,103 → 1,276 | +15.68% |

Within each row the values were identical across all named executions of a given mode: 8 custom and 17 generic for the full window, 2 and 4 for the final day. In the switch history only the generic plan saw failures. Compare identical inputs within the steady or alternating history, not success against failure. No plan used temporary blocks.

- **Original:** result 0, HTTP 500 and business code 500 coincide in 0.1% of rows. The custom plan scanned the table twice. The generic time-index scan rejected 20,594 rows before finding the 21st, then examined all rows for the count. With only 20 matches on the final day, neither plan executed the extra count.
- **Linked vs independent:** each individual failure condition matches 10% in both controls. All three coincide in 10% vs 0.1%. The full-window page index scan estimated 95 matches before the limit in both custom plans, versus actual totals of 10,000 and 100. Generic plans estimated 62 in both. On the linked full window the entire increase came from counting via the time index instead of a parallel table scan.
- **Limits:** the independent control deliberately includes combinations not typical of application writes. Its ordered failure IDs match the original, but rebuilding controls changes storage layout. Do not attribute cross-table visit differences solely to correlation. The [UI](../../freesia-web/src/views/system/log/modules/api-log-search.vue) does not supply the business code in this [HTTP benchmark case](../http_cases.py).

## Reproduction

Run `python3 benchmarks/failure_reuse.py --scale 100k` with the [guide prerequisites](../README.md). The [runner](../failure_reuse.py) uses the SQL mirror from [log plans](../log_plans.py). The [client](../FailureProbe.java) opens a new statement per call on the same physical connection. It reads the actual execution from an auto_explain notice and checks named plan counter deltas without replaying the query. All 144 calls matched independent totals, ordered IDs including lookahead, and all three filter values. This instrumented run does not measure the connection pool, HTTP latency or larger datasets.

- Clean inputs at `1f0af60ccb672f8ca860443b9010e46e72164c4d`, English V1, seed 42, indexes built after loading. The 16 initial checks describe the original fixture; each subsequent distribution has a separate checked histogram.
- PostgreSQL 18.4 Linux arm64, 2 CPUs, 768 MiB, 128 MB shared buffers, 4 MB work memory. Java 25.0.5.1, 1 CPU, 256 MiB, pgJDBC 42.7.15, prepare threshold 5.
- Initial dataset SHA-256: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`
- Driver SHA-256: `9776fca62dfc84f312d5c1aff9791f6f3cf56d518a8eca4a3a8dca7a95ef8881`
