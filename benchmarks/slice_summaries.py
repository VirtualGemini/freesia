"""Screen exact static API log summaries on small disposable JDBC fixtures only."""

import json
import signal
import subprocess
import sys

from benchmark import interrupt
from database import execute
from failure_index import SHAPES, compare
from failure_reuse import bind_query, observe_bound, run, stage
from http_cases import WINDOW
from queries import TABLE, read
from reports_io import save
from slice_queries import END, HALF, LAST, SUMMARY, build, oracle, queries

PROFILES = ("original", "linked", "independent", "recovered", "codes")


def distribution(cid, profile, rows):
    if profile not in ("recovered", "codes"):
        histogram, keys = stage(cid, profile, rows)
        return dict(histogram=histogram, failure_keys_sha256=keys)
    stage(cid, "linked", rows)
    # Keep the heap ordered as in the other controls. Either concentrate all
    # failures at the oldest end or assign mostly unique business codes.
    recovered = profile == "recovered"
    failed = f"seq<={rows // 10}" if recovered else "seq%10=0"
    code = "500" if recovered else "CASE WHEN seq%1000=0 THEN 500 ELSE seq+1000 END"
    execute(cid, f"""
        CREATE TEMP TABLE events AS SELECT *,row_number() OVER (ORDER BY api_time,id) seq FROM {TABLE};
        UPDATE events SET result=(NOT ({failed}))::int,
            http_status=CASE WHEN {failed} THEN 500 ELSE 200 END,
            business_code=CASE WHEN {failed} THEN {code} ELSE 200 END;
        ALTER TABLE events DROP COLUMN seq;
        TRUNCATE {TABLE};
        INSERT INTO {TABLE} SELECT * FROM events ORDER BY api_time,id;
        VACUUM (ANALYZE) {TABLE};
    """)
    counts = json.loads(read(cid, f"""
        SELECT json_build_object('dual',count(*),'triple',count(*) FILTER (WHERE business_code=500),
            'codes',count(DISTINCT business_code),'last_day',count(*) FILTER (WHERE api_time>='{LAST}'))
        FROM {TABLE} WHERE result=0 AND http_status=500
    """))
    expected = (dict(dual=rows//10, triple=rows//10, codes=1, last_day=0) if recovered else
                dict(dual=rows//10, triple=rows//1000, codes=rows//10-rows//1000+1, last_day=rows//50))
    if counts != expected:
        raise RuntimeError("Unexpected failure distribution")
    return counts


def matrix(profile):
    for shape, histories in SHAPES.items():
        for name, cases in histories.items():
            yield END, shape, name, cases
    if profile == "linked":
        for stop in (LAST, HALF, None):
            for shape in ("dual", "triple"):
                yield stop, shape, "steady", SHAPES[shape]["steady"]
    if profile == "independent":
        yield END, "partial", "steady", SHAPES["triple"]["steady"]


def filters_for(shape, case):
    if shape == "unfiltered":
        return {}
    code = 200 if case == "success" else 500
    filters = dict(result=int(case == "success"), httpStatus=code)
    if shape != "dual":
        filters.update(WINDOW, businessCode=code)
    if case == "recent":
        filters.update(apiTimeStart=LAST)
    if shape == "partial":
        filters.update(apiTimeStart="2025-09-03T12:00:00Z", apiTimeEnd="2025-12-31T12:00:00Z")
    return filters


def screen(before, after, fallback):
    pairs = compare(before, after)
    for a, b, pair in zip(before, after, pairs):
        if fallback:
            pair.update(control=True, passed=100 * b["visits"] <= 105 * a["visits"])
        pair["spill"] = any(s["explain"]["Plan"][field] for s in (a, b)
                            for field in ("Temp Read Blocks", "Temp Written Blocks"))
        pair["passed"] &= not pair["spill"]
    return pairs


def trial(cid, jvm, password, stop, shape, cases):
    filters = {case: filters_for(shape, case) for case in sorted(set(cases))}
    expected = {case: oracle(cid, params) for case, params in filters.items()}
    statements = {case: queries(params, stop) for case, params in filters.items()}
    result = dict(filters=filters, totals={k: v[0] for k, v in expected.items()},
                  fingerprints={k: v[1] for k, v in expected.items()})
    fallback = stop is None or shape == "unfiltered"
    if any((raw == candidate) != fallback for raw, candidate, _ in statements.values()):
        raise RuntimeError("Unexpected fallback")
    for i, arm in enumerate(("v1", "candidate")):
        bound = [bind_query(statements[c][i], statements[c][2]) for c in cases]
        result[arm] = observe_bound(jvm, password, cases, result["fingerprints"], bound, full=True)
    result["pairs"] = screen(result["v1"]["samples"], result["candidate"]["samples"], fallback)
    return result


def collect(cid, jvm, password, report, path):
    rows = report["dataset"]["api"]["rows"]
    for profile in PROFILES:
        data = distribution(cid, profile, rows)
        trials, builds = [], {}
        report["profiles"][profile] = dict(distribution=data, builds=builds, trials=trials)
        for stop, shape, history, cases in matrix(profile):
            report["pending"] = dict(profile=profile, stop=stop, shape=shape, history=history)
            if stop and stop not in builds:
                if builds:
                    execute(cid, f"DROP TABLE {SUMMARY}")
                builds[stop] = build(cid, stop)
            sample = trial(cid, jvm, password, stop, shape, cases)
            trials.append({**report.pop("pending"), **sample})
            passed = sum(pair["passed"] for pair in sample["pairs"])
            print(profile, stop, shape, history, f"{passed}/{len(cases)}", flush=True)
        execute(cid, f"DROP TABLE {SUMMARY}")
        save(path, report)
    report["passed"] = all(pair["passed"] for data in report["profiles"].values()
                           for item in data["trials"] for pair in item["pairs"])


def main(argv=None):
    return run(argv, __doc__, "slice-summaries", collect)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(f"Slice probe failed: {error.stderr or error}")
