"""Synthetic saved histories. No database or assumption about the winning plan."""

import unittest

from log_plans import prepare
from slice_queries import END, HALF, queries
from slice_routing import Request, render, review
from slice_summaries import PROFILES, filters_for, matrix, screen


def session(sql, binds, cases, cost):
    prepared = " ".join(prepare(sql, binds)[0].split(" AS ", 1)[1].split())
    samples = []
    for i, case in enumerate(cases, 1):
        hits = cost(i, case)
        plan = {"Shared Hit Blocks": hits, "Shared Read Blocks": 0, "Actual Loops": 1, "Actual Rows": 1,
                "Temp Read Blocks": 0, "Temp Written Blocks": 0}
        samples.append(dict(case=case, call=i, visits=hits, name="-" if i < 5 else "S_1",
                            custom=max(0, min(5, i - 4)), generic=max(0, i - 9),
                            mode="unnamed" if i < 5 else "custom" if i <= 9 else "generic",
                            explain={"Query Text": prepared, "Plan": plan}))
    return dict(samples=samples, threshold=5, driver="42.7.15")


def fixture():
    profiles = {}
    for profile in PROFILES:
        trials, builds = [], {}
        for stop, shape, name, cases in matrix(profile):
            if stop:
                builds[stop] = dict(rows=10_000 if stop == END else 100)
            filters = {c: filters_for(shape, c) for c in set(cases)}
            raw, candidate, binds = queries(filters[cases[0]], stop)
            fallback = raw == candidate

            def cost(i, case):
                if fallback:
                    return 100
                if case == "success":
                    return 105
                return 101 if shape == "triple" and stop == HALF and i <= 9 else 70

            a = session(raw, binds, cases, lambda i, case: 100)
            b = session(candidate, binds, cases, cost)
            trials.append(dict(stop=stop, profile=profile, shape=shape, history=name, filters=filters,
                               totals=dict.fromkeys(cases, 1), fingerprints=dict.fromkeys(cases, "a" * 64),
                               v1=a, candidate=b, pairs=screen(a["samples"], b["samples"], fallback)))
        profiles[profile] = dict(trials=trials, builds=builds)
    return dict(complete=True, passed=False, profiles=profiles, dataset={"api": {"rows": 10_000}})


class SliceRoutingTest(unittest.TestCase):
    def test_group_by_request_not_profile_or_history(self):
        groups = review(fixture())
        key = Request(tuple(sorted(filters_for("triple", "failure").items())), END)
        self.assertEqual(len(groups[key]), 155)
        mixed = groups[key._replace(stop=HALF)]
        self.assertEqual([o.passed for o in mixed], [False] * 9 + [True] * 7)
        self.assertEqual(mixed[9].modes, ("generic", "generic"))

    def test_reject_incomplete_duplicate_or_changed_report(self):
        report = fixture()
        for field, value in (("complete", False), ("failure", {}), ("pending", {}), ("passed", True)):
            with self.assertRaises(ValueError):
                review(dict(report, **{field: value}))
        data = report["profiles"]["original"]
        trials = data["trials"]
        for subset in (trials[:-1], trials[:-1] + trials[:1]):
            data["trials"] = subset
            with self.assertRaises(ValueError):
                review(report)
        data["trials"] = trials
        trials[1]["fingerprints"]["failure"] = "b" * 64
        with self.assertRaisesRegex(ValueError, "Reference changed"):
            review(report)

    def test_reject_mismatched_arms_and_reclassified_targets(self):
        report = fixture()
        trial = report["profiles"]["original"]["trials"][0]
        sample = trial["candidate"]["samples"][4]
        plan = sample["explain"]["Plan"]
        pair = trial["pairs"][4]
        for obj, field, value in (
                (trial["filters"]["failure"], "result", 1), (trial, "pairs", trial["pairs"][:-1]),
                (trial["v1"], "samples", []), (sample, "call", 6), (sample, "case", "success"),
                (sample, "custom", 2), (sample, "mode", "generic"), (sample, "visits", 69),
                (sample["explain"], "Query Text", "SELECT 1"), (plan, "Shared Read Blocks", -1),
                (plan, "Actual Rows", 0), (plan, "Temp Written Blocks", 1),
                (pair, "control", True), (pair, "passed", False), (pair, "spill", True)):
            with self.subTest(field=field):
                old = obj[field]
                obj[field] = value
                with self.assertRaises(ValueError):
                    review(report)
                obj[field] = old

    def test_no_hindsight_and_no_credit_for_fallback(self):
        result = render(fixture())
        self.assertIn("| V1 | 0/390 | 0 | 0 | 390 | 202/202 |", result)
        self.assertIn("| Any coverage | 381/390 | 9 | 9 | 0 | 202/202 |", result)
        self.assertIn("| Contained | 211/390 | 0 | 0 | 179 | 202/202 |", result)
        self.assertIn("| Whole days | 195/390 | 0 | 0 | 195 | 202/202 |", result)
        self.assertIn("generic/generic pass: 7", result)
        self.assertIn("without selecting a miss by request: 374", result)
        self.assertIn("wrong route decisions by request: 7", result)

    def test_below_threshold_is_not_always_a_regression(self):
        report = fixture()
        trial = report["profiles"]["original"]["trials"][0]
        sample = trial["candidate"]["samples"][0]
        sample["explain"]["Plan"]["Shared Hit Blocks"] = sample["visits"] = 71
        trial["pairs"][0].update(passed=False, change_pct=-29)
        result = render(report)
        self.assertIn("| Any coverage | 380/390 | 10 | 9 | 0 | 202/202 |", result)
        self.assertIn("wrong route decisions by request: 8", result)
