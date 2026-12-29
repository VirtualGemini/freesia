"""Exercise actual scenario accounting without an application or a reachable target."""

import io
import json
import secrets
import tempfile
import unittest
from contextlib import ExitStack, redirect_stderr
from pathlib import Path
from unittest.mock import patch

import http_runner
import mixed_reads
from database import docker
from http_stack import K6, service
from k6_runner import install, run_k6


class MixedK6Test(unittest.TestCase):
    def test_isolate_scenario_metrics_and_do_not_export_setup(self):
        name = "freesia-http-" + secrets.token_hex(6)
        with ExitStack() as stack:
            network = docker("network", "create", "--internal", name)
            stack.callback(docker, "network", "rm", network)
            # Loop back to the k6 container itself, with no server on port 8080.
            cid = service(stack, name, "k6", K6, 1, "256m", "exec sleep infinity", "--network-alias", "admin")
            install(cid)
            docker("exec", "-i", cid, "sh", "-ec", "cat >/tmp/probe.ts", sql="""
                import { outcome } from './mixed.ts'
                export { options, default, handleSummary } from './mixed.ts'
                export function setup() {
                  const bad = {status: 200, body: '{"code":200,"msg":"ok","data":{}}'}
                  const write = {status: 200, headers:{'X-Trace-Id':'a'.repeat(32)},
                    body:JSON.stringify({code:200, msg:'ok', data:'01900000-0000-7000-8000-000000000001'})}
                  if (outcome({...write, headers:{}}, 'createGroup', 0) !== 'wrong' ||
                      outcome({...write, body:bad.body}, 'createGroup', 0) !== 'wrong' ||
                      outcome(bad, 'latest') !== 'wrong' ||
                      outcome({status: 500}, 'latest') !== 'failures' ||
                      outcome({error_code: 1050}, 'latest') !== 'timeouts') {
                    throw new Error('Unexpected outcome classification')
                  }
                  return {token:'never-export', writer:'never-export', origin:0, paths:{detail:'/a', latest:'/b'}}
                }
            """)
            streams = dict(detail=dict(rate=2, offset=0, marker="Trial/1"),
                           latest=dict(rate=1, offset=100, marker="Trial/2"),
                           createGroup=dict(rate=2, offset=185, marker="Trial/3"))
            raw = run_k6(cid, dict(seconds=2, vus=2, streams=streams), "probe")
            self.assertNotIn("never-export", raw)
            self.check_metrics(json.loads(raw), streams, 2)

            # The same pinned binary must split native counters and trends even
            # when the rate changes and two adjacent windows have the same rate.
            steps = [1, 2, 3, 3, 1]
            for stream in streams.values():
                stream["markers"] = ["Trial/" + str(i) for i in range(len(steps))]
            raw = run_k6(cid, dict(seconds=1, steps=steps, vus=2, streams=streams), "probe")
            self.assertNotIn("never-export", raw)
            series = json.loads(raw)
            self.assertEqual(len(series["windows"]), len(steps))
            for factor, metrics in zip(steps + [sum(steps)], series["windows"] + [series["totals"]]):
                self.check_metrics(metrics, streams, factor)

    def check_metrics(self, metrics, streams, factor):
        self.assertEqual(set(metrics), set(streams))
        for name, spec in streams.items():
            row = metrics[name]
            n = factor * spec["rate"]
            for key in ("iterations", "http_reqs", "failures"):
                self.assertEqual(row[key], n)
            for key in ("latency", "lag", "finish"):
                self.assertEqual(row[key]["count"], n)
            for key in ("dropped_iterations", "valid", "wrong", "timeouts"):
                self.assertEqual(row[key], 0)


def samples(seconds):
    result = {}
    for name, (rate, _) in mixed_reads.STREAMS.items():
        n = rate * seconds
        result[name] = dict(iterations=n, http_reqs=n, valid=n, dropped_iterations=0,
                            timeouts=0, wrong=0, failures=0, lag=dict(count=n, max=1),
                            finish=dict(count=n, max=seconds * 1000 - 10),
                            latency={"count": n, "p(50)": 2, "p(95)": 5, "p(99)": 10, "max": 20})
    return result


