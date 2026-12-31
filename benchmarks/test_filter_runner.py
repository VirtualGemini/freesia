"""Only disposable fixtures can run DDL and replay writes."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import filter_runner
from database import container
from reports_io import REPORTS
from uri_costs import render


class FilterRunnerTest(unittest.TestCase):
    def test_reject_external_targets_large_loads_and_arbitrary_indexes(self):
        with redirect_stderr(io.StringIO()), patch("filter_runner.cluster") as create:
            for args in (["codes", "--run", "0123456789ab"], ["uri", "--scale", "1m"],
                         ["custom"], ["codes", "--transactions", "126"]):
                with self.subTest(args=args), self.assertRaises(SystemExit):
                    filter_runner.main(args)
            create.assert_not_called()

    def test_real_plans_locks_and_committed_batches_on_separate_clusters(self):
        for group, indexes in (("codes", ["v1", "composite", "partial"]), ("uri", ["v1", "trigram"])):
            with self.subTest(group=group):
                report = json.loads(filter_runner.main([group]).read_text())
                self.assertTrue(report["complete"])
                if group == "uri":
                    self.check_uri_review(report)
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

    def check_uri_review(self, report):
        # Reuse the smoke run: do not start another cluster for the offline reviewer.
        output = render(report)
        self.assertEqual(output.count("n/a / n/a / n/a"), 15)
        base, indexed = report["trials"]
        items = indexed["results"]
        for target, changes in (
            (report, dict(complete=False)),
            (indexed["dataset"], dict(run=base["dataset"]["run"])),
            (indexed["baseline_environment"], dict(cpus=0)),
            (indexed["build"], dict(ddl="wrong")),
            (indexed, dict(results=items[:-1])),
            (indexed, dict(results=items[:-1] + items[:1])),
            (items[0], dict(total=1)),
            (items[0], dict(sql=base["results"][0]["sql"])),
        ):
            with self.subTest(field=list(changes)), patch.dict(target, changes), self.assertRaises(ValueError):
                render(report)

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
