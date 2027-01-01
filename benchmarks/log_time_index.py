"""Screen one extra api_time B-tree on unchanged API list statements."""

import argparse
import csv
import hashlib
import io
import json
import secrets
import shutil
import signal
import subprocess
import sys

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from http_cases import filters_for, pages
from log_plans import execute_plan, statements
from plan_visits import count_node, nodes, visits
from queries import FIELDS, SORT, TABLE, fixture_keys, read
from reports_io import REPORTS, save
from sql_runner import preflight

INDEX = "api_time_trial"
DDL = f"CREATE INDEX {INDEX} ON {TABLE} (api_time)"
STAGES = ("initial", "appended", "deleted", "vacuumed")
TARGETS = ("latest", "cursor", "offset8pct", "half", "p90", "last")
CONTROLS = ("recent", "crossMonth", "unbounded")


def advance(cid, stage, size, profile, arm):
    if stage == "initial":
        # Keep UUID order within ties. At both scales there is ample room
        # before the next timestamp, even after the 10 us append shift.
        execute(cid, f"ALTER TABLE {TABLE} SET (autovacuum_enabled=false)")
        if profile == "unique":
            execute(cid, f"""
                WITH ranked AS (SELECT id, row_number() OVER (PARTITION BY api_time ORDER BY id)-1 AS n
                                FROM {TABLE})
                UPDATE {TABLE} l SET api_time=api_time+n*interval '1 microsecond',
                    created_at=created_at+n*interval '1 microsecond' FROM ranked WHERE l.id=ranked.id;
            """)
        # Repack both profiles alike before adding the candidate. Subsequent
        # writes maintain every index; no rebuild between observations.
        execute(cid, f"CLUSTER {TABLE} USING sys_api_log_pkey; VACUUM (ANALYZE) {TABLE};")
        if arm == "trial":
            execute(cid, DDL)
    elif stage == "appended":
        execute(cid, f"""
            CREATE TEMP TABLE batch AS SELECT * FROM {TABLE}{SORT}{size // 5};
            UPDATE batch SET id=(left(id::text,24) || 'f' || right(id::text,11))::uuid,
                trace_id=md5('added-' || trace_id), api_time=api_time+interval '10 microseconds',
                created_at=created_at+interval '10 microseconds';
            INSERT INTO {TABLE} SELECT * FROM batch ORDER BY api_time,id;
        """)
    elif stage == "deleted":
        execute(cid, f"""DELETE FROM {TABLE} WHERE id IN
            (SELECT id FROM {TABLE} ORDER BY created_at,id LIMIT {size // 5})""")
    elif stage == "vacuumed":
        execute(cid, f"VACUUM (ANALYZE) {TABLE}")
    else:
        raise ValueError("Unknown stage")


def snapshot(cid, profile, rows):
    state = json.loads(read(cid, f"""
        SELECT json_build_object('rows',count(*), 'timestamps',count(DISTINCT api_time),
            'max_tie',max(ties), 'ordered_ids',md5(string_agg(id::text,',' ORDER BY api_time,id)),
            'time_bytes',pg_relation_size('freesia.ix_api_log_time'),
            'trial_bytes',pg_relation_size(to_regclass('freesia.{INDEX}')))
        FROM (SELECT id,api_time,count(*) OVER (PARTITION BY api_time) AS ties FROM {TABLE}) t
    """))
    if state["rows"] != rows or state["max_tie"] != (1 if profile == "unique" else 3):
        raise RuntimeError("Unexpected time distribution")
    return state


