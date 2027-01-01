"""Compare complete URI first pages on one disposable fixture. No latency verdict."""

import argparse
import csv
import hashlib
import io
import secrets
import shutil
import signal
import subprocess
import sys

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from filter_queries import window
from http_cases import WINDOW
from log_plans import execute_plan, predicate, prepare, statements
from queries import FIELDS, ORDER, TABLE, read
from reports_io import REPORTS, save
from sql_runner import preflight


def cases(rows):
    wide = dict(miss=("/absent", 0, {}), all=("api", rows, {}))
    day = dict(apiTimeStart="2025-12-31T00:00:00Z")
    point = dict(apiTimeEnd=WINDOW["apiTimeStart"])
    return dict(
        original=dict(**wide, brand=("brand", rows // 20, {}),
                      dayMiss=("/absent", 0, day), dayAll=("api", rows // 5, day),
                      tie=("api", 3, point)),
        edges=dict(**wide, old20=("/old20", 20, {}), old21=("/old21", 21, {}),
                   old22=("/old22", 22, {}), new22=("/new22", 22, {})))


def mark_edges(cid):
    # Keep "api" in every URI and mark the opposite ends of the same time order.
    execute(cid, f"""
        WITH ranked AS (
            SELECT id, row_number() OVER (ORDER BY api_time,id) AS n, count(*) OVER () AS size
            FROM {TABLE}
        )
        UPDATE {TABLE} l SET request_uri=CASE
            WHEN n<=20 THEN '/api/Old20/Old21/Old22'
            WHEN n=21 THEN '/api/Old21/Old22'
            WHEN n=22 THEN '/api/Old22'
            ELSE '/api/New22' END
        FROM ranked WHERE l.id=ranked.id AND (n<=22 OR n>size-22);
        VACUUM (ANALYZE) {TABLE};
    """)


def reference(cid, binds, total):
    # Independent literal substring predicate, separate count, and no join by key.
    # Compare psql CSV verbatim, including NULLs, header and the order of ties.
    source = f"FROM {TABLE} WHERE api_time BETWEEN :apiTimeStart AND :apiTimeEnd"
    if "requestUri" in binds:
        source += " AND position(lower(:requestUri) in lower(request_uri)) > 0"
    sql = f"""SELECT totals.total, page.* FROM (SELECT count(*) AS total {source}) totals
        LEFT JOIN (SELECT {FIELDS} {source}{ORDER}) page ON true
        ORDER BY page.event_at DESC, page.id DESC"""
    statement, call = prepare(sql, binds)
    data = read(cid, rf"""
        {statement};
        \pset format csv
        \pset tuples_only off
        {call};
    """)
    rows = list(csv.DictReader(io.StringIO(data)))
    if len(rows) != max(1, min(21, total)) or any(row["total"] != str(total) for row in rows):
        raise RuntimeError("Unexpected fixture total or lookahead")
    return data


def compare(cid, term, total, bounds, mode):
    filters = dict(requestUri=term, **bounds)
    where, binds = predicate(filters)
    original, _ = statements(filters, 0, total)
    expected = reference(cid, binds, total)
    plans = {}
    for name, sql in (("current", original["full"]), ("window", window(where, ":limit"))):
        data, statement, explain = execute_plan(cid, mode, sql, binds)
        root = explain["Plan"]
        if data != expected or root["Actual Rows"] != max(1, min(21, total)) or root["Actual Loops"] != 1:
            raise RuntimeError(f"Invalid {name} projection, order or total")
        plans[name] = dict(prepared=statement, explain=explain,
                           visits=root["Shared Hit Blocks"] + root["Shared Read Blocks"],
                           temp_reads=root["Temp Read Blocks"], temp_writes=root["Temp Written Blocks"])
    return dict(term=term, bounds={**WINDOW, **bounds}, total=total,
                csv_sha256=hashlib.sha256(expected.encode()).hexdigest(), **plans)


def collect(cid, report, path):
    for stage, inputs in cases(report["dataset"]["api"]["rows"]).items():
        if stage == "edges":
            mark_edges(cid)
        for case, (term, total, bounds) in inputs.items():
            for mode in ("custom", "generic"):
                report["pending"] = dict(stage=stage, case=case, mode=mode)
                save(path, report)
                pair = compare(cid, term, total, bounds, mode)
                report["results"].append({**report.pop("pending"), **pair})
                save(path, report)
                print(f"{stage}.{case}.{mode} visits={pair['current']['visits']}"
                      f"->{pair['window']['visits']} temp_writes={pair['window']['temp_writes']}", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-uri-scan.json"
    print(f"URI scan report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), results=[])
    save(path, report)
    try:
        with cluster() as (run, cid):
            manifest = load_fixture(run, cid, params, args.language, "after")
            report["dataset"] = manifest
            report["environment"] = preflight(cid, run, manifest, "logs")
            collect(cid, report, path)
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
        sys.exit(f"URI scan failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"URI scan failed: {error}")
