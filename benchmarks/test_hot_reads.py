"""Local correctness checks, not an HTTP performance gate."""

import io
import json
import secrets
import unittest
from contextlib import ExitStack, redirect_stderr
from unittest.mock import Mock, patch

import hot_reads
import http_metrics
import http_runner
from database import docker
from http_stack import K6, service
from k6_runner import install


class HotReadTest(unittest.TestCase):
    def test_reject_mixed_suites_and_non_fixture_scales(self):
        for args in (["--case", "brand"], ["--suite", "hot", "--case", "latest"],
                     ["--suite", "hot", "--scale", "100k"],
                     ["--suite", "hot", "--scale", "100m", "--confirm-large", "100m"]):
            with self.subTest(args=args), redirect_stderr(io.StringIO()), patch("http_runner.application") as app:
                with self.assertRaises(SystemExit) as error:
                    http_runner.main(args)
                self.assertEqual(error.exception.code, 2)
                app.assert_not_called()

    def test_catalog_keys_are_paired_and_localized_before_paging(self):
        cases = hot_reads.expectations("en", hot_reads.PATHS)
        self.assertEqual(cases["custom"]["total"], 0)
        self.assertEqual(cases["catalog"]["total"], 18)
        self.assertEqual(len({row["id"] for row in cases["catalog"]["records"]}), 18)
        for lang in ("zh", "en"):
            local = hot_reads.expectations(lang, ["localized", "builtin"])
            self.assertEqual(local["localized"]["records"],
                             [row for row in cases["catalog"]["records"] if row["language"] == lang])
            row, = local["builtin"]["records"]
            self.assertIn(row, local["localized"]["records"])
            self.assertEqual(row["subject"], hot_reads.PRODUCTS["product" + lang.title()] + " — " + row["name"])
            self.assertNotIn("content", row)

    def test_serial_duplicates_do_not_cross_request_boundaries(self):
        for values, expected in (((0, 1, 2), 1 / 3), ((2, 2, 2), .5), ((0, 0, 0), None)):
            snapshots = [dict(calls=n) for n in (0, 0, 0, values[0], 0, values[1], 0, values[2])]
            with patch("hot_reads.brand", side_effect=snapshots), patch("hot_reads.invoke") as invoke, \
                    patch("hot_reads.audit") as audit:
                result = hot_reads.probe("pg", "load", dict(cases={"catalog": {}}, clients=8))["catalog"]
                self.assertEqual(result["duplicate_fraction"], expected)
                self.assertEqual(result["global_calls"], list(values))
                self.assertEqual(audit.call_count, 3)
                for call in invoke.call_args_list[1:]:
                    self.assertEqual(call.args[1]["clients"], 1)
                    self.assertEqual(call.args[1]["transactions"], 1)
                    self.assertRegex(call.args[1]["marker"], r"^Probe/[1-3]$")

    def test_mixed_login_reads_ambiguous_shapes_and_resets_invalidate_observations(self):
        with patch("hot_reads.brand", side_effect=[dict(calls=1), dict(calls=2)]), patch("hot_reads.invoke"):
            with self.assertRaises(RuntimeError):
                hot_reads.probe("pg", "load", {})
        for value in ("0|0|0|0|0|0|0", "2|3|3|0|0|0|0", "1|3|2|0|0|0|0", "1|3|3|0|0|0|1"):
            with patch("http_metrics.read", return_value=value), self.assertRaises(RuntimeError):
                http_metrics.brand("pg")
        for end in (1, float("nan"), float("inf")):
            with self.assertRaises(RuntimeError):
                http_metrics.delta(dict(n=2), dict(n=end))

    def test_async_audit_checks_subject_route_trace_and_deadline(self):
        with patch("k6_runner.read", side_effect=["1|1|1", "2|2|2"]) as query, patch("k6_runner.time.sleep"):
            self.assertEqual(hot_reads.audit("pg", "brand", 1, 2), 2)
            self.assertIn("account_id IS NULL", query.call_args.args[1])
            self.assertIn("request_uri='/api/brand'", query.call_args.args[1])
        for invalid in ("2|1|2", "2|2|1", "3|3|3", "1|1|1"):
            with patch("k6_runner.read", return_value=invalid), patch("k6_runner.time.monotonic", side_effect=[0, 11]):
                with self.assertRaises(RuntimeError):
                    hot_reads.audit("pg", "builtin", 2, 2)

    def test_gc_pause_uses_cumulative_timer_deltas_not_a_rolling_maximum(self):
        def snapshot(count, seconds, peak):
            return json.dumps(dict(name="jvm.gc.pause", baseUnit="seconds", measurements=[
                dict(statistic="COUNT", value=count), dict(statistic="TOTAL_TIME", value=seconds),
                dict(statistic="MAX", value=peak)]))

        with patch("http_metrics.docker", side_effect=[snapshot(7, .25, .1), snapshot(9, .375, .08)]):
            start = http_metrics.timer("app", "jvm.gc.pause")
            end = http_metrics.timer("app", "jvm.gc.pause")
        self.assertEqual(http_metrics.delta(start, end), dict(count=2, total_ms=125))
        with patch("http_metrics.docker", return_value=snapshot(3, .125, .08)), self.assertRaises(RuntimeError):
            http_metrics.timer("app", "hikaricp.connections.acquire")

    def test_activity_samples_distinguish_unobserved_from_zero(self):
        for row, locks, age in (("0|0|", None, None), ("0|0|31", None, 31), ("3|0|1.2", 0, 1.2), ("3|2|4", 2, 4)):
            stop = Mock()
            stop.is_set.side_effect = [False, True]
            with patch("http_metrics.read", return_value=row):
                result = http_metrics.sample_locks("pg", stop)
                self.assertEqual(result["lock_samples"], locks)
                self.assertEqual(result["max_observed_transaction_ms"], age)

    def test_k6_rejects_stale_brand_and_wrong_template_projections(self):
        network = "freesia-http-" + secrets.token_hex(6)
        with ExitStack() as stack:
            nid = docker("network", "create", "--internal", network)
            stack.callback(docker, "network", "rm", nid)
            cid = service(stack, network, "k6", K6, 1, "256m", "exec sleep infinity")
            install(cid)
            config = dict(products=hot_reads.PRODUCTS, cases=hot_reads.expectations("zh", hot_reads.PATHS))
            docker("exec", "-i", cid, "sh", "-ec", "cat >/tmp/input.json", sql=json.dumps(config))
            script = """
                import { validate, input } from './api.ts'
                export default function () {
                  function check(name, data) {
                    validate({status:200, body:JSON.stringify({code:200, msg:'OK', data})}, name)
                  }
                  const brand = {revision:1, values:input.products}
                  const row = {...input.cases.builtin.records[0], templateType:'SYSTEM', enabled:1, content:'{{code}}'}
                  const records = input.cases.catalog.records.map(r => ({...r, templateType:'SYSTEM', enabled:1}))
                  const page = {page:1, size:20, total:18, pages:1, records}
                  check('brand', brand)
                  check('builtin', row)
                  check('catalog', page)
                  for (const [name, bad] of [
                    ['brand', {...brand, revision:0}], ['brand', {...brand, values:{}}],
                    ['builtin', {...row, language:'en'}], ['builtin', {...row, subject:'wrong'}],
                    ['builtin', {...row, content:null}], ['catalog', {...page, total:17}],
                    ['catalog', {...page, records:[...records].reverse()}],
                    ['catalog', {...page, records:records.map(r => ({...r, content:'unexpected'}))}]
                  ]) {
                    try { check(name, bad); return } catch {}
                  }
                  console.log('verified')
                }
            """
            output = docker("exec", "-i", cid, "sh", "-ec", """
                cat >/tmp/check.ts
                k6 run -q --no-usage-report --summary-mode=disabled --log-format raw --log-output=stdout /tmp/check.ts
            """, sql=script)
            self.assertEqual(output, "verified")
