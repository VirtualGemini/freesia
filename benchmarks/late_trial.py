"""Bounded read and append comparison on disposable API logs with a late-event index."""

import argparse
import json
import re
import secrets
import signal
import time

from benchmark import interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from failure_index_writes import compare, replay, schedule
from http_cases import WINDOW, filters_for, pages
from log_plans import execute_plan, prepare
from late_index import install, listing, refresh
from pgbench import measure
from plan_visits import visits
from queries import TABLE, fixture_keys, read
from reports_io import REPORTS, save

START = WINDOW["apiTimeStart"]
CUT = "2025-12-31T23:00:00Z"
CONTROLS = {"hot", "none", "recent", "crossMonth"}
TIMED = ("latest", "cursor", "half", "rare", "textMiss", "textMatch")
LATE = f"""INSERT INTO {TABLE}(api_time,client_ip,request_method,request_uri,http_status,business_code,result,cost_time_ms)
           VALUES ('2025-12-31 22:59:59.999999Z','192.0.2.1','GET','/Api/Late',500,500,0,1)"""
REMOVE = """
    DROP FUNCTION freesia.reclassify(), freesia.invalidate_days(), freesia.clear_days();
    DROP TABLE freesia.daily_counts, freesia.fence, freesia.invalid_days;
    DROP TYPE freesia.day_group;
"""


def literal(sql, binds):
    # Only prepare()'s validated fixture literals; no user text or metacommands.
    statement, call = prepare(sql, binds)
    values = call.removeprefix("EXECUTE probe(").removesuffix(")").split(",")
    header, body = statement.split(" AS ", 1)
    types = header.removeprefix("PREPARE probe(").removesuffix(")").split(",")
    if len(types) != len(values):
        raise ValueError("Unexpected fixture literal count")
    typed = [f"{value}::{kind}" for value, kind in zip(values, types)]
    return re.sub(r"\$(\d+)", lambda m: typed[int(m[1]) - 1], body)


def plans(cid, queries, binds, control):
    result = {}
    reference = None
    for mode in ("custom", "generic"):
        pair = {}
        for arm, sql in queries.items():
            rows, statement, explain = execute_plan(cid, mode, sql, binds)
            if not rows or reference is not None and rows != reference:
                raise RuntimeError("Mismatched projection, order, lookahead or total")
            reference = rows
            root = explain["Plan"]
            pair[arm] = dict(visits=visits(root), prepared=statement, explain=explain,
                             temp=root["Temp Read Blocks"] + root["Temp Written Blocks"])
        a, b = pair.values()
        pair["passed"] = (not (a["temp"] or b["temp"])
                          and 100 * b["visits"] <= (105 if control else 70) * a["visits"])
        result[mode] = pair
    return result


def reads(cid, report, path):
    original = read(cid, f"SELECT pg_total_relation_size('{TABLE}')")
    started = time.monotonic()
    install(cid, START, CUT)
    report["build_seconds"] = time.monotonic() - started
    report["coverage"] = json.loads(read(cid, f"""
        SELECT json_build_object('spans',count(*),'covered',sum(n),'groups',sum(cardinality(groups)),
            'source_bytes',pg_total_relation_size('{TABLE}'),
            'original_bytes',{original}, 'delta_bytes',pg_total_relation_size('freesia.late_events'),
            'model_bytes',pg_total_relation_size('freesia.daily_counts')
                         +pg_total_relation_size('freesia.fence')
                         +pg_total_relation_size('freesia.invalid_days'))
        FROM freesia.daily_counts
    """))
    if report["coverage"]["covered"] != int(read(cid, f"SELECT count(*) FROM {TABLE} WHERE api_time<'{CUT}'")):
        raise RuntimeError("Coverage mismatch")
    _, _, at, key = fixture_keys(cid)
    filters = filters_for(cid)
    for case, page in pages(100_000).items():
        if case == "detail":
            continue
        cursor = (at.isoformat() + "+00:00", str(key)) if case == "cursor" else None
        offset = 0 if cursor else (page - 1) * 20
        a, b, binds = listing({**WINDOW, **filters.get(case, {})}, cursor, offset)
        queries = {"v1": a, "model": b}
        item = report["reads"][case] = dict(plans=plans(cid, queries, binds, case in CONTROLS), rounds=[])
        save(path, report)
        if case not in TIMED:
            continue
        scripts = {arm: literal(sql, binds) for arm, sql in queries.items()}
        for script in scripts.values():
            measure(cid, script, 8, 1)
        for order in (("v1", "model"), ("model", "v1"), ("v1", "model")):
            pair = {arm: measure(cid, scripts[arm], 8, 125) for arm in order}
            item["rounds"].append(pair)
            save(path, report)
            print(case, "P95 ms", pair["v1"]["p95_ms"], pair["model"]["p95_ms"], flush=True)

    # At the 100k cap, replace one unsummarized event with one in the
    # published prefix. Its removal invalidates the day, so refresh first.
    execute(cid, f"DELETE FROM {TABLE} WHERE id='{key}'")
    execute(cid, refresh(START, CUT) + LATE + "; ANALYZE freesia.daily_counts; ANALYZE freesia.invalid_days;")
    if read(cid, f"SELECT count(*) FROM {TABLE} WHERE api_time < accepted_from") != "1":
        raise RuntimeError("Missing late arrival")
    for case in ("latest", "rare", "textMatch", "textMiss"):
        a, b, binds = listing({**WINDOW, **filters.get(case, {})})
        report["late"][case] = plans(cid, {"v1": a, "model": b}, binds, False)
        save(path, report)

    # A changed prefix exposes the hottest day (20% of this fixture).
    # Keep these stress controls separate from the clean-window observations.
    execute(cid, f"""UPDATE {TABLE} SET result=result
                     WHERE id=(SELECT id FROM {TABLE} ORDER BY api_time DESC,id DESC LIMIT 1)""")
    for case in ("latest", "rare", "textMatch", "textMiss"):
        a, b, binds = listing({**WINDOW, **filters.get(case, {})})
        report["dirty"][case] = plans(cid, {"v1": a, "model": b}, binds, True)
        save(path, report)


