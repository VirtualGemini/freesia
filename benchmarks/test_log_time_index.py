"""Test the fixed read screen and isolation, not an optimizer's index choice."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest.mock import patch

import log_page_probe as probe
import log_time_index as trial
from database import container
from reports_io import REPORTS


class LogTimeIndexTest(unittest.TestCase):
    def test_pages_track_live_size(self):
        for rows in (10_000, 12_000, 100_000, 120_000):
            self.assertEqual(probe.offsets(rows), dict(
                latest=0, cursor=20, offset8pct=rows * 8 // 100, half=rows // 2,
                p90=rows * 9 // 10, last=rows - 20, recent=0, crossMonth=0, unbounded=0))

    def test_gate_includes_both_plans_and_uses_root_not_count(self):
        for case in probe.TARGETS + probe.CONTROLS:
            limit = 105 if case in ("recent", "crossMonth", "unbounded") else 70
            before = dict(visits=100, count=80, temp=0)
            after = dict(visits=limit, count=60, temp=0)
            self.assertTrue(probe.passes(case, before, after))
            self.assertFalse(probe.passes(case, before, dict(after, visits=limit + 1, count=10)))
            self.assertFalse(probe.passes(case, dict(before, temp=1), after))
            self.assertFalse(probe.passes(case, before, dict(after, temp=1)))

    def test_only_fixed_offline_experiments(self):
        with patch.object(trial, "cluster") as create, redirect_stderr(io.StringIO()):
            for args in (["--run", "123456789abc"], ["--scale", "1m"], ["--ddl", "arbitrary"]):
                with self.assertRaises(SystemExit):
                    trial.main(args)
            create.assert_not_called()

    def test_ordered_pages_and_totals_across_four_fixtures(self):
        # Exercise each SQL shape against PostgreSQL without repeating the full
        # diagnostic matrix in CI. Never publish a reduced run as evidence.
        offsets = probe.offsets

        def sample(rows):
            cases = ("cursor", "last", "recent") if rows == 12000 else ("unbounded", "half")
            return {case: offset for case, offset in offsets(rows).items() if case in cases}

        with tempfile.TemporaryDirectory() as tmp, patch.object(trial, "REPORTS", Path(tmp)), \
                patch.object(probe, "offsets", sample):
            report = json.loads(trial.main(["--language", "zh"]).read_text())
        self.assertTrue(report["complete"])
        self.assertNotIn("pending", report)
        runs = {f["dataset"]["run"] for f in report["fixtures"].values()}
        self.assertEqual(len(runs), 4)
        for run in runs:
            with self.assertRaises(RuntimeError):
                container(run)
        self.assertEqual(len(report["results"]), 8)
        verdicts = []
        for stage in trial.STAGES:
            rows = 12000 if stage == "appended" else 10000
            tied = report["results"][f"tied.{stage}"]
            unique = report["results"][f"unique.{stage}"]
            self.assertEqual(tied["v1"]["ordered_ids"], unique["v1"]["ordered_ids"])
            self.assertEqual(unique["trial"]["timestamps"], rows)
            self.assertLess(tied["trial"]["timestamps"], rows)
            for group in (tied, unique):
                self.assertIsNone(group["v1"]["trial_bytes"])
                self.assertGreater(group["trial"]["trial_bytes"], 0)
                for name, pair in group["pairs"].items():
                    case, _ = name.split(".")
                    before, after = pair["v1"], pair["trial"]
                    sql = after["prepared"]
                    self.assertEqual(sql, before["prepared"])
                    self.assertEqual("api_time>=" in sql, case != "unbounded")
                    self.assertEqual("(api_time,id)<" in sql, case == "cursor")
                    self.assertEqual("::uuid[]" in sql, case in ("offset8pct", "half", "p90", "last"))
                    self.assertEqual(after["explain"]["Plan"]["Actual Rows"], 20 if case == "last" else 21)
                    if case not in ("recent", "crossMonth"):
                        self.assertEqual(pair["inputs"]["total"], rows)
                    for sample in (before, after):
                        self.assertEqual(sample["visits"], sample["count"] + sample["outside"])
                        self.assertTrue(sample["count_scans"])
                    self.assertEqual(pair["passed"], probe.passes(case, before, after))
                    verdicts.append(pair["passed"])
        self.assertEqual(len(verdicts), 36)
        self.assertEqual(report["passed"], all(verdicts))

    def test_wrong_projection_leaves_incomplete_report_and_removes_fixture(self):
        before = set(REPORTS.glob("*-log-time-index.json"))
        with patch.object(probe, "execute_plan", return_value=("bad", "", {"Plan": {}})):
            with self.assertRaisesRegex(RuntimeError, "projection"):
                trial.main([])
        path, = set(REPORTS.glob("*-log-time-index.json")) - before
        report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertNotIn("passed", report)
        self.assertEqual(report["pending"]["case"], "latest")
        with self.assertRaises(RuntimeError):
            container(report["fixtures"]["tied.v1"]["dataset"]["run"])
