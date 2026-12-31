"""Correctness checks only; plan choices and timings are not portable CI assertions."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import uri_scan
from database import container
from reports_io import REPORTS


class UriScanTest(unittest.TestCase):
    def test_only_disposable_small_fixtures(self):
        with redirect_stderr(io.StringIO()), patch("uri_scan.cluster") as create:
            for args in (["--scale", "1m"], ["--run", "0123456789ab"], ["--term", "user"]):
                with self.subTest(args=args), self.assertRaises(SystemExit):
                    uri_scan.main(args)
            create.assert_not_called()

    def test_both_modes_preserve_projection_totals_and_order(self):
        report = json.loads(uri_scan.main(["--language", "zh"]).read_text())
        self.assertTrue(report["complete"])
        self.assertNotIn("pending", report)
        with self.assertRaises(RuntimeError):
            container(report["dataset"]["run"])
        totals = dict(original=dict(miss=0, all=10000, brand=500, dayMiss=0, dayAll=2000, tie=3),
                      edges=dict(miss=0, all=10000, old20=20, old21=21, old22=22, new22=22))
        pairs = {(p["stage"], p["case"], p["mode"]): p for p in report["results"]}
        self.assertEqual(len(report["results"]), 24)
        for stage, cases in totals.items():
            for name, total in cases.items():
                digests = set()
                for mode in ("custom", "generic"):
                    pair = pairs[stage, name, mode]
                    self.assertEqual(pair["total"], total)
                    digests.add(pair["csv_sha256"])
                    self.assertIn("count(*) OVER ()", pair["window"]["prepared"])
                    for arm, occurrences in (("current", 2), ("window", 1)):
                        plan = pair[arm]
                        for predicate in ("api_time>=", "api_time<=", "strpos("):
                            self.assertEqual(plan["prepared"].count(predicate), occurrences)
                        root = plan["explain"]["Plan"]
                        self.assertEqual(plan["visits"], root["Shared Hit Blocks"] + root["Shared Read Blocks"])
                        self.assertEqual(plan["temp_reads"], root["Temp Read Blocks"])
                        self.assertEqual(plan["temp_writes"], root["Temp Written Blocks"])
                self.assertEqual(len(digests), 1)

    def test_mismatched_wide_column_keeps_incomplete_report_and_removes_fixture(self):
        original = uri_scan.execute_plan

        def corrupt(cid, mode, sql, binds):
            data, statement, explain = original(cid, mode, sql, binds)
            if "OVER ()" in sql and binds["requestUri"][1] == "api":
                data = data.replace("/api/", "/wrong/")
            return data, statement, explain

        before = set(REPORTS.glob("*-uri-scan.json"))
        with patch("uri_scan.execute_plan", side_effect=corrupt), self.assertRaisesRegex(RuntimeError, "window"):
            uri_scan.main([])
        path, = set(REPORTS.glob("*-uri-scan.json")) - before
        report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertEqual(report["pending"], dict(stage="original", case="all", mode="custom"))
        self.assertEqual(len(report["results"]), 2)
        with self.assertRaises(RuntimeError):
            container(report["dataset"]["run"])
