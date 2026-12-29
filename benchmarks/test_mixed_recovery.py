"""Check continuous load accounting independently of machine speed."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest.mock import patch

import http_runner
import mixed_reads
import mixed_recovery as recovery
from test_mixed import samples


def series(steps, seconds):
    windows = []
    for factor in steps:
        metrics = samples(seconds * factor)
        metrics["createGroup"] = metrics["hot"].copy()
        for row in metrics.values():
            row["finish"] = dict(row["finish"], max=seconds * 1000 + 5)
        windows.append(metrics)
    totals = {k: {key: sum(w[k][key] for w in windows) for key in mixed_reads.COUNTS} for k in windows[0]}
    return dict(windows=windows, totals=totals)


def measure(trial, seconds=50, change=None):
    plan = recovery.profile(seconds)
    raw = series([s["factor"] for s in plan["steps"]], seconds)
    if change:
        change(raw)
    recovery.measure(trial, raw, plan["streams"], plan["steps"], seconds)
    return trial


class RecoveryTest(unittest.TestCase):
    def test_only_explicit_bounded_write_experiments(self):
        args = ["--suite", "mixed", "--writes", "--recovery"]
        with redirect_stderr(io.StringIO()), patch("http_runner.application") as app:
            for invalid in (["--recovery"], ["--suite", "mixed", "--recovery"],
                            args + ["--seconds", "9"], args + ["--seconds", "91"],
                            args + ["--case", "detail"], args + ["--clients", "8"],
                            args + ["--scale", "100m"], args + ["--archive", "run"], args + ["--cleanup", "control"]):
                with self.subTest(args=invalid), self.assertRaises(SystemExit):
                    http_runner.main(invalid)
            app.assert_not_called()

    def test_fixed_mix_window_denominators_and_no_pooled_percentiles(self):
        result = measure({})
        self.assertEqual(result["elapsed_ms"], 350005)
        self.assertEqual(result["totals"]["createGroup"]["valid"], 1200)
        self.assertEqual([sum(c["expected"] for c in w["cases"].values()) for w in result["windows"]],
                         [1100, 2200, 3300, 3300, 1100, 1100, 1100])
        for w in result["windows"]:
            for case in w["cases"].values():
                self.assertEqual(case["successful_per_second"], case["expected"] * 1000 / 50005)
                self.assertEqual(case["p95_ms"], 5)
                self.assertIsNone(case["p99_ms"])
        peak = measure({}, 90)["windows"][2]["cases"]
        self.assertEqual(peak["latest"]["p99_ms"], 10)
        self.assertIsNone(peak["none"]["p99_ms"])

    def test_reject_missed_slots_and_inconsistent_or_invalid_windows(self):
        trial = {}
        with self.assertRaisesRegex(RuntimeError, "Dropped"):
            measure(trial, change=lambda r: r["totals"]["hot"].update(dropped_iterations=1))
        self.assertNotIn("windows", trial)
        self.assertEqual(trial["totals"]["hot"]["dropped_iterations"], 1)
        for change in (lambda r: r["windows"].pop(),
                       lambda r: r["windows"][0]["latest"].update(timeouts=1),
                       lambda r: r["windows"][1]["createGroup"].update(wrong=1),
                       lambda r: r["totals"]["detail"].update(iterations=1),
                       lambda r: r["totals"]["rare"].update(valid=True)):
            with self.assertRaises((ValueError, RuntimeError)):
                measure({}, change=change)
        result = measure({})
        result["cgroup"] = dict(k6=dict(usage_usec=1, throttled_usec=0, lifetime_memory_peak_bytes=100))
        result["windows"][3]["cases"]["rare"]["max_start_lag_ms"] = 100
        with self.assertRaisesRegex(RuntimeError, "saturation"):
            mixed_reads.check_generator(result, dict(cpus=1, memory_bytes=1000))

    def test_one_invocation_per_round_and_private_receipts_span_windows(self):
        report = dict(profile=recovery.profile(10), results=[], environment=dict(k6={}),
                      runner=dict(inputs_dirty=False))
        seen = set()
        batches = []

        def respond(cid, args, script):
            self.assertEqual(script, "mixed")
            for spec in args["streams"].values():
                for marker in spec["markers"]:
                    self.assertNotIn(marker, seen)
                    seen.add(marker)
            raw = series(args["steps"], args["seconds"])
            n = raw["totals"]["createGroup"]["valid"]
            return json.dumps(raw) + "".join(
                f"\n{i} 01900000-0000-7000-8000-{i:012x} {i:032x}" for i in reversed(range(n)))

        def verify(pg, marker, entries, cumulative):
            self.assertIn(f"Trial/{marker}", seen)
            batches.append((min(entries), len(entries), cumulative))
            if len(batches) == 9:
                raise RuntimeError("Audit mismatch")
            return dict(committed=len(entries), audited=len(entries), access_audited=len(entries))

        with tempfile.TemporaryDirectory() as tmp, patch("mixed_recovery.window"), \
                patch("mixed_reads.check_generator"), patch("mixed_recovery.run_k6", side_effect=respond) as run, \
                patch("mixed_recovery.audit", side_effect=lambda pg, tag, n: n), \
                patch("mixed_recovery.verify", side_effect=verify):
            path = Path(tmp) / "result.json"
            with self.assertRaisesRegex(RuntimeError, "Audit mismatch"):
                recovery.collect(dict(k6="load", postgres="pg"), dict(password="private"), report, path)
            for secret in ("private", "Trial/", "01900000-0000-7000-8000-"):
                self.assertNotIn(secret, path.read_text())
        self.assertEqual(run.call_count, 3)
        self.assertEqual(len(seen), 15 * 8)
        self.assertEqual(batches, [(0, 10, 10), (0, 20, 250), (20, 40, 250), (60, 60, 250),
                                   (120, 60, 250), (180, 20, 250), (200, 20, 250), (220, 20, 250), (0, 20, 490)])
