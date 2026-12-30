"""Only disposable fixtures can run DDL and replay writes."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import filter_runner
from database import container
from reports_io import REPORTS
from uri_tail import compare


class FilterRunnerTest(unittest.TestCase):
    def test_reject_external_targets_large_loads_and_arbitrary_indexes(self):
        with redirect_stderr(io.StringIO()), patch("filter_runner.cluster") as create:
            for args in (["codes", "--run", "0123456789ab"], ["uri", "--scale", "1m"],
                         ["uri-tail", "--scale", "1m"], ["custom"], ["codes", "--transactions", "126"]):
                with self.subTest(args=args), self.assertRaises(SystemExit):
                    filter_runner.main(args)
            create.assert_not_called()

    def test_real_plans_locks_and_committed_batches_on_separate_clusters(self):
        for group, indexes in (("codes", ["v1", "composite", "partial"]), ("uri", ["v1", "trigram"])):
            with self.subTest(group=group):
                report = json.loads(filter_runner.main([group]).read_text())
                self.assertTrue(report["complete"])
                trials = report["trials"]
                self.assertEqual([t["index"] for t in trials], indexes)
                self.assertEqual(len({t["dataset"]["run"] for t in trials}), len(indexes))
                self.assertEqual(len({t["dataset"]["dataset_sha256"] for t in trials}), 1)
                for trial in trials:
                    with self.assertRaises(RuntimeError):
                        container(trial["dataset"]["run"])
                    if trial["index"] != "v1":
                        build = trial["build"]
                        self.assertIn("ShareLock", build["locks"])
                        self.assertGreater(build["bytes"], 0)
                        self.assertGreater(build["wal_bytes"], 0)
                    if group == "codes":
                        self.assertEqual(set(trial["bound_plans"]), {"generic", "custom"})
                    self.assertEqual(len(trial["writes"]), 3)
                    for batch in trial["writes"]:
                        self.assertEqual(batch["rows"], 10000)
                        self.assertGreater(batch["wal_bytes"], 0)
                        self.assertGreater(batch["rows_per_second"], 0)
                    self.assertTrue(trial["results"])
                    for result in trial["results"]:
                        self.assertIn("Shared Hit Blocks", result["explain"]["Plan"])
                        self.assertEqual([r["samples"] for r in result["rounds"]], [1, 1, 1])

    def test_uri_tail_pairs_alternate_on_one_disposable_v1_fixture(self):
        report = json.loads(filter_runner.main(["uri-tail", "--language", "zh"]).read_text())
        self.assertTrue(report["complete"])
        trial, = report["trials"]
        self.assertEqual(trial["index"], "v1")
        self.assertNotIn("writes", trial)
        self.assertNotIn("build", trial)
        self.assertIn("UPDATE freesia.sys_api_log", trial["fixture_sql"])
        self.assertEqual(trial["rate"], 20)
        self.assertEqual(len(trial["results"]), 18)
        for item in trial["results"]:
            self.assertIn("WITH page_rows AS MATERIALIZED", item["sql"])
            self.assertEqual("FILTER (WHERE" in item["sql"], item["variant"] == "probe")
            self.assertEqual([r["samples"] for r in item["rounds"]], [1, 1, 1])
        self.assertEqual(set(trial["pairs"]), {r["case"] for r in trial["results"]})
        for pairs in trial["pairs"].values():
            self.assertEqual([p["first"] for p in pairs], ["current", "probe", "current"])
            self.assertTrue(all(p["p95_change_pct"] is None for p in pairs))
        with self.assertRaises(RuntimeError):
            container(trial["dataset"]["run"])

    def test_uri_tail_stops_before_timing_a_wrong_result(self):
        with patch("uri_tail.read", side_effect=["first", "[{}]", "different"]), \
                patch("uri_tail.measure") as run, \
                self.assertRaisesRegex(RuntimeError, "Result mismatch"):
            filter_runner.main(["uri-tail"])
        run.assert_not_called()

    def test_paired_reads_flag_invalid_measurements_instead_of_replacing_them(self):
        counters = dict(blocks=10, maintenance=[1, 2, 3, 4], busy=False, temp=50)
        current = dict(start=counters, end=dict(counters, blocks=1010), samples=100,
                       zero_us=0, tps=20, p95_ms=10, cgroup=dict(throttled_usec=0))
        probe = dict(current, start=current["end"], end=dict(counters, blocks=1710), p95_ms=11)
        pair = compare(current, probe)
        self.assertFalse(pair["invalid"])
        self.assertAlmostEqual(pair["block_change_pct"], -30)
        self.assertAlmostEqual(pair["p95_change_pct"], 10)
        for bad in (dict(tps=19), dict(cgroup={}), dict(cgroup=dict(throttled_usec=1)),
                    dict(zero_us=1), dict(end=counters), dict(end=dict(probe["end"], temp=51)),
                    dict(start=dict(probe["start"], busy=True)),
                    dict(end=dict(probe["end"], maintenance=[1, 2, 4, 4]))):
            with self.subTest(bad=bad):
                invalid = compare(current, dict(probe, **bad))
                self.assertTrue(invalid["invalid"])
                self.assertIsNone(invalid["block_change_pct"])
                self.assertIsNone(invalid["p95_change_pct"])

    def test_mismatch_stops_before_replay_and_preserves_incomplete_report(self):
        before = set(REPORTS.glob("*-filters.json"))
        with patch("filter_runner.read", side_effect=["first", "different"]), \
                patch("filter_runner.write_probe") as writes, patch("filter_runner.measure") as measure, \
                self.assertRaisesRegex(RuntimeError, "Result mismatch"):
            filter_runner.main(["uri"])
        measure.assert_not_called()
        writes.assert_not_called()
        path, = set(REPORTS.glob("*-filters.json")) - before
        report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertEqual(report["failure"]["kind"], "RuntimeError")
        with self.assertRaises(RuntimeError):
            container(report["trials"][0]["dataset"]["run"])
