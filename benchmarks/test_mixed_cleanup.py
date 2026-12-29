"""Regression checks for the isolated scheduled cleanup experiment."""

import subprocess
import unittest
from datetime import date
from unittest.mock import patch

import mixed_cleanup as cleanup
from benchmark import dataset, parameters
from database import cluster, execute
from http_cases import expectations
from mixed_reads import STREAMS
from queries import read
from reports_io import ROUNDS


class CleanupTest(unittest.TestCase):
    def test_cutoffs_are_strict_and_exclude_warmup(self):
        for index in (0, ROUNDS + 1):
            with self.assertRaises(ValueError):
                cleanup.age(date(2026, 8, 2), index)
        with self.assertRaises(ValueError):
            cleanup.age(date(2026, 1, 29), 1)
        self.assertEqual(cleanup.age(date(2026, 1, 30), 1), 181)

    def test_fixture_keeps_foreground_oracle_and_straddles_creation_cutoffs(self):
        params = parameters("10k")
        with cluster() as (_, pg):
            execute(pg, dataset("en", params) + cleanup.fixture())
            cases = expectations(pg, 10_000, STREAMS)
            self.assertEqual([cases[k]["total"] for k in ("latest", "hot", "rare", "none")],
                             [10_000, 2_000, 10, 0])
            original = cleanup.snapshot(pg, params, 0)
            self.assertEqual(len(set(original)), ROUNDS + 1)
            with self.assertRaises(subprocess.CalledProcessError) as error:
                cleanup.arm(pg, cleanup.schedule(pg), 1, 16, True)
            self.assertIn("active HTTP cleanup fixture", error.exception.stderr)
            for i in range(1, ROUNDS + 1):
                cutoff = f"timestamptz '2025-08-0{i+1} 03:00Z'"
                self.assertEqual(read(pg, f"""
                    SELECT count(*) FROM freesia.sys_api_log WHERE api_time < {cutoff}
                    AND created_at BETWEEN {cutoff} - interval '1 microsecond'
                                       AND {cutoff} + interval '1 microsecond'
                """), "3")
                with self.assertRaisesRegex(RuntimeError, "survivors"):
                    cleanup.snapshot(pg, params, i)
                execute(pg, f"DELETE FROM freesia.sys_api_log WHERE created_at < {cutoff}")
                self.assertEqual(cleanup.snapshot(pg, params, i), original[i:])
            execute(pg, "UPDATE freesia.sys_api_log SET cost_time_ms=3 WHERE created_at='2025-08-04 03:00Z'")
            self.assertNotEqual(cleanup.snapshot(pg, params, ROUNDS), original[ROUNDS:])
            execute(pg, "DELETE FROM freesia.sys_login_log")
            with self.assertRaisesRegex(RuntimeError, "populations"):
                cleanup.snapshot(pg, params, ROUNDS)

    def test_never_arm_after_window_exit_or_without_foreground(self):
        with patch("mixed_cleanup.read", return_value=""), patch("mixed_cleanup.arm") as arm:
            with self.assertRaisesRegex(RuntimeError, "deadline"):
                with cleanup.during("pg", date(2026, 8, 1), 1, 16, True):
                    pass
            arm.assert_not_called()

    def test_watermark_and_schedule_are_mandatory(self):
        day = date(2026, 8, 1)
        with patch("mixed_cleanup.read", return_value="pending"), \
                patch("mixed_cleanup.time.monotonic", side_effect=[0, 31]):
            with self.assertRaisesRegex(RuntimeError, "did not advance"):
                cleanup.completion("pg", day, 1, True)
        with patch("mixed_cleanup.read", return_value=""):
            with self.assertRaisesRegex(RuntimeError, "UTC schedule"):
                cleanup.completion("pg", day, 1, False)

    def test_exact_receipts_must_precede_the_completion_commit(self):
        rows = [f"1000|{i*10}|{i*10+5}|t" for i in range(32)] + ["1|320|325|t"]
        with patch("mixed_cleanup.read", return_value="\n".join(rows)):
            self.assertEqual(len(cleanup.transactions("pg", 1, 326)), 33)
            with self.assertRaisesRegex(RuntimeError, "transaction times"):
                cleanup.transactions("pg", 1, 324)
            with self.assertRaisesRegex(RuntimeError, "audit"):
                cleanup.transactions("pg", 0, 326)
        for tail in ("", "2|320|325|t", "1|320|325|f", "1|320|325|", "1|320||t", "1|314|325|t"):
            with patch("mixed_cleanup.read", return_value="\n".join(rows[:-1] + [tail])):
                with self.subTest(tail=tail), self.assertRaises(RuntimeError):
                    cleanup.transactions("pg", 1, 326)

    def test_poll_gaps_cannot_prove_transaction_overlap(self):
        report = dict(cleanup=dict(mode="run"), dataset=dict(parameters={}))
        markers = dict(latest=9, createGroup=16)
        spans = [(10, 15), (30, 35)]
        with patch("mixed_cleanup.read", return_value="10|f\n15|t\n20|f\n30|t\n35|f"):
            actual = cleanup.overlap("pg", markers, spans)
            self.assertEqual(actual, dict(cycle_ms=.025, batch_ms=.010, cycle_reads=2, cycle_writes=2,
                                          batch_reads=1, batch_writes=1))
        for starts in ("18|f\n20|t", "11|f", "11|t"):
            trial = dict(round=1)
            with patch("mixed_cleanup.completion"), patch("mixed_cleanup.transactions", return_value=spans), \
                    patch("mixed_cleanup.snapshot", return_value=[]), patch("mixed_cleanup.read", side_effect=["f", starts]):
                with self.subTest(starts=starts), self.assertRaisesRegex(RuntimeError, "overlap"):
                    cleanup.reconcile("pg", report, date(2026, 8, 1), ["original"], trial, markers)
                self.assertIn("batch_reads", trial["cleanup"])
