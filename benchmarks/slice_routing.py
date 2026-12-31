"""Review saved slice-summaries JSON offline. Never execute a query or choose a live plan."""

import re
from collections import defaultdict
from typing import NamedTuple

from log_plans import prepare
from plan_visits import visits
from slice_queries import END, queries
from slice_summaries import PROFILES, filters_for, matrix


class Request(NamedTuple):
    filters: tuple
    stop: str


class Outcome(NamedTuple):
    control: bool
    passed: bool
    increased: bool
    modes: tuple


def check_arm(session, cases, sql, totals):
    samples = session["samples"]
    if session["threshold"] != 5 or session["driver"] != "42.7.15" or len(samples) != len(cases):
        raise ValueError("Unexpected JDBC history")
    name, custom, generic = "-", 0, 0
    for call, (case, sample) in enumerate(zip(cases, samples), 1):
        if call < 5:
            mode = "unnamed"
        else:
            if call == 5:
                name = sample["name"]
            if not name or name == "-":
                raise ValueError("Missing prepared statement")
            mode = "custom" if sample["custom"] > custom else "generic"
            custom += int(mode == "custom")
            generic += int(mode == "generic")
        expected = call, case, name, mode, custom, generic
        if tuple(sample[k] for k in ("call", "case", "name", "mode", "custom", "generic")) != expected:
            raise ValueError("Inconsistent sample or plan counters")
        root = sample["explain"]["Plan"]
        if (sample["explain"]["Query Text"] != sql or root["Actual Loops"] != 1
                or root["Actual Rows"] != max(1, min(21, totals[case]))):
            raise ValueError("Unexpected SQL or result size")
        counters = [root[k] for k in ("Shared Hit Blocks", "Shared Read Blocks")]
        if (any(type(n) is not int or n < 0 for n in counters)
                or visits(root) <= 0 or visits(root) != sample["visits"]):
            raise ValueError("Inconsistent shared block counters")
        if root["Temp Read Blocks"] or root["Temp Written Blocks"]:
            raise ValueError("Read spill: stop the routing review")
    return samples


def history(trial, cases, size, references):
    stop, shape = trial["stop"], trial["shape"]
    filters = {c: filters_for(shape, c) for c in set(cases)}
    totals, fingerprints = trial["totals"], trial["fingerprints"]
    if (trial["filters"] != filters or totals.keys() != filters.keys()
            or fingerprints.keys() != filters.keys() or len(trial["pairs"]) != len(cases)):
        raise ValueError("Unexpected filters or incomplete history")
    for case, params in filters.items():
        total, page = totals[case], fingerprints[case]
        if (type(total) is not int or not 0 <= total <= size
                or len(page.split(",")) != max(1, min(21, total))
                or not all(re.fullmatch("[a-f0-9]{64}", row) for row in page.split(","))):
            raise ValueError("Invalid reference page")
        key = tuple(sorted(params.items()))
        if references.setdefault(key, (total, page)) != (total, page):
            raise ValueError("Reference changed across histories or coverage")

    # The collector requires one statement per arm, including on alternating calls.
    raw, trial_sql, binds = queries(filters[cases[0]], stop)
    arms = []
    for arm, sql in (("v1", raw), ("candidate", trial_sql)):
        prepared = prepare(sql, binds)[0].split(" AS ", 1)[1]
        arms.append(check_arm(trial[arm], cases, " ".join(prepared.split()), totals))
    for a, b, pair in zip(*arms, trial["pairs"]):
        case = a["case"]
        control = stop is None or case in ("success", "all")
        before, after = a["visits"], b["visits"]
        passed = 100 * after <= (105 if control else 70) * before
        if (pair["case"] != case or pair["call"] != a["call"] or pair["spill"] is not False
                or pair["control"] is not control or pair["passed"] is not passed
                or pair["change_pct"] != 100 * (after - before) / before):
            raise ValueError("Inconsistent pair verdict")
        yield Request(tuple(sorted(filters[case].items())), stop), Outcome(
            control, passed, after > before, (a["mode"], b["mode"]))


def review(report):
    size = report["dataset"]["api"]["rows"]
    if (report["complete"] is not True or "failure" in report or "pending" in report
            or size not in (10_000, 100_000) or set(report["profiles"]) != set(PROFILES)):
        raise ValueError("Expected a complete slice-summaries report")
    groups = defaultdict(list)
    for profile, data in report["profiles"].items():
        pending = {(stop, shape, name): cases for stop, shape, name, cases in matrix(profile)}
        stops = {stop for stop, _, _ in pending if stop}
        if set(data["builds"]) != stops:
            raise ValueError("Missing or unexpected coverage")
        covered = [data["builds"][stop]["rows"] for stop in sorted(stops)]
        if (not all(type(n) is int and 0 < n <= size for n in covered)
                or covered != sorted(covered) or data["builds"][END]["rows"] != size):
            raise ValueError("Inconsistent coverage")
        references = {}
        for trial in data["trials"]:
            key = trial["stop"], trial["shape"], trial["history"]
            if trial["profile"] != profile or key not in pending:
                raise ValueError("Duplicate or unexpected history")
            for request, outcome in history(trial, pending.pop(key), size, references):
                groups[request].append(outcome)
        if pending:
            raise ValueError("Missing histories")
    if report["passed"] is not all(o.passed for group in groups.values() for o in group):
        raise ValueError("Inconsistent overall verdict")
    return groups
