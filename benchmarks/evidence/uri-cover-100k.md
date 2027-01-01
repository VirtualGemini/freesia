# URI search · key-first pages and a covering time index

[English guide](../README.md) · [Chinese guide](../README.zh-CN.md) · [Runner](../uri_cover.py) · [Previous GIN comparison](./uri-costs-100k.md)

**Keep the current query and indexes.** Fetching keys first with an extra covering index passed 22 of 24 targets and 28 of 30 controls. It made misses cheaper in shared block visits but still tested every URI in the window. Two all-match counts and both plans for a three-row timestamp missed the thresholds. Stop before write benchmarking.

## What helped?

The baseline uses the current [first-page SQL](../log_plans.py) and V1 indexes. The SQL change materializes up to 21 ordered IDs instead of full rows, then joins by primary key for details. The index change adds `(api_time DESC, id DESC) INCLUDE (request_uri)` without dropping the time index. Neither change alters the literal `strpos(lower(...),lower(...))` filter.

| Change vs baseline | Miss | All match | Controls |
| --- | ---: | ---: | ---: |
| SQL only | 0/12 | 0/12 | 26/30 |
| Add index only | 0/12 | 10/12 | 30/30 |
| Both (candidate) | 12/12 | 10/12 | 28/30 |

- **Miss:** neither change alone improved the original 5,991 visits. Together they reduced visits to 785 (−86.90%). The index-only page scan rejected 100,000 entries. No separate count ran.
- **All match:** the extra index alone reduced original custom-plan visits from 4,599 to 792. Fetching keys first raised that to 875. After both the append and the delete, the custom plan still used a parallel sequential scan for the count (5,235 visits). The page went from 18 to 19 visits and 21 primary-key lookups added 84: 5,253 → 5,338 (+1.62%). Generic plans passed in both stages.
- **Three rows at one timestamp:** the page still took four visits. Three primary-key lookups added 12. No extra count ran. The increase is small in absolute terms but fails the control rule.
- **Visibility:** on misses the extra index needed 40,643 heap fetches after inserts and 36,872 after deletion, versus zero after maintenance. The extra index occupied 6,463,488 bytes initially (existing time index: 4,079,616), 9,035,776 after appending and through maintenance, and 25,755,648 after rewriting all URIs. These are relation sizes, not write costs.

## All comparisons

Each cell shows **forced custom / forced generic**; a single number means both were equal. Visits are whole-statement shared hits plus reads at the plan root, including repeat visits, not physical I/O. Heap fetches count only executed index-only scans of the extra index for the candidate, not primary-key lookups. Zero may also mean that scan was absent.

The preselected comparison is **both vs V1**. For `latest` (no URI filter), compare unchanged SQL with and without the extra index. Each full-window `miss` and `all` must cut visits by at least 30%; each other case may add at most 5%. No temporary reads or writes are allowed. All 192 roots reported zero temporary blocks. The single-change totals above apply the same rules for attribution, counting unchanged controls when applicable.