def offsets(rows):
    current = dict(pages(rows), offset8pct=1 + (rows * 8 // 100) // 20, unbounded=1)
    return {case: (current[case] - 1) * 20 for case in TARGETS + CONTROLS}


def reference(cid, case, offset, rows):
    # Independent of seek keys, reverse jumps and the HTTP date binds. All
    # events are historical. Check the exact projection, including lookahead.
    condition = {
        "recent": "api_time >= '2025-12-31 00:00Z'",
        "crossMonth": "api_time BETWEEN '2025-11-29 00:00Z' AND '2025-12-02 00:00Z'",
    }.get(case, "true")
    data = read(cid, rf"""
        \pset format csv
        \pset tuples_only off
        SELECT (SELECT count(*) FROM {TABLE} WHERE {condition}) AS total,{FIELDS}
        FROM {TABLE} WHERE {condition} ORDER BY api_time DESC,id DESC LIMIT 21 OFFSET {offset};
    """)
    records = list(csv.DictReader(io.StringIO(data)))
    total = int(records[0]["total"]) if records else 0
    if not total or (condition == "true" and total != rows) or len(records) != min(21, total - offset):
        raise RuntimeError("Unexpected reference total or page length")
    return data, total


def measure(cid, mode, sql, binds, expected, length):
    data, prepared, explain = execute_plan(cid, mode, sql, binds)
    root = explain["Plan"]
    if data != expected or root["Actual Rows"] != length or root["Actual Loops"] != 1:
        raise RuntimeError("Invalid projection, order or total")
    count = count_node(root, reuse=False, rows=length)
    if visits(count) > visits(root):
        raise RuntimeError("Invalid count attribution")
    scans = [n for n in nodes(count) if n["Actual Loops"] and "Scan" in n["Node Type"]]
    return dict(prepared=prepared, explain=explain, visits=visits(root), count=visits(count),
                outside=visits(root) - visits(count),
                count_scans=[n.get("Index Name", n["Node Type"]) for n in scans],
                heap_fetches=sum(n.get("Heap Fetches", 0) for n in scans),
                temp=root["Temp Read Blocks"] + root["Temp Written Blocks"])


def passes(case, before, after):
    limit = 70 if case in TARGETS else 105
    return not (before["temp"] or after["temp"]) and after["visits"] * 100 <= before["visits"] * limit


def collect(cid, report, path, profile, arm, size):
    filters = filters_for(cid)
    for stage in STAGES:
        report["pending"] = dict(profile=profile, arm=arm, stage=stage)
        save(path, report)
        advance(cid, stage, size, profile, arm)
        rows = size + size // 5 if stage == "appended" else size
        state = snapshot(cid, profile, rows)
        group = report["results"].setdefault(f"{profile}.{stage}", dict(pairs={}))
        group[arm] = state
        if arm == "trial" and (not state["trial_bytes"] or any(
                state[k] != group["v1"][k] for k in ("rows", "timestamps", "ordered_ids", "time_bytes"))):
            raise RuntimeError("Unmatched stage fixtures")
        if state["ordered_ids"] != report["results"][f"tied.{stage}"]["v1"]["ordered_ids"]:
            raise RuntimeError("Timestamp distribution changed the page order")
        _, _, at, key = fixture_keys(cid)
        for case, offset in offsets(rows).items():
            expected, total = reference(cid, case, offset, rows)
            cursor = (at.isoformat() + "+00:00", str(key)) if case == "cursor" else None
            parts, binds = statements(filters.get(case, {}), offset, total, cursor, historical=case != "unbounded")
            inputs = dict(offset=offset, total=total, binds=binds,
                          csv_sha256=hashlib.sha256(expected.encode()).hexdigest())
            for mode in ("custom", "generic"):
                name = f"{case}.{mode}"
                report["pending"].update(case=case, mode=mode)
                pair = group["pairs"].setdefault(name, dict(inputs=inputs))
                if pair["inputs"] != inputs:
                    raise RuntimeError("Mismatched binds or reference")
                sample = measure(cid, mode, parts["full"], binds, expected, min(21, total - offset))
                pair[arm] = sample
                if arm == "trial":
                    before = pair["v1"]
                    if sample["prepared"] != before["prepared"]:
                        raise RuntimeError("Mismatched SQL")
                    pair["passed"] = passes(case, before, sample)
                    print(f"{profile}.{stage}.{name} {before['visits']}->{sample['visits']} "
                          f"passed={pair['passed']}", flush=True)
        del report["pending"]
        save(path, report)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-log-time-index.json"
    print(f"Time index report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), ddl=DDL, results={}, fixtures={})
    save(path, report)
    try:
        for profile in ("tied", "unique"):
            for arm in ("v1", "trial"):
                with cluster() as (run, cid):
                    manifest = load_fixture(run, cid, params, args.language, "after")
                    env = preflight(cid, run, manifest, "logs")
                    report["fixtures"][f"{profile}.{arm}"] = dict(dataset=manifest, environment=env)
                    first = report["fixtures"]["tied.v1"]
                    if (any(manifest[k] != first["dataset"][k] for k in
                            ("dataset_sha256", "image", "api", "page_sha256"))
                            or any(env[k] != first["environment"][k] for k in
                                   ("settings", "cpus", "memory_bytes"))):
                        raise RuntimeError("Unmatched initial fixtures")
                    collect(cid, report, path, profile, arm, params["rows"])
        if provenance() != report["runner"]:
            raise RuntimeError("Benchmark inputs changed")
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        save(path, report)
        raise
    report["passed"] = all(p["passed"] for g in report["results"].values() for p in g["pairs"].values())
    report["complete"] = True
    save(path, report)
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"Time index trial failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"Time index trial failed: {error}")
