"""Offline attribution must use the same full plan, even when the count is skipped."""

import unittest
from itertools import product

from log_costs import render, review


def aggregate(hits, *, mode="Simple", loops=1):
    return {"Node Type": "Aggregate", "Partial Mode": mode, "Actual Loops": loops,
            "Actual Rows": int(loops > 0), "Shared Hit Blocks": hits, "Shared Read Blocks": 0}


def fixture(root, *, total=21, reuse=False):
    case = "rare" if reuse else "latest"
    sql = "WITH page_rows AS MATERIALIZED" if reuse else "SELECT"
    probes = []
    for part, mode in product(("page", "count", "full"), ("custom", "generic")):
        # Deliberately omit isolated counters: they must never be read.
        item = dict(case=case, statement=part, mode=mode)
        if part == "full":
            item.update(prepared=sql, explain={"Plan": root})
        probes.append(item)
    check = dict(total=total, rows=min(total, 21), current=1)
    return dict(suite="log-plans", complete=True, cases=[case], checks={case: check},
                results=probes, dataset={"api": {"rows": 10_000}})


def plan(rows, *children):
    return {"Node Type": "Sort", "Actual Loops": 1, "Actual Rows": max(1, rows),
            "Shared Hit Blocks": 90, "Shared Read Blocks": 10, "Plans": list(children)}


class LogCostsTest(unittest.TestCase):
    def test_count_finalize_already_includes_worker_visits(self):
        count = aggregate(95, mode="Finalize")
        count["Plans"] = [aggregate(95, mode="Partial", loops=3)]
        report = fixture(plan(21, count))
        self.assertIn("| latest | generic | 100 | 95 | 5 | 5.0000% |", render(report))

    def test_ignore_cte_consumer_and_observe_lookahead(self):
        for rows in (0, 20, 21):
            hits = 70 if rows == 21 else 0
            count = aggregate(hits, loops=int(rows == 21))
            count["Parent Relationship"] = "InitPlan"
            consumer = aggregate(100)
            consumer["Plans"] = [count]
            page = {"Node Type": "Limit", "Subplan Name": "CTE page_rows",
                    "Actual Loops": 1, "Actual Rows": rows}
            report = fixture(plan(rows, page, consumer), total=rows, reuse=True)
            self.assertEqual(review(report)["rare", "custom"], (100, hits))
            count["Actual Loops"] = int(rows < 21)
            with self.assertRaisesRegex(ValueError, "execution"):
                review(report)

    def test_reject_missing_duplicate_or_ambiguous_evidence(self):
        report = fixture(plan(21, aggregate(90)))
        items = report["results"]
        for bad in (items[:-1], items + [items[0]], items[:-1] + [items[0]]):
            with self.assertRaises(ValueError):
                review(dict(report, results=bad))
        for root in (plan(20, aggregate(90)), plan(21, aggregate(101)), plan(21),
                     plan(21, aggregate(90), aggregate(10))):
            with self.assertRaises(ValueError):
                review(fixture(root))
