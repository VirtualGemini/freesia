"""Validate HTTP-shaped prepared SQL on offline fixtures, not its speed."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

import benchmark
import log_costs
import log_plans
import sql_runner
from database import cluster, execute
from http_cases import pages
from queries import TABLE, read, scenarios
from reports_io import REPORTS, save


class LogPlanTest(unittest.TestCase):
    def test_duplicate_binds_and_jump_direction_are_preserved(self):
        queries, binds = log_plans.statements({}, 800_000, 10_000_000)
        statement, call = log_plans.prepare(queries["full"], binds)
        self.assertIn("::uuid[]", statement)
        self.assertEqual(statement.count("api_time>="), 3)
        self.assertEqual(call.count("800000"), 6)
        self.assertEqual(call.count("2025-12-31T23:59:59.999999+00:00"), 3)
        self.assertIn("SELECT :known AS total", queries["page"])
        self.assertNotIn("count(*)", queries["page"])
        self.assertIn("ORDER BY api_time ASC,id ASC", queries["page"])
        self.assertNotIn(":known", queries["full"])
        self.assertNotIn(":skip", queries["count"])
        for field in ("apiTimeStart", "requestUri", "accountId", "httpStatus"):
            with self.subTest(field=field), self.assertRaises(ValueError):
                parts, values = log_plans.statements({field: "'; SELECT 1"}, 0, 0)
                log_plans.prepare(parts["full"], values)

    def test_no_timing_or_mutating_options(self):
        with redirect_stderr(io.StringIO()), patch("sql_runner.container") as lookup:
            for flags in (["--clients", "8"], ["--transactions", "125"], ["--cache", "restart"],
                          ["--compare-baseline"]):
                with self.subTest(flags=flags), self.assertRaises(SystemExit):
                    sql_runner.main(["0123456789ab", "--suite", "log-plans", *flags])
            lookup.assert_not_called()

    def test_all_list_plans_and_partial_failure(self):
        with cluster() as (run, cid):
            REPORTS.mkdir(exist_ok=True)
            manifest = benchmark.load_fixture(run, cid, benchmark.parameters("10k"), "en", "after")
            save(REPORTS / f"{run}.json", manifest)
            args = [run, "--suite", "log-plans"]
            with patch("sql_runner.measure") as measure:
                path = sql_runner.main(args)
                measure.assert_not_called()
            report = json.loads(path.read_text())
            self.assertTrue(report["complete"])
            self.assertNotIn("pending", report)
            names = set(pages(10_000)) - {"detail"}
            self.assertEqual(set(report["cases"]), names)
            self.assertEqual(len(report["results"]), 6 * len(names))
            self.assertEqual(report["checks"]["cursor"], dict(total=10000, rows=21, current=2))
            self.assertEqual(report["checks"]["recent"]["total"], 2000)
            self.assertEqual(report["checks"]["crossMonth"]["total"], 201)
            self.assertEqual(report["checks"]["rare"]["rows"], 10)
            self.assertEqual(report["checks"]["last"]["rows"], 20)
            self.assertEqual(report["checks"]["textMiss"]["rows"], 0)
            plans = {(r["case"], r["statement"], r["mode"]): r for r in report["results"]}
            for name in names:
                for part in ("count", "page", "full"):
                    for mode in ("custom", "generic"):
                        item = plans[name, part, mode]
                        self.assertIn("Shared Hit Blocks", item["explain"]["Plan"])
                        self.assertIn("api_time>=", item["prepared"])
                        self.assertIn("api_time<=", item["prepared"])
            self.assertIn("(api_time,id)<", plans["cursor", "page", "custom"]["prepared"])
            self.assertNotIn("(api_time,id)<", plans["cursor", "count", "custom"]["prepared"])
            costs = log_costs.review(report)
            self.assertEqual(len(costs), 2 * len(names))
            for (name, mode), (root, count) in costs.items():
                plan = plans[name, "full", mode]["explain"]["Plan"]
                self.assertEqual(root, plan["Shared Hit Blocks"] + plan["Shared Read Blocks"])
                self.assertEqual(count == 0, name in {"rare", "none", "textMiss"})
            with self.assertRaisesRegex(ValueError, "unavailable"):
                sql_runner.main([*args, "--case", "offset800k"])
            with patch("log_plans.probe", side_effect=RuntimeError("interrupted")):
                with self.assertRaisesRegex(RuntimeError, "interrupted"):
                    sql_runner.main([*args, "--case", "last"])
            failed, = set(REPORTS.glob(run + "-sql-*.json")) - {path}
            partial = json.loads(failed.read_text())
            self.assertFalse(partial["complete"])
            with self.assertRaisesRegex(ValueError, "complete"):
                log_costs.review(partial)
            self.assertEqual(partial["pending"], dict(case="last", statement="page", mode="custom"))

    def test_rare_count_boundary_with_tied_rows(self):
        # Not a measured fixture. Force both sides of the 20+1 branch at 10k.
        with cluster() as (_, cid):
            execute(cid, benchmark.dataset("zh", benchmark.parameters("10k"), "after"))
            case = scenarios(cid, 10_000)["rare"]
            for size in (20, 21, 22):
                execute(cid, f"""
                    UPDATE {TABLE} SET result=0, http_status=500, business_code=500
                    WHERE id IN (SELECT id FROM {TABLE} WHERE result=1 ORDER BY api_time,id
                                 LIMIT {10 if size == 20 else 1})
                """)
                expected = read(cid, case.reference).splitlines()
                self.assertEqual(len(expected), min(21, size))
                parts, binds = log_plans.statements(log_plans.filters_for(cid)["rare"], 0, size)
                for mode in ("custom", "generic"):
                    log_plans.probe(cid, mode, parts["full"], binds, "full", expected, size)
            with self.assertRaisesRegex(RuntimeError, "total"):
                log_plans.probe(cid, "generic", parts["full"], binds, "full", expected, 21)
            with self.assertRaisesRegex(RuntimeError, "order"):
                log_plans.probe(cid, "custom", parts["full"], binds, "full", expected[::-1], 22)
