"""Read-side screen for delayed URI details with and without an extra time index."""

import argparse
import hashlib
import json
import secrets
import shutil
import signal
import subprocess
import sys

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from http_cases import WINDOW
from log_plans import execute_plan, predicate, statements
from plan_visits import count_visits, nodes, visits
from queries import FIELDS, SORT, TABLE, read
from reports_io import REPORTS, save
from sql_runner import preflight
from uri_scan import cases, mark_edges, reference

COVER = "uri_cover_trial"
DDL = f"CREATE INDEX {COVER} ON {TABLE} (api_time DESC,id DESC) INCLUDE (request_uri)"


def delayed(where):
    # Keep the exact count and both copies of the filter in the same snapshot.
    # Do not fetch the wide projection for candidates discarded by the URI filter.
    source = f"FROM {TABLE} WHERE {where}"
    return f"""WITH page_rows AS MATERIALIZED (SELECT id {source}{SORT}:limit)
        SELECT totals.total, rows.* FROM (
            SELECT CASE WHEN count(*) < :limit THEN count(*)
                        ELSE (SELECT count(*) {source}) END AS total FROM page_rows
        ) totals LEFT JOIN page_rows keys ON true
        LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id=keys.id
        ORDER BY rows.event_at DESC, rows.id DESC"""


