"""Check the maintenance contrasts, not specific optimizer decisions."""

import io
import json
import tempfile
import unittest
from contextlib import redirect_stderr
from copy import deepcopy
from pathlib import Path
from unittest.mock import patch

import log_maintenance as probe
from database import container


class MaintenanceTest(unittest.TestCase):
    def test_offline_only(self):
        with patch.object(probe, "cluster") as create, redirect_stderr(io.StringIO()):
            for flag in ("--run", "--scale", "--sql", "--keep"):
                with self.assertRaises(SystemExit):
                    probe.main([flag, "1m"])
            create.assert_not_called()

    def test_independent_copies_after_cleanup(self):
        # One small V1 fixture in CI. Touch every arm; do not assert a planner
        # choice or run the entire diagnostic matrix in the workflow.
        with probe.cluster() as (run, cid):
            probe.load_fixture(run, cid, probe.parameters("10k"), "zh", "after")
            writes = probe.prepare_writes(cid, 10_000, "backfill", "deleted")
            self.assertFalse(writes["strict_tail"])
            data, stats = {}, {}
            for arm in probe.forks(cid):
                stats[arm] = probe.catalog(cid)
                data[arm] = probe.fingerprint(cid)
                # Poison only this copy. The next one must still match.
                probe.execute(cid, f"DELETE FROM {probe.TABLE} WHERE api_time >= '2025-12-31 00:00Z'")
        with self.assertRaises(RuntimeError):
            container(run)
        self.assertEqual(list(data), ["untouched", "analyze", "vacuum", "both"])
        for state in data.values():
            self.assertEqual(state, data["untouched"])
            self.assertEqual((state["rows"], state["recent"]), (10000, 4000))
        self.assertLess(stats["untouched"]["relpages"], stats["untouched"]["heap_pages"])
        self.assertLess(stats["analyze"]["relallvisible"], stats["analyze"]["heap_pages"])
        for arm in ("vacuum", "both"):
            self.assertEqual(stats[arm]["relallvisible"], stats[arm]["heap_pages"])

    def test_only_compare_matching_inputs_and_data(self):
        scan = {"Node Type": "Seq Scan", "Relation Name": "sys_api_log", "Actual Loops": 1, "Plan Rows": 12000}
        root = {"Node Type": "Aggregate", "Partial Mode": "Simple", "Actual Rows": 1, "Actual Loops": 1,
                "Shared Hit Blocks": 3, "Shared Read Blocks": 0, "Plans": [scan]}
        before = dict(prepared="query", visits=100, temp=0, explain={"Plan": root})
        pair = dict(inputs={"total": 12000}, untouched=before, analyze=dict(before, visits=95))
        data = dict(rows=12000, recent=4000, digest="same")
        group = dict(data=dict(untouched=data, analyze=data), pairs={
            f"{case}.{mode}": deepcopy(pair)
            for case in probe.TARGETS + probe.CONTROLS for mode in ("custom", "generic")})
        reference = deepcopy(group)

        def check():
            probe.compare(group, "analyze", reference, 10000, 12000)

        check()
        self.assertFalse(group["pairs"]["latest.custom"]["passed"]["analyze"])
        self.assertTrue(group["pairs"]["recent.generic"]["passed"]["analyze"])
        self.assertIsNone(group["pairs"]["latest.custom"]["analyze"]["heap_fetches"])
        with patch.dict(group["data"]["analyze"], digest="different"), \
                self.assertRaisesRegex(RuntimeError, "contents"):
            check()
        with patch.dict(group["pairs"]["latest.custom"]["inputs"], total=11999), \
                self.assertRaisesRegex(RuntimeError, "page"):
            check()
        group["pairs"].pop("cursor.generic")
        with self.assertRaisesRegex(RuntimeError, "Incomplete"):
            check()

    def test_failure_never_publishes_a_complete_matrix(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(probe, "REPORTS", Path(tmp)), \
                patch.object(probe, "cluster", side_effect=RuntimeError("interrupted")):
            with self.assertRaisesRegex(RuntimeError, "interrupted"):
                probe.main([])
            path, = Path(tmp).glob("*.json")
            report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertEqual(report["pending"]["group"], "ordered.inserted")
        self.assertEqual(report["failure"]["kind"], "RuntimeError")
