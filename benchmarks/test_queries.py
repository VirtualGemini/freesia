"""Read contracts must hold before any timed samples count."""

import unittest
from dataclasses import replace
from unittest.mock import patch

from benchmark import dataset, parameters
from database import cluster, execute
from queries import listing, scenarios, verify


class QueryTest(unittest.TestCase):
    @patch("queries.read", return_value="|".join(["0"*32, "1"*32, "2025-12-31 23:59:59", "2"*32]))
    def test_offset_800k_is_never_silently_scaled_down(self, _):
        self.assertNotIn("offset800k", scenarios("cid", 100_000))
        large = scenarios("cid", 100_000_000)
        for key, offset in (("offset800k", 800_000), ("half", 50_000_000),
                            ("p90", 90_000_000), ("last", 99_999_980)):
            self.assertIn(f"LIMIT 21 OFFSET {offset}", large[key].page)
            self.assertIn("keys USING (id)", large[key].baseline)
            self.assertIn(f"totals.total - {offset} - 21", large[key].full)

    def test_all_queries_against_real_ties_scopes_and_empty_pages(self):
        with cluster() as (_, cid):
            execute(cid, dataset("zh", parameters("10k"), "after"))
            cases = scenarios(cid, 10_000)
            results = {name: verify(cid, case) for name, case in cases.items()}
            self.assertEqual(results["latest"], (10_000, 21))
            self.assertEqual(results["cursor"], (10_000, 21))
            self.assertEqual(results["last"], (10_000, 20))
            self.assertEqual(results["textMiss"], (0, 0))
            self.assertEqual(results["textMatch"], (10_000, 21))
            for offset in (20, 1000, 1980, 1997, 2000, 2040):
                case = listing("username='bench_1'", offset=offset)
                self.assertEqual(verify(cid, case), (2000, max(0, min(21, 2000 - offset))))
            self.assertEqual(results["hot"], (2000, 21))
            self.assertEqual(results["recent"], (2000, 21))
            filtered = {"failure": 10, "failureStatus": 10, "failureMiss": 0, "failureDay": 2,
                        "rare": 10, "trace": 1, "none": 0, "session": 2000}
            for name, total in filtered.items():
                with self.subTest(case=name):
                    self.assertEqual(results[name], (total, min(total, 21)))
                    self.assertTrue(cases[name].baseline)
                    self.assertNotEqual(cases[name].full, cases[name].baseline)
            self.assertEqual(results["denied"], (0, 0))
            self.assertTrue(0 < results["organization"][0] < 10_000)
            self.assertEqual(results["detail"], (1, 1))
            for bad in (replace(cases["last"], baseline=cases["latest"].full),
                        replace(cases["cursor"], page=cases["latest"].page),
                        replace(cases["hot"], count=cases["latest"].count),
                        replace(cases["denied"], full=cases["latest"].full),
                        replace(cases["latest"], full=cases["latest"].full.replace(
                            "rows.id DESC", "rows.id ASC"))):
                with self.assertRaises(RuntimeError):
                    verify(cid, bad)
