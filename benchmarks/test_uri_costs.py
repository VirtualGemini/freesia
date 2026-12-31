"""Check attribution independently of the optimizer's choices on the smoke dataset."""

import unittest
from unittest.mock import patch

from uri_costs import percentiles, plan_cost


def branch(kind, hits, rows, loops=1):
    return {"Node Type": kind, "Actual Loops": loops, "Actual Rows": rows,
            "Shared Hit Blocks": hits, "Shared Read Blocks": 0}


def bitmap(loops):
    return {"Node Type": "Bitmap Index Scan", "Actual Loops": loops, "Index Name": "filter_trial"}


def plan(rows):
    page = branch("Limit", 9, rows)
    page["Subplan Name"] = "CTE page_rows"
    execute = int(rows == 21)
    count = branch("Aggregate", 80 * execute, execute, execute)
    count.update({"Partial Mode": "Simple", "Parent Relationship": "InitPlan"})
    root = branch("Sort", 15 + 80 * execute, max(1, rows))
    root.update({"Temp Read Blocks": 3, "Temp Written Blocks": 2,
                 "Plans": [page, branch("Aggregate", 0, 1) | {"Partial Mode": "Simple"}, count]})
    return root, page, count


class UriCostsTest(unittest.TestCase):
    def test_miss_uses_page_bitmap_not_skipped_count(self):
        root, page, count = plan(0)
        page["Plans"] = [bitmap(1)]
        count["Plans"] = [bitmap(0)]
        self.assertEqual(plan_cost(root, 0, True), ("15 (9 / 0)", "page", (3, 2)))
        with self.assertRaises(ValueError):
            plan_cost(root, 0, False)
        count["Plans"] = [bitmap(1)]
        with self.assertRaises(ValueError):
            plan_cost(root, 0, True)

    def test_index_presence_is_not_execution(self):
        root, page, count = plan(21)
        self.assertEqual(plan_cost(root, 500, True)[1], "none")
        count["Plans"] = [bitmap(1)]
        self.assertEqual(plan_cost(root, 500, True)[1], "count")
        for target, key, bad in ((root, "Shared Hit Blocks", 88), (page, "Actual Rows", 20),
                                 (count, "Actual Loops", 0)):
            with self.subTest(key=key), patch.dict(target, {key: bad}), self.assertRaises(ValueError):
                plan_cost(root, 500, True)

    def test_rounds_are_not_pooled(self):
        sample = dict(samples=120, errors=0, p50_ms=1, p95_ms=2, max_ms=4)
        rounds = [sample, dict(sample, p95_ms=3), sample]
        self.assertEqual(percentiles(rounds, 120), "2.000 / 3.000 / 2.000")
        for bad in (dict(errors=1), dict(samples=119), dict(p95_ms=None), dict(p95_ms=5)):
            with self.assertRaises(ValueError):
                percentiles(rounds[:2] + [dict(sample, **bad)], 120)
        with self.assertRaises(ValueError):
            percentiles(rounds[:2], 120)
