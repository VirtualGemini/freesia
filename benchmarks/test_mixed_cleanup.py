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
