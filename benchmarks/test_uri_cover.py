"""Assert correctness and decision boundaries, never portable optimizer choices."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import uri_cover
from database import container
from log_plans import predicate, prepare, statements
from reports_io import REPORTS


class UriCoverTest(unittest.TestCase):
    def test_delayed_details_preserve_filter_and_bind_order(self):
        filters = dict(requestUri="/absent")
        where, binds = predicate(filters)
        original = statements(filters, 0, 0)[0]["full"]
        sql, call = prepare(uri_cover.delayed(where), binds)
        self.assertEqual(call, prepare(original, binds)[1])
        self.assertEqual(sql.count("strpos(lower(request_uri),lower("), 2)
        self.assertIn("ORDER BY api_time DESC,id DESC LIMIT", sql)
        self.assertNotIn("user_agent", sql.split("SELECT totals.total")[0])
        self.assertIn("LEFT JOIN page_rows", sql)

    def test_fixed_targets_controls_and_spills(self):
        groups = uri_cover.stages(100_000)
        self.assertEqual(sum(map(len, groups.values())), 27)
        for group in groups.values():
            self.assertTrue({"miss", "all", "latest"} <= group.keys())
            for case in group:
                limit = 70 if case in ("miss", "all") else 105
                candidate = dict(visits=limit, temp_reads=0, temp_writes=0)
                self.assertTrue(uri_cover.passes(case, dict(visits=100), candidate))
                for change in (dict(visits=limit+1), dict(temp_reads=1), dict(temp_writes=1)):
                    self.assertFalse(uri_cover.passes(case, dict(visits=100), {**candidate, **change}))

    def test_only_isolated_small_profiles(self):
        with patch("uri_cover.cluster") as create, redirect_stderr(io.StringIO()):
            for args in (["--run", "123456789abc"], ["--scale", "1m"], ["--ddl", "arbitrary"]):
                with self.assertRaises(SystemExit):
                    uri_cover.main(args)
            create.assert_not_called()

    def test_all_arms_preserve_the_same_full_rows(self):
        report = json.loads(uri_cover.main(["--language", "zh"]).read_text())
        self.assertTrue(report["complete"])
        self.assertNotIn("pending", report)
        self.assertNotEqual(report["dataset"]["run"], report["cover_dataset"]["run"])
        for dataset in ("dataset", "cover_dataset"):
            with self.assertRaises(RuntimeError):
                container(report[dataset]["run"])
        self.assertEqual(len(report["results"]), 54)
        for stage, inputs in uri_cover.stages(10_000).items():
            self.assertIsNone(report["sizes"]["v1"][stage]["cover_bytes"])
            self.assertGreater(report["sizes"]["cover"][stage]["cover_bytes"], 0)
            for case, (term, total, _) in inputs.items():
                for mode in ("custom", "generic"):
                    pair = report["results"][f"{stage}.{case}.{mode}"]
                    self.assertEqual(pair["total"], total)
                    self.assertEqual(set(pair["cover"]), {"current", "delayed"} if term else {"current"})
                    for name, plan in pair["cover"].items():
                        self.assertEqual(plan["prepared"], pair["v1"][name]["prepared"])
                        if term and total < 21:
                            self.assertEqual(plan["count"], 0)
                    after = pair["cover"]["delayed" if term else "current"]
                    self.assertEqual(pair["passed"], uri_cover.passes(case, pair["v1"]["current"], after))

    def test_wrong_projection_aborts_and_cleans_up(self):
        before = set(REPORTS.glob("*-uri-cover.json"))
        original = uri_cover.execute_plan

        def corrupt(cid, mode, sql, binds):
            data, statement, explain = original(cid, mode, sql, binds)
            return (data + "bad" if "rows.id=keys.id" in sql else data), statement, explain

        with patch("uri_cover.execute_plan", side_effect=corrupt), self.assertRaisesRegex(RuntimeError, "delayed"):
            uri_cover.main([])
        path, = set(REPORTS.glob("*-uri-cover.json")) - before
        report = json.loads(path.read_text())
        self.assertFalse(report["complete"])
        self.assertEqual(report["pending"]["case"], "miss")
        with self.assertRaises(RuntimeError):
            container(report["dataset"]["run"])
