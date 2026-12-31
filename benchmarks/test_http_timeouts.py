"""Log timeout coverage without a live application or a large dataset."""

import io
import json
import subprocess
import sys
import tempfile
import unittest
from contextlib import ExitStack, nullcontext, redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

import http_runner
from benchmark import HERE
from database import docker
from http_stack import K6
from http_baseline import diagnose, review
from k6_runner import audit
from test_http_baseline import REVISION, fixture


def metrics(done, **changes):
    raw = dict(started=done, iterations=done, errors=0, dropped=0, elapsed=2000, duration_ms=2100,
               latency={"count": done, "p(50)": 10, "p(95)": 50, "p(99)": 90, "max": 200})
    return dict(raw, **changes)


TIMEOUT = metrics(185, started=193, dropped=807, duration_ms=900001, elapsed=895000, token="never-publish")


class TimeoutTest(unittest.TestCase):
    def simulate(self, overrides, *, enabled=True, failure="IncompleteSuite", drain_error=False):
        # Exercise the real CLI, k6 summary parser, traversal, snapshots and finalization.
        base = fixture()
        events = []
        audits = []

        def run(cid, config, script):
            if script == "preflight":
                return "preflight-ok"
            marker = config["marker"]
            events.append((config["name"], marker))
            return json.dumps(overrides.get(marker, metrics(config["clients"] * config["transactions"])))

        def verify(pg, sequence, expected, *, drain=False):
            audits.append((sequence, expected, drain))
            if drain_error and drain:
                raise RuntimeError("Missing audit")
            return expected

        with ExitStack() as stack:
            root = Path(stack.enter_context(tempfile.TemporaryDirectory()))
            stack.enter_context(redirect_stdout(io.StringIO()))
            app = stack.enter_context(patch("http_runner.application"))
            app.return_value.__enter__.return_value = (dict(postgres="pg", k6="load"), base["dataset"], "never-publish")
            for name, value in dict(REPORTS=root, provenance=lambda: base["runner"],
                                    environment=lambda _: base["environment"], expectations=lambda *_: {},
                                    install=lambda _: None, read=lambda *_: "org", audit=verify,
                                    window=lambda *a, **kw: nullcontext()).items():
                stack.enter_context(patch.object(http_runner, name, value))
            stack.enter_context(patch("k6_runner.run_k6", side_effect=run))
            args = ["--observe", "--index-build", "after", "--clients", "8", "--transactions", "125"]
            if enabled:
                args.append("--continue-on-timeout")
            if failure:
                with self.assertRaises((ValueError, RuntimeError)) as error:
                    http_runner.main(args)
                self.assertEqual(type(error.exception).__name__, failure)
            else:
                http_runner.main(args)
            app.return_value.__exit__.assert_called_once()
            path, = root.glob("*")
            self.assertNotIn("never-publish", path.read_text())
            report = json.loads(path.read_text())
            if failure:
                self.assertFalse(report["complete"])
                self.assertNotIn("latency_budget", report)
                self.assertEqual(report["failure"]["kind"], failure)
                with self.assertRaises(ValueError):
                    review(report, REVISION, "10k")
            return report, events, audits

    def test_multiple_limits_skip_only_that_case_and_preserve_later_audits(self):
        report, events, audits = self.simulate({"Trial/19": TIMEOUT, "Trial/23": TIMEOUT})
        self.assertEqual([name for name, m in events if m == "Warmup/1"], report["cases"])
        self.assertEqual([m for _, m in events if m != "Warmup/1"],
                         [f"Trial/{n}" for n in range(1, 40) if n not in (20, 21, 24)])
        self.assertEqual(audits[18:22], [(19, 193, True), (22, 1000, False), (23, 193, True), (25, 1000, False)])
        output = diagnose(report, REVISION, "10k")
        for text in ("34/39", "2 timed out", "3 skipped", "185/1,000", "807 dropped", "8 interrupted",
                     "| none | 1 |", "| last | 3 |", "Not a valid baseline"):
            self.assertIn(text, output)
        self.assertNotIn("| rare |", output)
        self.assertEqual(output.count("| within |"), 34)

    def test_cli_only_prints_timeout_evidence_on_explicit_diagnosis_and_exits_nonzero(self):
        report, _, _ = self.simulate({"Trial/39": TIMEOUT})
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.json"
            path.write_text(json.dumps(dict(report, token="never-publish")))
            args = [sys.executable, str(HERE / "http_baseline.py"), str(path), "--suite", "logs",
                    "--scale", "10k", "--revision", REVISION]
            strict = subprocess.run(args, capture_output=True, text=True)
            self.assertEqual((strict.returncode, strict.stdout), (2, ""))
            diagnostic = subprocess.run([*args, "--diagnose-interruption"], capture_output=True, text=True)
            self.assertEqual(diagnostic.returncode, 1)
            self.assertIn("38/39", diagnostic.stdout)
            self.assertNotIn("never-publish", diagnostic.stdout)

    def test_native_k6_accounts_for_interrupted_iterations_without_exporting_setup(self):
        # Use the actual trial script, a short deadline and no network or HTTP server.
        script = (HERE / "k6/trial.ts").read_text()
        self.assertIn("maxDuration: '15m'", script)
        script = script.replace("maxDuration: '15m'", "maxDuration: '1s'")
        command = """
            cd /tmp
            cat >api.ts <<'EOF'
            import { sleep } from 'k6'
            export const input = { clients: 2, transactions: 25 }
            export function login() { return 'never-publish' }
            export function target() { return 'ignored' }
            export function request() { sleep(.3); return { timings: { duration: 300 } } }
            export function validate() {}
EOF
            cat >trial.ts
            k6 run -q --no-usage-report --address '' /tmp/trial.ts
        """
        raw = docker("run", "--rm", "-i", "--network", "none", "--cpus", "1", "--memory", "256m",
                     "--entrypoint", "sh", K6, "-ec", command, sql=script)
        self.assertNotIn("never-publish", raw)
        data = json.loads(raw)
        self.assertGreaterEqual(data["duration_ms"], 1000)
        self.assertEqual(data["errors"], 0)
        self.assertEqual(data["started"] + data["dropped"], 50)
        self.assertGreater(data["dropped"], 0)
        self.assertEqual(data["iterations"], data["latency"]["count"])
        self.assertIn(data["started"] - data["iterations"], range(3))

    def test_default_warmup_drain_and_later_errors_stop_immediately(self):
        _, events, _ = self.simulate({"Trial/1": TIMEOUT}, enabled=False, failure="InvalidTrial")
        self.assertEqual(len(events), 2)
        _, events, _ = self.simulate({"Warmup/1": metrics(1, started=8, duration_ms=900000)}, failure="InvalidTrial")
        self.assertEqual(len(events), 1)
        _, events, _ = self.simulate({"Trial/1": TIMEOUT}, drain_error=True, failure="RuntimeError")
        self.assertEqual(len(events), 2)
        report, events, _ = self.simulate({"Trial/1": TIMEOUT, "Trial/4": metrics(1000, errors=1)},
                                          failure="InvalidTrial")
        self.assertEqual(events[-1], ("latest", "Trial/4"))
        with self.assertRaises(ValueError):
            diagnose(report, REVISION, "10k")

    def test_clean_run_still_requires_all_rounds(self):
        report, _, audits = self.simulate({}, failure=None)
        self.assertEqual(len(audits), 39)
        self.assertEqual(len(review(report, REVISION, "10k")), 13)

    def test_not_every_shortfall_is_a_duration_limit(self):
        for change in (dict(duration_ms=899999), dict(duration_ms=None), dict(duration_ms=float("inf")),
                       dict(errors=1), dict(errors=False), dict(dropped=806), dict(started=194, dropped=806),
                       dict(started=184, dropped=816), dict(elapsed=0), dict(elapsed=910000),
                       dict(latency={"count": 184})):
            with self.subTest(change=change):
                _, events, _ = self.simulate({"Trial/1": dict(TIMEOUT, **change)}, failure="InvalidTrial")
                self.assertEqual(len(events), 2)

    def test_reject_forged_skips_timeouts_or_later_measurements(self):
        report, _, _ = self.simulate({"Trial/3": TIMEOUT, "Trial/4": TIMEOUT})
        rows = report["results"]
        self.assertIn("35/39", diagnose(report, REVISION, "10k"))
        for index, update in ((0, dict(skipped=True)), (2, dict(samples=1000)), (3, dict(drained=192)),
                              (4, dict(skipped=False)), (5, dict(round=1)), (6, dict(audited=999)),
                              (3, dict(timeout=dict(rows[3]["timeout"], duration_ms=899999)))):
            bad = rows.copy()
            bad[index] = dict(bad[index], **update)
            with self.subTest(update=update), self.assertRaises(ValueError):
                diagnose(dict(report, results=bad), REVISION, "10k")
        for bad in (rows[:-1], rows + rows[-1:], fixture()["results"]):
            with self.assertRaises(ValueError):
                diagnose(dict(report, results=bad), REVISION, "10k")

    def test_other_suites_cannot_continue(self):
        for suite in ("hot", "mixed", "mail"):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                http_runner.main(["--suite", suite, "--continue-on-timeout"])
            self.assertEqual(error.exception.code, 2)

    def test_drain_waits_only_for_outstanding_valid_traces(self):
        with patch("k6_runner.time.sleep"), patch("k6_runner.read", side_effect=["185|185|185", "193|193|193"]):
            self.assertEqual(audit("pg", 1, 193, drain=True), 193)
        for counts in ("193|193|192", "185|184|185", "194|194|194", "185|185|185"):
            with patch("k6_runner.read", return_value=counts), patch("k6_runner.time.monotonic", side_effect=[0, 151]), \
                    self.assertRaises(RuntimeError):
                audit("pg", 1, 193, drain=True)
