"""Small HTTP runner regressions, including native k6 validation without a live target."""

import io
import json
import secrets
import subprocess
import tempfile
import unittest
from contextlib import ExitStack, redirect_stderr
from pathlib import Path
from unittest.mock import patch

import hot_reads
import http_runner
import mail_records
from benchmark import dataset, parameters
from database import cluster, docker, execute
from http_budget import LIMITS_MS, compare
from http_cases import expectations, pages
from http_stack import K6, provision, service
from k6_runner import InvalidTrial, audit, install, summary


class HttpTest(unittest.TestCase):
    def test_no_arbitrary_targets_large_loads_or_inapplicable_cases(self):
        for args in (["--suite", "mail", "--case", "cursor"], ["--case", "mailNext"],
                     ["--url", "http://localhost"], ["--scale", "1m"], ["--scale", "100m", "--confirm-large", "10m"],
                     ["--case", "offset800k"], ["--case", "organization"], ["--case", "denied"],
                     ["--clients", "64"], ["--transactions", "0"], ["--transactions", "1001"]):
            with self.subTest(args=args), redirect_stderr(io.StringIO()), patch("http_runner.application") as app:
                with self.assertRaises(SystemExit) as error:
                    http_runner.main(args)
                self.assertEqual(error.exception.code, 2)
                app.assert_not_called()
        self.assertEqual(pages(100_000_000)["offset800k"], 40001)
        self.assertEqual(pages(100_000_000)["last"], 5_000_000)

    def test_http_loader_refuses_offline_fixtures_and_oracle_checks_tied_pages(self):
        with cluster() as (_, cid):
            params = parameters("10k")
            execute(cid, dataset("en", params))
            with self.assertRaises(subprocess.CalledProcessError):
                provision(cid, params, "en", "after")
            cases = expectations(cid, 10_000, pages(10_000))
            ids = [row["id"] for name in ("latest", "cursor") for row in cases[name]["records"]]
            self.assertEqual(len(set(ids)), 40)
            self.assertEqual(ids[19], cases["detail"]["path"])
            self.assertEqual(cases["hot"]["total"], 2000)
            self.assertEqual(cases["rare"]["total"], 10)
            self.assertEqual(cases["none"]["records"], [])
            self.assertEqual(cases["textMiss"]["records"], [])
            self.assertEqual(cases["textMatch"]["total"], 10_000)
            self.assertEqual(cases["half"]["current"], 251)
            self.assertEqual(cases["p90"]["current"], 451)
            self.assertEqual(cases["last"]["current"], 500)

    def test_message_oracle_counts_retries_and_recipients_once(self):
        with cluster() as (_, cid):
            execute(cid, dataset("zh", parameters("10k")))
            cases = mail_records.expectations(cid, 1000, mail_records.CASES)
            self.assertEqual(cases["mailSender"]["total"], 142)
            self.assertEqual(cases["mailEmpty"]["records"], [])
            self.assertEqual(cases["mailLast"]["page"], 50)
            first = cases["mailFirst"]["records"][0]
            self.assertEqual(first["attemptCount"], 2)
            self.assertEqual([t["role"] for t in first["targets"]], ["TO", "CC"])
            for name in ("mailContinue", "mailNext"):
                after = cases[name]
                prior = cases[after["previous"]]
                self.assertEqual(prior["page"] + 1, after["page"])
                self.assertEqual(len({row["id"] for row in prior["records"] + after["records"]}), 40)
            self.assertEqual(set(mail_records.expectations(cid, 1000, ["mailContinue"])),
                             {"mail90", "mailContinue"})

    def test_reject_incomplete_or_invalid_metrics_and_hold_back_small_tails(self):
        for n in (1, 99, 100, 999, 1000):
            times = {"count": n, "p(50)": 1, "p(95)": 2, "p(99)": 3, "max": 4}
            raw = dict(started=n, iterations=n, dropped=0, errors=0, elapsed=2000, latency=times)
            stats = summary(raw, n)
            self.assertEqual(stats["requests_per_second"], n / 2)
            self.assertEqual(stats["p95_ms"], 2 if n >= 100 else None)
            self.assertEqual(stats["p99_ms"], 3 if n >= 1000 else None)
            for mutation in (dict(started=None), dict(iterations=n-1), dict(dropped=1), dict(errors=1),
                             dict(latency=dict(times, count=n+1)), dict(elapsed=0),
                             dict(latency=dict(times, max=float("nan")))):
                with self.assertRaises(ValueError):
                    summary(dict(raw, **mutation), n)

    def test_budget_covers_all_cases_and_checks_both_tails_per_round(self):
        self.assertEqual(set(LIMITS_MS), set(hot_reads.PATHS) | set(pages(100_000_000)))
        for name, (p95, p99) in LIMITS_MS.items():
            trials = [dict(case=name, round=i, samples=1000, p95_ms=p95, p99_ms=p99) for i in (1, 2, 3)]
            trials[1]["p95_ms"] += .01
            trials[2]["p99_ms"] += .01
            report = dict(clients=8, rounds=3, runner=dict(inputs_dirty=False), cases=[name], results=trials)
            self.assertEqual(compare(report)["cases"][name]["comparisons"], ["within", "exceeded", "exceeded"])
            for change in (dict(clients=1), dict(clients=32), dict(runner=dict(inputs_dirty=True)),
                           dict(results=[dict(t, samples=999, p99_ms=None) for t in trials])):
                self.assertEqual(compare(dict(report, **change))["cases"][name]["comparisons"], ["insufficient"] * 3)
            with self.assertRaises(ValueError):
                compare(dict(report, results=trials[:2]))

    def test_audit_requires_unique_traces_and_correct_actor(self):
        for counts in ("7|7|7", "8|7|8", "8|8|7", "9|9|9"):
            with patch("k6_runner.read", return_value=counts), self.assertRaises(RuntimeError):
                audit("pg", 1, 8)

    def test_report_survives_failure_without_raw_input_or_secrets(self):
        with tempfile.TemporaryDirectory() as directory, patch("http_runner.REPORTS", Path(directory)), \
                patch("http_runner.application") as app, patch("http_runner.environment", return_value={}), \
                patch("http_runner.collect") as collect:
            app.return_value.__enter__.return_value = ({}, {}, "never-include")
            collect.side_effect = InvalidTrial(dict(errors=1, iterations=2, dropped=0, token="never-include"), 2)
            with self.assertRaises(InvalidTrial):
                http_runner.main(["--case", "latest", "--transactions", "2"])
            path, = Path(directory).glob("*")
            self.assertNotIn("never-include", path.read_text())
            report = json.loads(path.read_text())
            self.assertFalse(report["complete"])
            self.assertEqual(report["failure"]["counts"]["errors"], 1)

    def test_k6_rejects_wrong_order_totals_codes_and_cursor_and_removes_resources(self):
        name = "freesia-http-" + secrets.token_hex(6)
        with ExitStack() as stack:
            network = docker("network", "create", "--internal", name)
            stack.callback(docker, "network", "rm", network)
            cid = service(stack, name, "k6", K6, 1, "256m", "exec sleep infinity")
            self.assertEqual(docker("network", "inspect", "-f", "{{.Internal}}", network), "true")
            self.assertFalse(docker("port", cid))
            install(cid)
            data = dict(current=1, size=20, total=21, nextCursor="next",
                        records=[dict(id=str(i), result=1, httpStatus=200, businessCode=200) for i in range(20)])
            docker("exec", "-i", cid, "sh", "-ec", "cat >/tmp/input.json",
                   sql=json.dumps(dict(cases=dict(latest=data))))
            script = """
                import { validate, input } from './api.ts'
                import { validateMail } from './mail.ts'
                import { handleSummary as summarize } from './trial.ts'
                export default function () {
                  const page = input.cases.latest
                  const res = { status: 200, code: 200, msg: 'OK', data: page }
                  function check({status, ...body}) {
                    return validate({status, body: JSON.stringify(body)}, 'latest')
                  }
                  if (check(res) !== 'next') return
                  for (const bad of [{status: 403}, {code: 400}, {data: {...page, total: 20}},
                        {data: {...page, nextCursor: null}}, {data: {...page, records: [...page.records].reverse()}},
                        {data: {...page, records: page.records.slice(1)}}]) {
                    try { check({...res, ...bad}); return } catch {}
                  }
                  const row = {id:'one', accountId:'s', accountName:'sender', attemptCount:2,
                    purpose:'LOGIN_CODE', result:'SMTP_ACCEPTED',
                    targets:[{code:'A', role:'TO', address:'a*****b@example.invalid', result:'SMTP_ACCEPTED'}]}
                  const mail = {page:1, size:20, pages:1, total:1, records:[row]}
                  validateMail(mail, mail)
                  for (const bad of [{nextCursor:'extra'}, {total:2}, {records:[{...row, targets:[]}]},
                        {records:[{...row, accountId:'other'}]}, {records:[{...row, attemptCount:1}]},
                        {records:[{...row, targets:[{...row.targets[0], address:'unmasked@example.invalid'}]}]}]) {
                    try { validateMail({...mail, ...bad}, mail); return } catch {}
                  }
                  if (summarize({metrics: {}, setup_data: 'not-for-export'}).stdout.includes('not-for-export')) return
                  console.log('verified')
                }
            """
            result = docker("exec", "-i", cid, "sh", "-ec", """
                cat >/tmp/check.ts
                k6 run -q --no-usage-report --summary-mode=disabled --log-format raw --log-output=stdout /tmp/check.ts
            """, sql=script)
            self.assertEqual(result, "verified")
        self.assertNotIn(cid, docker("ps", "-aq", "--no-trunc").splitlines())
        self.assertNotIn(network, docker("network", "ls", "-q", "--no-trunc").splitlines())