class MixedReportTest(unittest.TestCase):
    def test_fixed_profile_and_no_implicit_large_load(self):
        with redirect_stderr(io.StringIO()), patch("http_runner.application") as app:
            for args in (["--cleanup", "run"], ["--suite", "mixed", "--cleanup", "control"],
                         ["--suite", "mixed", "--writes", "--cleanup", "run", "--archive", "run"],
                         ["--suite", "mixed", "--writes", "--cleanup", "control", "--seconds", "19"],
                         ["--suite", "mixed", "--writes", "--cleanup", "run", "--scale", "10m"],
                         ["--archive", "run"], ["--suite", "mixed", "--archive", "control"],
                         ["--suite", "mixed", "--writes", "--archive", "run", "--scale", "1m"],
                         ["--writes"], ["--suite", "hot", "--writes"], ["--suite", "mail", "--writes"],
                         ["--suite", "mixed", "--writes", "--scale", "100m"], ["--seconds", "10"],
                         ["--suite", "mixed", "--scale", "10m"],
                         ["--suite", "mixed", "--clients", "8"], ["--suite", "mixed", "--transactions", "1"],
                         ["--suite", "mixed", "--case", "latest"], ["--suite", "mixed", "--seconds", "9"],
                         ["--suite", "mixed", "--seconds", "601"]):
                with self.subTest(args=args), self.assertRaises(SystemExit):
                    http_runner.main(args)
            app.assert_not_called()

    def test_writes_preserve_all_read_rates_and_require_reconciliation_even_in_warmup(self):
        profile = mixed_reads.profile(50, writes=True)
        streams = profile["streams"].copy()
        self.assertEqual(streams.pop("createGroup"), dict(rate=2, offset_ms=185))
        self.assertEqual(streams, mixed_reads.profile(50)["streams"])
        report = dict(profile=profile, results=[], environment=dict(k6={}))
        config = dict(writerPassword="not-in-report")

        def respond(cid, args, script):
            raw = samples(args["seconds"])
            raw["createGroup"] = raw["hot"].copy()
            return json.dumps(raw) + "\nprivate-receipt"

        def verify(pg, marker, lines, n, total):
            self.assertEqual(lines, ["private-receipt"])
            self.assertEqual(marker, {10: 8, 110: 16, 210: 24}[total])
            if total == 210:
                raise RuntimeError("Failed reconciliation")
            return dict(committed=n, audited=n, access_audited=n)

        with tempfile.TemporaryDirectory() as tmp, patch("mixed_reads.audit", return_value=1), \
                patch("mixed_reads.window"), patch("mixed_reads.check_generator"), \
                patch("mixed_reads.run_k6", side_effect=respond), patch("mixed_reads.reconcile", side_effect=verify):
            path = Path(tmp) / "result.json"
            with self.assertRaisesRegex(RuntimeError, "Failed reconciliation"):
                mixed_reads.collect(dict(k6="load", postgres="pg"), config, report, path)
            self.assertNotIn("not-in-report", path.read_text())
            self.assertNotIn("private-receipt", path.read_text())
        self.assertEqual(report["warmup"]["cases"]["createGroup"]["committed"], 10)
        row = report["results"][0]["cases"]["createGroup"]
        self.assertEqual(row["access_audited"], 100)
        self.assertEqual(row["p95_ms"], 5)
        self.assertIsNone(row["p99_ms"])
        self.assertEqual(len(report["results"]), 2)
        with self.assertRaises(ValueError):
            mixed_reads.measurements(samples(50), 50, {k: v["rate"] for k, v in profile["streams"].items()})

    def test_common_denominator_includes_drain_and_floors_apply_per_case(self):
        for seconds in (10, 50, 200, 500):
            raw = samples(seconds)
            result = mixed_reads.measurements(raw, seconds)
            self.assertEqual(result["elapsed_ms"], seconds * 1000)
            self.assertEqual(sum(c["valid"] for c in result["cases"].values()), 20 * seconds)
            for case in result["cases"].values():
                self.assertTrue(case["accounted"])
                self.assertEqual(case["planned_per_second"], case["successful_per_second"])
                self.assertEqual(case["p95_ms"], 5 if case["valid"] >= 100 else None)
                self.assertEqual(case["p99_ms"], 10 if case["valid"] >= 1000 else None)
        raw["latest"]["finish"]["max"] = 501000
        slow = mixed_reads.measurements(raw, 500)
        self.assertEqual(slow["cases"]["detail"]["requests_per_second"], 2000 / 501)

    def test_reject_incomplete_untrusted_or_inconsistent_streams(self):
        for change in (dict(valid=999, wrong=1), dict(timeouts=1), dict(failures=1), dict(iterations=999),
                       dict(http_reqs=1001), dict(dropped_iterations=1), dict(lag=dict(max=2, count=999))):
            raw = samples(500)
            raw["hot"].update(change)
            report = mixed_reads.measurements(raw, 500)["cases"]["hot"]
            self.assertFalse(report["accounted"])
            self.assertIsNone(report["p99_ms"])
        for change in (dict(iterations=True), dict(wrong=-1), dict(lag=dict(count=1000, max=float("nan")))):
            raw = samples(500)
            raw["hot"].update(change)
            with self.assertRaises(ValueError):
                mixed_reads.measurements(raw, 500)
        del raw["hot"]
        with self.assertRaises(ValueError):
            mixed_reads.measurements(raw, 500)

    def test_generator_saturation_and_missing_telemetry_fail_closed(self):
        limits = dict(cpus=1, memory_bytes=1000)
        trial = mixed_reads.measurements(samples(10), 10)
        good = dict(usage_usec=500_000, throttled_usec=0, lifetime_memory_peak_bytes=500)
        mixed_reads.check_generator(dict(trial, cgroup=dict(k6=good)), limits)
        for counters in ({}, dict(good, throttled_usec=1), dict(good, usage_usec=9_000_000),
                         dict(good, lifetime_memory_peak_bytes=900)):
            with self.assertRaises(RuntimeError):
                mixed_reads.check_generator(dict(trial, cgroup=dict(k6=counters)), limits)
        trial["cases"]["hot"]["max_start_lag_ms"] = 100
        with self.assertRaises(RuntimeError):
            mixed_reads.check_generator(dict(trial, cgroup=dict(k6=good)), limits)

    def test_warmup_and_rounds_use_distinct_markers_and_audit_failure_stops_run(self):
        config = dict(password="never-export")
        report = dict(profile=mixed_reads.profile(10), results=[], environment=dict(k6={}))
        checked = []

        def respond(cid, args, script):
            self.assertEqual(script, "mixed")
            for name, stream in args["streams"].items():
                self.assertNotIn(stream["marker"], checked)
                checked.append(stream["marker"])
            return json.dumps(samples(args["seconds"]))

        def verify(pg, marker, n):
            self.assertIn(f"Trial/{marker}", checked)
            if marker == 15:
                raise RuntimeError("Audit mismatch")
            return n

        with tempfile.TemporaryDirectory() as tmp, patch("mixed_reads.audit", side_effect=verify), \
                patch("mixed_reads.window"), patch("mixed_reads.check_generator"), \
                patch("mixed_reads.run_k6", side_effect=respond):
            path = Path(tmp) / "result.json"
            with self.assertRaisesRegex(RuntimeError, "Audit mismatch"):
                mixed_reads.collect(dict(k6="load", postgres="pg"), config, report, path)
            self.assertNotIn("never-export", path.read_text())
        self.assertEqual(len(checked), len(set(checked)))
        self.assertEqual(report["warmup"]["cases"]["latest"]["audited"], 25)
        self.assertEqual(report["results"][0]["cases"]["latest"]["audited"], 50)
        self.assertEqual(len(report["results"]), 2)
