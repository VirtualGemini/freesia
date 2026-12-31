"""Exercise isolation, outcome controls and plan attribution without requiring a JDK in CI."""

import base64
import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from pathlib import Path
from unittest.mock import patch

import failure_reuse as probe
from database import cluster, container


class FailureReuseTest(unittest.TestCase):
    def test_no_external_targets_or_large_runs(self):
        with redirect_stderr(io.StringIO()), patch("failure_reuse.cluster") as start:
            for args in (["--scale", "1m"], ["--run", "0123456789ab"], ["--url", "localhost"]):
                with self.assertRaises(SystemExit):
                    probe.main(args)
            start.assert_not_called()

    def test_bind_order_and_time_bounds(self):
        sql, bindings = probe.inputs("failure")
        self.assertEqual(sql.count("?"), 12)
        self.assertEqual(sql, probe.inputs("success")[0])
        self.assertEqual(sql, probe.inputs("recent")[0])
        where = "0 2025-09-03T00:00:00Z 2025-12-31T23:59:59.999999Z 500 500"
        self.assertEqual(bindings, f"{where} 21 21 {where}")
        self.assertEqual(probe.inputs("recent")[1], bindings.replace("09-03", "12-31"))

    def test_distributions_preserve_sparse_keys_and_failure_is_incomplete(self):
        with cluster(jdbc=True) as (run, cid), tempfile.TemporaryDirectory() as tmp:
            probe.load_fixture(run, cid, probe.parameters("10k"), "en", "after")
            probe.enable_observation(cid, "fixture")
            path = Path(tmp) / "report.json"
            report = dict(dataset=dict(api=dict(rows=10_000)), complete=False, profiles={})
            with patch("failure_reuse.docker", return_value="truncated"):
                with self.assertRaises(ValueError):
                    probe.collect(cid, "unused", "unused", report, path)
            saved = json.loads(path.read_text())
            self.assertFalse(saved["complete"])
            self.assertEqual(saved["pending"], dict(profile="original", history="steady"))
            original = saved["profiles"]["original"]
            self.assertEqual(original["histogram"]["0/500/500"], 10)
            self.assertEqual(probe.stage(cid, "linked", 10_000)[0]["0/500/500"], 1000)
            self.assertEqual(len(probe.reference(cid, "failure").split(",")), 21)
            histogram, keys = probe.stage(cid, "independent", 10_000)
            self.assertEqual(len(histogram), 8)
            self.assertEqual(keys, original["failure_keys_sha256"])
            for case in ("failure", "recent"):
                self.assertEqual(probe.reference(cid, case), original["expected"][case])
        with self.assertRaises(RuntimeError):
            container(run)

    def test_counter_deltas_not_execution_number_determine_named_mode(self):
        plan = {"Actual Loops": 1, "Actual Rows": 1, "Shared Hit Blocks": 3, "Shared Read Blocks": 2}
        raw = json.dumps({"Query Text": "SELECT $1", "Plan": plan}).encode()
        suffix = "\trow\t" + base64.b64encode(raw).decode()
        lines = ["21\t5\t42.7.15\t25"] + ["-\t0\t0" + suffix] * 4
        lines += [f"S_1\t{i}\t0" + suffix for i in range(1, 7)]
        cases = ["failure"] * 11

        def decode(last):
            return probe.decode(lines + [last + suffix], cases, "SELECT ?", {"failure": "row"})

        session = decode("S_1\t6\t1")
        self.assertEqual([s["mode"] for s in session["samples"]], ["unnamed"] * 4 + ["custom"] * 6 + ["generic"])
        self.assertEqual(session["samples"][-1]["visits"], 5)
        for last in ("S_2\t6\t1", "S_1\t6\t0", "S_1\t7\t1", "-\t0\t0"):
            with self.assertRaisesRegex(RuntimeError, "attribute"):
                decode(last)
        with self.assertRaisesRegex(RuntimeError, "page or plan"):
            probe.decode(lines, cases[:-1], "SELECT ?", {"failure": "wrong"})
