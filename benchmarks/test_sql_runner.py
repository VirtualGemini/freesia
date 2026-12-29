"""Public SQL runner: fail closed on mismatches, preserve partial evidence."""

import io
import json
import subprocess
import unittest
from dataclasses import replace
from contextlib import redirect_stderr
from unittest.mock import patch

import benchmark
import sql_runner
import mail_queries
import mail_records
from database import cluster, execute


class RunnerTest(unittest.TestCase):
    def test_report_binds_live_dataset_and_preserves_interrupted_round(self):
        with cluster() as (run, cid):
            with patch("benchmark.cluster") as create:
                create.return_value.__enter__.return_value = (run, cid)
                benchmark.main(["prepare", "--scale", "10k"])
            manifest = benchmark.HERE / "reports" / f"{run}.json"
            args = [run, "--case", "cursor", "--case", "last", "--compare-baseline", "--transactions", "2"]
            result = sql_runner.main(args)
            report = json.loads(result.read_text())
            self.assertTrue(report["complete"])
            self.assertEqual(report["dataset"]["run"], run)
            self.assertEqual(report["checks"]["cursor"]["total"], 10_000)
            self.assertTrue(report["compare_baseline"])
            self.assertEqual(len(report["results"]), 7)
            self.assertEqual([r["case"] for r in report["results"] if r["statement"] == "baseline"], ["last"])
            for item in report["results"]:
                self.assertIn("Shared Read Blocks", item["explain"]["Plan"])
                self.assertEqual(len(item["rounds"]), 3)
                self.assertEqual(item["rounds"][0]["samples"], 2)
                self.assertIsNone(item["rounds"][0]["p95_ms"])

            with patch("sql_runner.measure", side_effect=subprocess.CalledProcessError(1, "pgbench")):
                with self.assertRaises(subprocess.CalledProcessError):
                    sql_runner.main(args)
            failed, = set(manifest.parent.glob(run + "-sql-*.json")) - {result}
            partial = json.loads(failed.read_text())
            self.assertFalse(partial["complete"])
            self.assertEqual(partial["failure"], {"kind": "CalledProcessError", "exit_code": 1})
            self.assertTrue(json.loads(result.read_text())["complete"])
            with self.assertRaisesRegex(ValueError, "unavailable"):
                sql_runner.main([run, "--case", "offset800k"])
            execute(cid, "DELETE FROM freesia.sys_api_log WHERE id=(SELECT id FROM freesia.sys_api_log LIMIT 1)")
            with self.assertRaisesRegex(RuntimeError, "dataset"):
                sql_runner.main(args)

    def test_sent_message_full_and_baseline_match_the_independent_oracle(self):
        with cluster() as (run, cid):
            with patch("benchmark.cluster") as create:
                create.return_value.__enter__.return_value = (run, cid)
                benchmark.main(["prepare", "--scale", "10k"])
            cases = mail_queries.scenarios(cid, 1000, mail_records.CASES)
            for case in cases.values():
                mail_queries.verify(cid, case)
            for name in ("mailNext", "mailContinue"):
                self.assertEqual(len(cases[name].expected["records"]), 21)
                self.assertRegex(cases[name].full, r"\.\d{6}\+00'")
            case = cases["mail90"]
            for bad in (replace(case, full=case.full.replace("m.created_at DESC,m.id DESC,t.id", "m.created_at,m.id,t.id")),
                        replace(case, baseline=cases["mailHalf"].full)):
                with self.assertRaises(RuntimeError):
                    mail_queries.verify(cid, bad)
            path = sql_runner.main([run, "--suite", "mail", "--case", "mailContinue", "--compare-baseline"])
            report = json.loads(path.read_text())
            self.assertTrue(report["complete"])
            self.assertEqual(report["checks"]["mailContinue"], dict(total=1000, rows=20))
            self.assertEqual([r["statement"] for r in report["results"]], ["full", "baseline"])
            with self.assertRaisesRegex(ValueError, "Unknown mail"):
                sql_runner.main([run, "--suite", "mail", "--case", "latest"])

    def test_reject_non_fixture_input_and_resource_overrides(self):
        for args in (["../test"], ["0123456789ab", "--clients", "128"],
                     ["0123456789ab", "--transactions", "0"],
                     ["0123456789ab", "--cache", "restart", "--transactions", "2"],
                     ["0123456789ab", "--case", "SELECT 1"]):
            with self.subTest(args=args), redirect_stderr(io.StringIO()), patch("sql_runner.container") as lookup:
                with self.assertRaises((SystemExit, ValueError)):
                    sql_runner.main(args)
                lookup.assert_not_called()