def writes(cid, report, path):
    account, _, _, _ = fixture_keys(cid)
    org = read(cid, f"SELECT organization_id FROM freesia.sys_account WHERE id='{account}'")
    execute(cid, f"ALTER TABLE {TABLE} RENAME TO replay_seed")
    for period, clients, order in schedule():
        if period != 1000:
            continue
        arms = {}
        trial = dict(clients=clients, order=order, arms=arms)
        report["writes"].append(trial)
        for arm in order:
            execute(cid, f"""
                CREATE TABLE {TABLE} (LIKE freesia.replay_seed INCLUDING ALL);
                INSERT INTO {TABLE} SELECT * FROM freesia.replay_seed ORDER BY api_time,id;
                VACUUM (ANALYZE) {TABLE};
            """)
            if arm == "I":
                install(cid, START, CUT)
            if read(cid, f"SELECT count(*) FROM pg_index WHERE indrelid='{TABLE}'::regclass") != (
                    "8" if arm == "I" else "7"):
                raise RuntimeError("Unexpected number of write indexes")
            execute(cid, "CHECKPOINT")
            record = arms[arm] = {}
            for phase in ("warm", "timed"):
                record[phase] = replay(cid, period, clients, phase, account, org)
            if read(cid, f"SELECT count(*),count(DISTINCT trace_id),count(*) FILTER (WHERE result=0) "
                         f"FROM {TABLE}") != "20000|20000|20":
                raise RuntimeError("Invalid post-write cardinality")
            if arm == "I":
                if read(cid, "SELECT count(*) FROM freesia.invalid_days") != "0":
                    raise RuntimeError("An ordinary append invalidated history")
                a, b, binds = listing({})
                if read(cid, literal(a, binds)) != read(cid, literal(b, binds)):
                    raise RuntimeError("Post-append result mismatch")
                if read(cid, f"SELECT count(*) FROM {TABLE} WHERE api_time < accepted_from") != "0":
                    raise RuntimeError("Ordinary appends entered the late index")
            execute(cid, f"DROP TABLE {TABLE};" + (REMOVE if arm == "I" else ""))
            save(path, report)
        trial["comparison"] = compare(arms)
        print(clients, order, trial["comparison"], flush=True)
        save(path, report)


def main(argv=None):
    argparse.ArgumentParser(description=__doc__, allow_abbrev=False).parse_args(argv)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-late-index.json"
    print(path, flush=True)
    report = dict(complete=False, runner=provenance(), reads={}, late={}, dirty={}, writes=[])
    save(path, report)
    for name, scale, collect in (("read", "100k", reads), ("write", "10k", writes)):
        with cluster() as (run, cid):
            report[name] = load_fixture(run, cid, parameters(scale), "en", "after")
            save(path, report)
            collect(cid, report, path)
    if provenance() != report["runner"]:
        raise RuntimeError("Inputs changed")
    report["complete"] = True
    report["read_screen"] = all(p["passed"] for r in report["reads"].values() for p in r["plans"].values())
    report["late_screen"] = all(p["passed"] for r in report["late"].values() for p in r.values())
    report["dirty_screen"] = all(p["passed"] for r in report["dirty"].values() for p in r.values())
    report["write_gate"] = len(report["writes"]) == 6 and all(
        t["comparison"]["stable"] and t["comparison"]["within_budget"]
        and all(not arm["timed"]["zero_us"] and arm["timed"]["cgroup"].get("throttled_usec") == 0
                for arm in t["arms"].values()) for t in report["writes"])
    save(path, report)
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    main()