def stages(size):
    inputs = cases(size)
    inputs["original"]["short"] = ("ro", size // 3 - size // 60, {})
    for stage in ("appended", "deleted", "vacuumed", "long"):
        rows = size + size // 5 if stage == "appended" else size
        inputs[stage] = dict(miss=("/absent", 0, {}), all=("api", rows, {}))
    for group in inputs.values():
        group["latest"] = (None, group["all"][1], {})
    return inputs


def metrics(root, total, reuse):
    rows = min(21, total)
    if root["Actual Rows"] != max(1, rows) or root["Actual Loops"] != 1:
        raise RuntimeError("Invalid result size")
    count = count_visits(root, reuse=reuse, rows=rows)
    page = next((n for n in nodes(root) if n.get("Subplan Name") == "CTE page_rows"), None)
    scans = [n for n in nodes(root) if n.get("Index Name") == COVER and n["Actual Loops"] > 0]
    return dict(visits=visits(root), count=count, page=visits(page) if page else None,
                cover_scans=[n["Node Type"] for n in scans],
                heap_fetches=sum(n["Heap Fetches"] for n in scans if n["Node Type"] == "Index Only Scan"),
                temp_reads=root["Temp Read Blocks"], temp_writes=root["Temp Written Blocks"])


def compare(cid, mode, filters, total, expected):
    original, binds = statements(filters, 0, total)
    variants = {"current": original["full"]}
    if "requestUri" in filters:
        variants["delayed"] = delayed(predicate(filters)[0])
    plans = {}
    for name, sql in variants.items():
        data, prepared, explain = execute_plan(cid, mode, sql, binds)
        if data != expected:
            raise RuntimeError(f"Invalid {name} projection, order or total")
        plans[name] = dict(prepared=prepared, explain=explain,
                           **metrics(explain["Plan"], total, "requestUri" in filters))
    return plans


def passes(case, baseline, candidate):
    if candidate["temp_reads"] or candidate["temp_writes"]:
        return False
    limit = 70 if case in ("miss", "all") else 105
    return candidate["visits"] * 100 <= baseline["visits"] * limit


def advance(cid, stage, size):
    # Change visibility with the candidate already in place. Do not rebuild it
    # after inserts/deletes: that would hide part of the cost being tested.
    if stage == "original":
        execute(cid, f"ALTER TABLE {TABLE} SET (autovacuum_enabled=false)")
    elif stage == "edges":
        mark_edges(cid)
    elif stage == "appended":
        # Retain the event timestamps and UUIDv7 prefixes. The 12-digit
        # fixture sequence never uses its highest hex digit at these scales.
        execute(cid, f"""
            INSERT INTO {TABLE} (id,client_ip,request_method,request_uri,http_status,result,
                cost_time_ms,api_time,created_at,user_agent,trace_id)
            SELECT (left(id::text,24) || 'f' || right(id::text,11))::uuid,
                client_ip,request_method,request_uri,http_status,result,
                cost_time_ms,api_time,created_at,user_agent,md5('added-' || trace_id)
            FROM {TABLE} ORDER BY api_time DESC,id DESC LIMIT {size // 5}
        """)
    elif stage == "deleted":
        execute(cid, f"""DELETE FROM {TABLE} WHERE id IN
            (SELECT id FROM {TABLE} ORDER BY created_at,id LIMIT {size // 5})""")
    elif stage == "vacuumed":
        execute(cid, f"VACUUM (ANALYZE) {TABLE}")
    elif stage == "long":
        execute(cid, f"""
            UPDATE {TABLE} SET request_uri='/api/' || id || '/' || repeat('x',470);
            VACUUM (ANALYZE) {TABLE};
        """)
    else:
        raise ValueError("Unknown fixture stage")


def snapshot(cid, indexed):
    cover = f"pg_relation_size('freesia.{COVER}')" if indexed else "NULL"
    return json.loads(read(cid, f"""
        SELECT json_build_object('table_bytes',pg_relation_size('{TABLE}'),
            'time_bytes',pg_relation_size('freesia.ix_api_log_time'), 'cover_bytes',{cover},
            'rows',count(*), 'max_length',max(length(request_uri)),
            'routes',count(DISTINCT request_uri))
        FROM {TABLE}
    """))


def collect(cid, report, path, indexed):
    size = report["dataset"]["api"]["rows"]
    arm = "cover" if indexed else "v1"
    for stage, inputs in stages(size).items():
        report["pending"] = dict(arm=arm, stage=stage)
        save(path, report)
        advance(cid, stage, size)
        if stage == "original" and indexed:
            execute(cid, DDL)
        stats = snapshot(cid, indexed)
        if (stats["rows"] != inputs["all"][1] or
                stage == "long" and (stats["max_length"] != 512 or stats["routes"] != size)):
            raise RuntimeError("Unexpected stage distribution")
        report["sizes"][arm][stage] = stats
        for case, (term, total, bounds) in inputs.items():
            filters = dict(bounds) if term is None else dict(bounds, requestUri=term)
            expected = reference(cid, predicate(filters)[1], total)
            digest = hashlib.sha256(expected.encode()).hexdigest()
            for mode in ("custom", "generic"):
                report["pending"] = dict(arm=arm, stage=stage, case=case, mode=mode)
                plans = compare(cid, mode, filters, total, expected)
                key = f"{stage}.{case}.{mode}"
                if not indexed:
                    report["results"][key] = dict(term=term, bounds={**WINDOW, **bounds},
                                                  total=total, csv_sha256=digest, v1=plans)
                    continue
                pair = report["results"][key]
                if digest != pair["csv_sha256"]:
                    raise RuntimeError("Reference changed across fixtures")
                pair["cover"] = plans
                before = pair["v1"]["current"]
                after = plans["current" if term is None else "delayed"]
                pair["passed"] = passes(case, before, after)
                print(f"{key} visits={before['visits']}->{after['visits']} passed={pair['passed']}", flush=True)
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
    path = REPORTS / f"{secrets.token_hex(6)}-uri-cover.json"
    print(f"URI cover report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), ddl=DDL, results={}, sizes=dict(v1={}, cover={}))
    save(path, report)
    try:
        for indexed in (False, True):
            with cluster() as (run, cid):
                manifest = load_fixture(run, cid, params, args.language, "after")
                env = preflight(cid, run, manifest, "logs")
                if not indexed:
                    report.update(dataset=manifest, environment=env)
                else:
                    report.update(cover_dataset=manifest, cover_environment=env)
                    if (any(manifest[k] != report["dataset"][k] for k in
                            ("dataset_sha256", "image", "api", "page_sha256"))
                            or any(env[k] != report["environment"][k] for k in
                                   ("settings", "cpus", "memory_bytes"))):
                        raise RuntimeError("Unmatched initial fixtures")
                collect(cid, report, path, indexed)
        if provenance() != report["runner"]:
            raise RuntimeError("Benchmark inputs changed")
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        save(path, report)
        raise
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
        sys.exit(f"URI cover trial failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"URI cover trial failed: {error}")
