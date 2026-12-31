"""Guard the fixed trial matrix and per-call vetoes without depending on plan choice."""

import io
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import slice_summaries as study
from failure_reuse import bind_query, inputs
from slice_queries import queries


class SliceSummariesTest(unittest.TestCase):
    def test_no_external_targets_or_large_runs(self):
        with redirect_stderr(io.StringIO()), patch("failure_reuse.cluster") as start:
            for args in (["--scale", "1m"], ["--run", "0123456789ab"], ["--url", "localhost"]):
                with self.assertRaises(SystemExit):
                    study.main(args)
            start.assert_not_called()

    def test_history_shapes_and_pair_counts(self):
        targets = controls = 0
        for name in study.PROFILES:
            for stop, shape, history, cases in study.matrix(name):
                variants = set()
                for case in cases:
                    raw, trial, binds = queries(study.filters_for(shape, case), stop)
                    if shape != "partial":
                        self.assertEqual(bind_query(raw, binds), inputs(case, shape=shape))
                    variants.add(bind_query(trial, binds)[0])
                    if stop is None or case in ("success", "all"):
                        controls += 1
                    else:
                        targets += 1
                self.assertEqual(len(variants), 1, (name, shape, history))
        self.assertEqual((targets, controls), (390, 202))

    def test_spill_veto_and_raw_controls(self):
        def sample(visits, temp=0):
            return dict(call=1, case="failure", visits=visits,
                        explain={"Plan": {"Temp Read Blocks": 0, "Temp Written Blocks": temp}})

        for fallback, threshold in ((True, 105), (False, 70)):
            self.assertTrue(study.screen([sample(100)], [sample(threshold)], fallback)[0]["passed"])
            for before, after in ((sample(100), sample(threshold + 1)), (sample(100, 1), sample(1)),
                                  (sample(100), sample(1, 1))):
                self.assertFalse(study.screen([before], [after], fallback)[0]["passed"])
