"""Exercise offline baseline review without a running application or a large fixture."""

import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from benchmark import HERE, parameters
from hot_reads import PATHS
from http_baseline import CHECKS, FIXTURES, LIMITS, diagnose, markdown, review
from http_budget import compare
from http_cases import pages

REVISION = "a" * 40


def fixture(suite="logs", scale="10k"):
    params = parameters(scale)
    cases = list(PATHS if suite == "hot" else pages(params["rows"]))
    dataset = dict(parameters=params, api=dict(rows=params["rows"]), checks=dict.fromkeys(CHECKS, True),
                   language="en", index_build="after", dataset_sha256=FIXTURES[scale])
    environment = {k: dict(cpus=cpu, memory_bytes=mib * 2**20) for k, (cpu, mib) in LIMITS.items()}
    results = [dict(case=name, round=n, samples=1000, audited=1000, errors=0, dropped=0,
                    p50_ms=10, p95_ms=50, p99_ms=90, max_ms=200, elapsed_ms=2000, requests_per_second=500)
               for name in cases for n in (1, 2, 3)]
    report = dict(suite=suite, complete=True, preflight=True, language="en", scale=scale, index_build="after",
                  observe=True, runner=dict(commit=REVISION, inputs_dirty=False), dataset=dataset, clients=8,
                  transactions_per_client=125, warmup_per_client=1, rounds=3, cases=cases, results=results,
                  environment=environment)
    return dict(report, latency_budget=compare(report))


class BaselineTest(unittest.TestCase):
    def test_cli_rejects_wrong_suite_and_formats_only_reviewed_fields(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.json"
            path.write_text(json.dumps(dict(fixture("hot"), token="never-publish")))
            command = [sys.executable, str(HERE / "http_baseline.py"), str(path),
                       "--scale", "10k", "--revision", REVISION, "--suite"]
            wrong = subprocess.run([*command, "logs"], capture_output=True, text=True)
            self.assertEqual(wrong.returncode, 2)
            self.assertEqual(wrong.stdout, "")
            output = subprocess.check_output([*command, "hot"], text=True)
            self.assertIn("15,000 audited requests", output)
            self.assertNotIn("never-publish", output)

    def test_complete_suites_keep_all_rounds_and_require_large_only_jump(self):
        for suite, scale, count in (("hot", "10k", 5), ("logs", "10k", 13),
                                    ("logs", "10m", 14), ("logs", "100m", 14)):
            report = fixture(suite, scale)
            output = markdown(report, REVISION, scale)
            self.assertEqual(output.count("| within |"), count * 3)
            self.assertEqual("offset800k" in output, scale != "10k")
            self.assertIn("No capacity verdict", output)

    def test_tail_miss_is_evidence_not_a_broken_run(self):
        report = fixture("hot")
        report["results"][1].update(p99_ms=200.001, max_ms=201, token="never-publish")
        with self.assertRaises(ValueError):
            review(report, REVISION, "10k")
        report["latency_budget"] = compare(report)
        output = markdown(report, REVISION, "10k")
        self.assertEqual(output.count("| exceeded |"), 1)
        self.assertNotIn("never-publish", output)

    def test_reject_partial_or_incompatible_runs_even_with_valid_subset_budget(self):
        report = fixture("logs", "10m")
        subset = dict(report, cases=report["cases"][:-1], results=report["results"][:-3])
        subset["latency_budget"] = compare(subset)
        for bad in (subset, dict(report, complete=False), dict(report, preflight=False),
                    dict(report, runner=dict(commit=REVISION, inputs_dirty=True)),
                    dict(report, dataset=dict(report["dataset"], checks=dict(row_count=False))),
                    dict(report, dataset=dict(report["dataset"], checks=dict(row_count=True))),
                    dict(report, dataset=dict(report["dataset"], dataset_sha256=FIXTURES["10k"])),
                    dict(report, environment=dict(report["environment"], admin=dict(cpus=1, memory_bytes=768 * 2**20))),
                    dict(report, observe=False), dict(report, index_build="during"),
                    dict(report, suite="mixed"), dict(report, suite="hot"),
                    dict(report, results=report["results"] + report["results"][:1])):
            with self.assertRaises(ValueError):
                review(bad, REVISION, "10m")
        with self.assertRaises(ValueError):
            review(report, "b" * 40, "10m")
        with self.assertRaises(ValueError):
            review(report, REVISION, "100m")

    def test_reject_inconsistent_measurements(self):
        for change in (dict(round=1), dict(samples=999), dict(audited=999), dict(errors=1), dict(dropped=1),
                       dict(p99_ms=float("nan")), dict(max_ms=float("inf")), dict(requests_per_second=501)):
            report = fixture()
            report["results"][1].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                review(report, REVISION, "10k")


def interrupted():
    report = fixture("logs", "10m")
    report.pop("latency_budget")
    report["results"][3].update(p95_ms=300.001, p99_ms=400, max_ms=500)
    counts = dict(expected=1000, iterations=185, errors=0, dropped=807)
    return dict(report, complete=False, results=report["results"][:18] + [dict(case="rare", round=1)],
                failure=dict(kind="InvalidTrial", counts=counts))


class InterruptionTest(unittest.TestCase):
    def test_diagnostic_cli_never_returns_success_or_prints_unreviewed_fields(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "report.json"
            path.write_text(json.dumps(dict(interrupted(), secret="never-publish")))
            command = [sys.executable, str(HERE / "http_baseline.py"), str(path),
                       "--scale", "10m", "--revision", REVISION, "--suite", "logs"]
            strict = subprocess.run(command, capture_output=True, text=True)
            self.assertEqual((strict.returncode, strict.stdout), (2, ""))
            diagnostic = subprocess.run([*command, "--diagnose-interruption"], capture_output=True, text=True)
            self.assertEqual(diagnostic.returncode, 1)
            for text in ("INCOMPLETE", "18/42", "23 rounds not started", "185/1,000", "807 dropped",
                         "8 unaccounted", "Not a valid baseline"):
                self.assertIn(text, diagnostic.stdout)
            self.assertEqual(diagnostic.stdout.count("| exceeded |"), 1)
            self.assertEqual(diagnostic.stdout.count("| within |"), 17)
            self.assertNotIn("| rare |", diagnostic.stdout)
            self.assertNotIn("never-publish", diagnostic.stdout)

    def test_diagnostics_require_a_verified_prefix_and_an_unfinished_next_round(self):
        report = interrupted()
        rows = report["results"]
        for bad in (fixture(), dict(report, preflight=False), dict(report, latency_budget={}),
                    dict(report, runner=dict(commit=REVISION, inputs_dirty=True)),
                    dict(report, cases=report["cases"][:-1]), dict(report, results=[]),
                    dict(report, results=rows[1:]), dict(report, results=rows[:-1]),
                    dict(report, results=[dict(rows[0], audited=999), *rows[1:]]),
                    dict(report, results=[*rows[:-1], dict(case="rare", round=2)]),
                    dict(report, failure=dict(kind="KeyboardInterrupt"))):
            with self.assertRaises(ValueError):
                diagnose(bad, REVISION, "10m")

    def test_diagnostics_reject_inconsistent_failure_counts(self):
        for change in (dict(expected=8), dict(errors=-1), dict(errors=186), dict(iterations=True),
                       dict(dropped=816), dict(iterations=1000, dropped=0)):
            report = interrupted()
            report["failure"]["counts"].update(change)
            with self.subTest(change=change), self.assertRaises(ValueError):
                diagnose(report, REVISION, "10m")