| Stage | Case | V1 | SQL only | Add index | Both | Heap fetches | Candidate verdict |
| --- | --- | ---: | ---: | ---: | ---: | ---: | --- |
| original | miss | 5,991 | 5,991 | 5,991 | 785 | 0 | pass / pass |
| original | all | 4,599 / 5,996 | 4,683 / 6,080 | 792 / 790 | 875 / 873 | 0 | pass / pass |
| original | brand | 4,622 / 6,019 | 4,706 / 6,103 | 815 / 813 | 878 / 876 | 0 | pass / pass |
| original | dayMiss | 1,199 | 1,199 | 1,199 | 160 | 0 | pass / pass |
| original | dayAll | 1,031 / 1,204 | 1,115 / 1,288 | 165 | 248 | 0 | pass / pass |
| original | tie | 4 | 16 | 4 | 16 | 0 | **fail** / **fail** |
| original | short | 4,602 / 5,999 | 4,686 / 6,083 | 795 / 793 | 875 / 873 | 0 | pass / pass |
| original | latest | 717 / 501 | — | 717 / 501 | — | 0 | pass / pass |
| edges | miss | 5,999 | 5,999 | 5,999 | 790 | 32 | pass / pass |
| edges | all | 4,601 / 6,004 | 4,685 / 6,088 | 798 / 795 | 881 / 878 | 32 | pass / pass |
| edges | old20 | 5,999 | 6,079 | 5,999 | 870 | 32 | pass / pass |
| edges | old21 | 10,595 / 11,998 | 10,679 / 12,082 | 6,791 / 6,789 | 1,667 / 1,664 | 64 | pass / pass |
| edges | old22 | 10,594 / 11,997 | 10,678 / 12,081 | 6,791 / 6,788 | 1,667 / 1,664 | 64 | pass / pass |
| edges | new22 | 4,601 / 6,004 | 4,685 / 6,088 | 798 / 795 | 881 / 878 | 32 | pass / pass |
| edges | latest | 722 / 505 | — | 722 / 505 | — | 0 | pass / pass |
| appended | miss | 20,274 | 20,274 | 20,274 | 6,964 | 40,643 | pass / pass |
| appended | all | 5,253 / 20,292 | 5,337 / 20,376 | 5,253 / 6,982 | 5,338 / 7,067 | 21 / 40,664 | **fail** / pass |
| appended | latest | 6,577 | — | 6,577 | — | 0 | pass / pass |
| deleted | miss | 19,172 | 19,172 | 19,172 | 6,861 | 36,872 | pass / pass |
| deleted | all | 5,253 / 19,190 | 5,337 / 19,274 | 5,253 / 6,879 | 5,338 / 6,964 | 21 / 36,893 | **fail** / pass |
| deleted | latest | 6,474 | — | 6,474 | — | 0 | pass / pass |
| vacuumed | miss | 19,075 | 19,075 | 19,075 | 943 | 0 | pass / pass |
| vacuumed | all | 5,253 / 19,093 | 5,337 / 19,177 | 961 | 1,031 | 0 | pass / pass |
| vacuumed | latest | 827 / 614 | — | 827 / 614 | — | 0 | pass / pass |
| long | miss | 26,758 | 26,758 | 26,759 | 2,976 | 0 | pass / pass |
| long | all | 15,158 / 26,777 | 15,242 / 26,861 | 2,995 | 3,064 | 0 | pass / pass |
| long | latest | 1,380 / 1,008 | — | 1,380 / 1,009 | — | 0 | pass / pass |

## Reproduction and limits

Run `python3 benchmarks/uri_cover.py --scale 100k --language en`. Two isolated PostgreSQL fixtures ran serially with matching initial data, settings and V1 indexes. Each advanced through these cumulative stages without rebuilding the extra index. Autovacuum was disabled only for the disposable API log table.

1. **Original:** three routes over the [historical window](../http_cases.py). Compare `/absent`, `api`, `brand`, `ro`, the last day, a single timestamp and the unfiltered first page.
2. **Edges:** mark the oldest and newest 22 URIs, then vacuum and analyze. Check 20, 21 and 22 old matches and 22 recent matches.
3. **Appended:** copy selected columns of the latest 20,000 rows with new keys and traces, keeping event times. These narrower rows induce ties, not representative write traffic.
4. **Deleted:** remove 20,000 rows ordered by creation time and ID. No manual maintenance between appending and measuring this stage.
5. **Vacuumed:** run `VACUUM (ANALYZE)` on the remaining 100,000 rows.
6. **Long:** rewrite all URIs to 512 characters with unique IDs and repetitive padding, then vacuum and analyze. This tests high cardinality, not typical compression or disk requirements.

Every query returns the exact total and 20 rows plus lookahead in one snapshot. URI queries infer the total below 21 matches. An [independent reference](../uri_scan.py) uses `position`, a separate count and an ordered page. The complete CSV matched, including NULLs, ties and the empty-page total. All 42 URI case/mode pairs used four combinations; the 12 unfiltered pairs used two. Each combination has one analyzed plan, not an automatic JDBC plan history, latency distribution or HTTP result.

The unfiltered control passed 12/12 here. In a separate 10k Chinese smoke run, five generic unfiltered controls exceeded 5% (for example, 57 → 86 originally). Do not extrapolate this screen to other sizes or workloads.

- Clean runner: `7e364ee658c1e64b68cca19c566840193d105ab3`. English V1, seed 42, secondary indexes built after loading.
- PostgreSQL 18.4, Linux arm64, 2 CPUs, 768 MiB, `shared_buffers=128MB`, `work_mem=4MB`.
- Image: `sha256:8ff36f3c66371cba71d20ceedccfc3de9669a68737607888c4ef0af93abe8e39`.
- Initial dataset SHA-256: `5b26c4cc6f0d37b2530a94ba76d628a8d32220ff6467832290f5a9432138d626`.
