"""Check buffer trial invariants without imposing latency targets in CI."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest.mock import patch

import log_residency as probe
from database import container


def rounds():
    def result(small):
        root = {"Node Type": "Index Only Scan", "Index Name": "time", "Heap Fetches": 0,
                "Temp Read Blocks": 0, "Temp Written Blocks": 0}
        return dict(explain={"Plan": root}, reads=100 if small else 20, visits=200, count_reads=10,
                    read_ms=1, wall_ms=100 if small else 90, cpu_ms=100 if small else 90, throttled_us=0)
    return [[result(small) for _ in range(3)] for small in [True, False, False, True]]


class ResidencyTest(unittest.TestCase):
    def test_offline_and_small_only(self):
        with patch.object(probe, "cluster") as create, redirect_stderr(io.StringIO()):
            for flag in ("--run", "--scale", "--sql", "--keep", "--budget"):
                with self.assertRaises(SystemExit):
                    probe.main([flag, "1m"])
            create.assert_not_called()
        with patch.object(probe, "execute") as execute, self.assertRaises(ValueError):
            probe.restart("cid", 128)
        execute.assert_not_called()

    def test_require_both_orders_and_both_costs(self):
        arms = rounds()
        arms[1][0].update(wall_ms=300, reads=50)
        result = probe.compare(arms)
        self.assertTrue(result["matched"] and result["separated"] and result["cheaper"])
        self.assertFalse(result["fewer_visits"])
        for row in arms[2]:
            row.update(cpu_ms=111, reads=21)
        result = probe.compare(arms)
        self.assertFalse(result["separated"] or result["cheaper"] or result["regression"])
        for row in arms[1]:
            row.update(cpu_ms=111)
        self.assertTrue(probe.compare(arms)["regression"])
        for row in arms[0]:
            row.update(reads=0)
        self.assertFalse(probe.compare(arms)["separated"])

    def test_refuse_unmatched_or_incomplete_samples(self):
        for key in ("Index Name", "Workers Launched", "Heap Fetches", "Temp Read Blocks", "Actual Loops"):
            arms = rounds()
            arms[-1][1]["explain"]["Plan"][key] = 1
            self.assertEqual(probe.compare(arms), dict(matched=False))
        arms = rounds()
        arms[0][0]["throttled_us"] = 1
        self.assertFalse(probe.compare(arms)["matched"])
        with self.assertRaises(ValueError):
            probe.compare(arms[:2])
        arms[1].pop()
        with self.assertRaises(ValueError):
            probe.compare(arms)

    def test_batch_units_and_invalid_counters(self):
        start = dict(cpu="usage_usec 400\nthrottled_usec 200", wall=500)
        end = dict(cpu="usage_usec 1600\nthrottled_usec 208", wall=2900)
        self.assertEqual(probe.batch(start, end), dict(cpu_ms=1.2, wall_ms=2.4, throttled_us=8))
        for invalid in (start, dict(end, wall=0), dict(end, cpu="usage_usec 1\nthrottled_usec 200")):
            with self.assertRaises(ValueError):
                probe.batch(start, invalid)

    def test_restart_and_complete_projection(self):
        # Exercise just one restart and two statements, not wall-clock results.
        with probe.cluster() as (run, cid):
            manifest = probe.load_fixture(run, cid, probe.parameters("10k"), "zh", "after")
            queries = probe.inputs(cid, 10000)
            self.assertEqual(queries["hot"]["total"], 2000)
            self.assertEqual(queries["last"]["length"], 20)
            with tempfile.TemporaryDirectory() as tmp, patch.object(probe, "ORDER", (2,)), \
                    patch.object(probe, "CASES", ("hot",)), patch.object(probe, "CALLS", 2):
                report = dict(dataset=manifest, arms=[])
                with self.assertRaisesRegex(ValueError, "Incomplete buffer"):
                    # Use the real collection path but refuse a missing arm.
                    probe.collect(run, cid, report, Path(tmp) / "report.json")
            with self.assertRaisesRegex(ValueError, "projection"):
                probe.measure(cid, dict(queries["last"], csv_sha256="wrong"), "generic")
        with self.assertRaises(RuntimeError):
            container(run)

    def test_interrupted_restart_keeps_partial_report(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(probe, "REPORTS", Path(tmp)), \
                patch.object(probe, "cluster") as cluster, patch.object(probe, "load_fixture", return_value={}), \
                patch.object(probe, "collect", side_effect=KeyboardInterrupt):
            cluster.return_value.__enter__.return_value = ("run", "cid")
            with self.assertRaises(KeyboardInterrupt):
                probe.main([])
            path, = Path(tmp).glob("*.json")
            report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertEqual(report["failure"]["kind"], "KeyboardInterrupt")
