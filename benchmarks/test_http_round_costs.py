"""Offline checks for resource units, limits and incomplete log runs."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from benchmark import HERE
from http_budget import compare
from http_round_costs import costs, render
from test_http_baseline import REVISION, fixture, interrupted


def observed(report):
    expected = dict(rows=20, total=report["dataset"]["api"]["rows"] // 5)
    report["checks"] = dict.fromkeys(("hot", "recent"), expected)
    for row in report["results"]:
        if "audited" in row:
            row.update(cgroup=dict(postgres=dict(usage_usec=12_000_000, throttled_usec=1200),
                                   admin=dict(usage_usec=500_000)),
                       pool_acquire=dict(count=2000, total_ms=6),
                       postgres_activity=dict(polls=10, active_samples=30, lock_samples=2))
    return report


class RoundCostTest(unittest.TestCase):
    def test_cpu_and_throttling_per_request_but_pool_per_acquisition(self):
        row = observed(fixture())["results"][0]
        self.assertEqual(costs(row), dict(pg_ms=12, admin_ms=.5, throttled_us=1.2,
                                          pool_us=3, polls=10, active=30, locks=2))
        row["postgres_activity"].update(active_samples=0, lock_samples=None)
        self.assertIsNone(costs(row)["locks"])

    def test_reject_reset_or_unavailable_measurements(self):
        row = observed(fixture())["results"][0]
        for target, changes in (
                (row["cgroup"]["postgres"], dict(usage_usec=-1, throttled_usec=True)),
                (row["pool_acquire"], dict(count=0, total_ms=float("nan"))),
                (row["postgres_activity"], dict(polls=0, active_samples=0, lock_samples=31))):
            for key, value in changes.items():
                previous = target[key]
                target[key] = value
                with self.subTest(key=key), self.assertRaises(ValueError):
                    costs(row)
                target[key] = previous

    def test_same_limits_use_both_tails_before_rounding_and_leave_v1_unchanged(self):
        report = observed(fixture())
        hot = [t for t in report["results"] if t["case"] == "hot"]
        hot[0].update(p95_ms=400, p99_ms=800, max_ms=800)
        hot[1].update(p95_ms=400.001, p99_ms=800, max_ms=800)
        hot[2].update(p95_ms=400, p99_ms=1000.001, max_ms=1001)
        report["latency_budget"] = compare(report)
        output = render(report, REVISION, "10k")
        self.assertIn("| 400/800 | 1 | 3 |", output)
        self.assertIn("| 500/1000 | 2 | 3 |", output)
        self.assertEqual(output.count("| exceeded |"), 2)
        self.assertEqual(report["latency_budget"], compare(report))
        report["checks"]["recent"] = dict(rows=20, total=1)
        with self.assertRaises(ValueError):
            render(report, REVISION, "10k")

    def test_timeout_omits_missing_rounds_and_incomplete_pair(self):
        report = observed(fixture())
        del report["latency_budget"]
        report.update(complete=False, continue_on_timeout=True, failure=dict(kind="IncompleteSuite"))
        counts = dict(duration_ms=900001, iterations=100, errors=0, dropped=892, started=108, expected=1000)
        for i, row in enumerate(report["results"]):
            if row["case"] == "hot":
                state = dict(timeout=counts, drained=108) if row["round"] == 1 else dict(skipped=True)
                report["results"][i] = dict(case="hot", round=row["round"], **state)
        output = render(report, REVISION, "10k")
        self.assertIn("36/39 audited rounds", output)
        self.assertNotIn("| hot |", output)
        self.assertNotIn("Same limits", output)
        self.assertIn("| recent | 3 |", output)
        report["results"][-1]["audited"] = 999
        with self.assertRaises(ValueError):
            render(report, REVISION, "10k")

    def test_interrupted_cli_keeps_nonzero_exit_and_rejects_wrong_revision(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.json"
            path.write_text(json.dumps(dict(observed(interrupted()), secret="never-publish")))
            args = [sys.executable, str(HERE / "http_round_costs.py"), str(path), "--scale", "10m", "--revision"]
            result = subprocess.run([*args, REVISION], capture_output=True, text=True)
            self.assertEqual(result.returncode, 1)
            self.assertIn("18/42 audited rounds", result.stdout)
            self.assertNotIn("never-publish", result.stdout)
            wrong = subprocess.run([*args, "b" * 40], capture_output=True, text=True)
            self.assertEqual((wrong.returncode, wrong.stdout), (2, ""))
