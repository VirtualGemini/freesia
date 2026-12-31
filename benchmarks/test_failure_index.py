"""Check exact pages, attribution and write controls without asserting planner choices."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import failure_index as index
import failure_index_writes as writes
from benchmark import load_fixture, parameters
from database import cluster, container, execute
from failure_reuse import inputs, reference
from queries import TABLE


class FailureIndexTest(unittest.TestCase):
    def test_no_large_runs_external_targets_or_free_form_ddl(self):
        with redirect_stderr(io.StringIO()), patch("failure_reuse.cluster") as jdbc, \
                patch("failure_index_writes.cluster") as writer:
            for main in (index.main, writes.main):
                for flags in (["--scale", "1m"], ["--run", "0123456789ab"], ["--index", "other"]):
                    with self.assertRaises(SystemExit):
                        main(flags)
            jdbc.assert_not_called()
            writer.assert_not_called()

    def test_ui_omits_dates_and_business_code_even_in_the_count(self):
        sql, bindings = inputs("failure", shape="dual")
        self.assertEqual(bindings, "0 500 21 21 0 500")
        self.assertEqual(inputs("success", shape="dual"), (sql, "1 200 21 21 1 200"))
        self.assertNotIn("business_code=", sql)
        self.assertNotIn("api_time>", sql)
        self.assertNotIn("api_time<", sql)
        self.assertEqual(inputs("all", shape="unfiltered")[1], "21")

    def test_dual_oracle_retains_null_codes_and_out_of_window_rows(self):
        with cluster() as (run, cid):
            load_fixture(run, cid, parameters("10k"), "en", "after")
            execute(cid, f"""
                UPDATE {TABLE} SET business_code=NULL WHERE result=0;
                UPDATE {TABLE} SET api_time='2026-01-02',business_code=500
                WHERE id=(SELECT id FROM {TABLE} WHERE result=0 ORDER BY id LIMIT 1);
            """)
            rows = reference(cid, "failure", shape="dual").split(",")
            self.assertEqual(len(rows), 10)
            self.assertTrue(rows[0].endswith(":0:500:500"))
            self.assertTrue(all(r.startswith("10:") and r.endswith(":0:null:500") for r in rows[1:]))

    def test_pair_by_call_not_mode_and_apply_both_thresholds(self):
        first = dict(call=1, case="failure", visits=100, mode="custom")
        second = dict(call=2, case="all", visits=100, mode="custom")
        after = [dict(first, visits=70, mode="generic"), dict(second, visits=105)]
        for expected in (True, False):
            pairs = index.compare([first, second], after)
            self.assertEqual([p["passed"] for p in pairs], [expected, expected])
            for sample in after:
                sample["visits"] += 1
        for wrong in (after[:1], after[::-1], [first, dict(second, case="success")]):
            with self.assertRaises(RuntimeError):
                index.compare([first, second], wrong)

    def test_skipped_counts_do_not_credit_an_unused_index(self):
        page = {"Subplan Name": "CTE page_rows", "Actual Rows": 20,
                "Shared Hit Blocks": 4, "Shared Read Blocks": 1}
        count = {"Subplan Name": "InitPlan 2", "Actual Loops": 0, "Index Name": "filter_trial",
                 "Shared Hit Blocks": 0, "Shared Read Blocks": 0}
        root = {"Temp Read Blocks": 0, "Temp Written Blocks": 0, "Plans": [page, count]}
        sample = dict(case="recent", explain={"Plan": root})
        index.attribute(sample, 20)
        self.assertFalse(sample["used_index"])
        self.assertEqual((sample["page_visits"], sample["count_visits"]), (5, 0))
        page["Actual Rows"] = 21
        with self.assertRaisesRegex(RuntimeError, "count"):
            index.attribute(sample, 21)
        root["Temp Written Blocks"] = 1
        with self.assertRaisesRegex(RuntimeError, "temporary"):
            index.attribute(sample, 21)

    def test_rotate_and_check_both_baselines(self):
        schedule = list(writes.schedule())
        self.assertEqual(len(schedule), 12)
        for period in (10, 1000):
            for clients in (2, 8):
                orders = [s for p, c, s in schedule if (p, c) == (period, clients)]
                self.assertEqual(len(orders), 3)
                for position in zip(*orders):
                    self.assertCountEqual(position, "ABI")
        arms = {k: dict(timed=dict(tps=t)) for k, t in zip("ABI", (100, 105, 96))}
        self.assertTrue(writes.compare(arms)["stable"])
        self.assertFalse(writes.compare(arms)["within_budget"])
        arms["B"]["timed"]["tps"] = 94
        self.assertFalse(writes.compare(arms)["stable"])

    def test_single_event_receipts_and_teardown(self):
        with patch.object(writes, "schedule", return_value=[(1000, 8, "BIA")]):
            report = json.loads(writes.main([]).read_text())
        self.assertTrue(report["complete"])
        trial, = report["trials"]
        for key, arm in trial["arms"].items():
            self.assertEqual(arm["build"] is not None, key == "I")
            self.assertEqual(arm["warm"]["failed_events"], 2)
            self.assertEqual(arm["timed"]["failed_events"], 8)
            self.assertEqual(arm["timed"]["samples"], 8000)
            self.assertGreater(arm["timed"]["wal_bytes"], 0)
        with self.assertRaises(RuntimeError):
            container(report["dataset"]["run"])
