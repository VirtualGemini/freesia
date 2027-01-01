"""Separate statistics and vacuum effects on the existing API log indexes."""

import argparse
import json
import secrets
import shutil
import signal
import subprocess
import sys

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import DATABASE, cluster, execute
from http_cases import filters_for
from log_page_probe import CONTROLS, TARGETS, passes, probe_pages
from plan_visits import count_node, nodes
from queries import TABLE, read
from reports_io import REPORTS, save
from sql_runner import preflight

ARMS = {"untouched": "", "analyze": "ANALYZE", "vacuum": "VACUUM", "both": "VACUUM (ANALYZE)"}


def prepare_writes(cid, size, profile, stage):
    # Two half-days with the same tie groups. Swap alternate groups between
    # batches for backfill, never between final datasets. Keep UUIDv7 time order.
    early = {"ordered": "NOT afternoon", "backfill": "afternoon = (grp % 2 = 0)"}[profile]
    batch = size // 5
    writes = json.loads(execute(cid, f"""
        ALTER TABLE {TABLE} SET (autovacuum_enabled=false);
        CREATE TEMP TABLE events AS
            SELECT l.*, afternoon, dense_rank() OVER (ORDER BY api_time) AS grp,
                   '2025-12-31 00:00Z'::timestamptz + (api_time - '2025-12-31 00:00Z'::timestamptz)/2
                     + CASE WHEN afternoon THEN interval '12 hours' ELSE interval '0' END AS t
            FROM {TABLE} l CROSS JOIN (VALUES (false),(true)) halves(afternoon)
            WHERE api_time >= '2025-12-31 00:00Z';
        UPDATE events SET created_at=t+(created_at-api_time), api_time=t,
            id=(lpad(to_hex(floor(extract(epoch FROM t)*1000)::bigint),12,'0')
                || right(replace(id::text,'-',''),20))::uuid,
            trace_id=CASE WHEN afternoon THEN md5('pm-' || trace_id) ELSE trace_id END;
        CREATE TEMP TABLE pending AS SELECT * FROM events WHERE NOT ({early});
        DELETE FROM events WHERE NOT ({early});
        SELECT json_build_object('seed',count(*), 'batch',(SELECT count(*) FROM pending),
            'earlier',(SELECT count(*) FROM pending WHERE api_time < (SELECT max(api_time) FROM events)),
            'strict_tail',max(api_time) < (SELECT min(api_time) FROM pending)) FROM events;
        ALTER TABLE events DROP COLUMN afternoon, DROP COLUMN grp, DROP COLUMN t;
        ALTER TABLE pending DROP COLUMN afternoon, DROP COLUMN grp, DROP COLUMN t;
        DELETE FROM {TABLE} WHERE api_time >= '2025-12-31 00:00Z';
        INSERT INTO {TABLE} SELECT * FROM events ORDER BY api_time,id;
        CLUSTER {TABLE} USING sys_api_log_pkey;
        VACUUM (ANALYZE) {TABLE};
        INSERT INTO {TABLE} SELECT * FROM pending ORDER BY api_time,id;
    """))
    if (writes["seed"] != batch or writes["batch"] != batch or writes["strict_tail"] != (profile == "ordered")
            or (profile == "backfill" and writes["earlier"] < batch - 3)):
        raise RuntimeError("Invalid insert distribution")
    if stage == "deleted":
        execute(cid, f"""DELETE FROM {TABLE} WHERE id IN
            (SELECT id FROM {TABLE} ORDER BY created_at,id LIMIT {batch})""")
    return writes


def forks(cid):
    # No probe or maintenance of one arm may affect the next. Connect away
    # from the source before cloning. Everything dies with the private volume.
    source = DATABASE + "_frozen"
    previous = source
    for arm, command in ARMS.items():
        execute(cid, rf"""
            \connect postgres
            ALTER DATABASE {DATABASE} RENAME TO {previous};
            CREATE DATABASE {DATABASE} TEMPLATE {source};
        """)
        if command:
            execute(cid, f"{command} {TABLE}")
        yield arm
        previous = f"used_{arm}"


def catalog(cid):
    # relallvisible is a planner statistic, not a live visibility map.
    return json.loads(read(cid, f"""
        SELECT json_build_object('relpages',relpages,'reltuples',reltuples,'relallvisible',relallvisible,
            'heap_pages',pg_relation_size(oid)/current_setting('block_size')::bigint,
            'time_bytes',pg_relation_size('freesia.ix_api_log_time'))
        FROM pg_class WHERE oid='{TABLE}'::regclass
    """))


def fingerprint(cid):
    # Only after the probes: a full heap walk can prune dead tuples.
    return json.loads(read(cid, f"""
        SELECT json_build_object('rows',count(*),
            'recent',count(*) FILTER (WHERE api_time >= '2025-12-31 00:00Z'),
            'digest',md5(string_agg(md5(l::text),'' ORDER BY api_time,id)))
        FROM {TABLE} l
    """))


def compare(group, arm, reference, size, rows):
    state = group["data"][arm]
    if state["rows"] != rows or state["recent"] != 2 * size // 5 or state != reference["data"]["untouched"]:
        raise RuntimeError("Unmatched log contents")
    expected = {f"{case}.{mode}" for case in TARGETS + CONTROLS for mode in ("custom", "generic")}
    if set(group["pairs"]) != expected:
        raise RuntimeError("Incomplete page matrix")
    for name, pair in group["pairs"].items():
        other = reference["pairs"][name]
        if pair["inputs"] != other["inputs"] or pair[arm]["prepared"] != other["untouched"]["prepared"]:
            raise RuntimeError("Unmatched page across write profiles")
        sample = pair[arm]
        root = sample["explain"]["Plan"]
        count = count_node(root, reuse=False, rows=root["Actual Rows"])
        scan, = (n for n in nodes(count) if n.get("Relation Name") == "sys_api_log" and n["Actual Loops"])
        sample["scan_type"] = scan["Node Type"]
        sample["estimated_rows_per_loop"] = scan["Plan Rows"]
        sample["heap_fetches"] = scan.get("Heap Fetches")
        if arm != "untouched":
            pair.setdefault("passed", {})[arm] = passes(name.split(".")[0], pair["untouched"], pair[arm])


def collect(cid, report, path, profile, stage, size):
    key = f"{profile}.{stage}"
    rows = size + size // 5 if stage == "inserted" else size
    filters = filters_for(cid)
    writes = prepare_writes(cid, size, profile, stage)
    group = dict(writes=writes, catalog={}, data={}, pairs={})
    report["results"][key] = group
    for arm in forks(cid):
        report["pending"] = dict(group=key, arm=arm)
        group["catalog"][arm] = catalog(cid)
        probe_pages(cid, rows, filters, group["pairs"], arm, "untouched", report["pending"])
        group["data"][arm] = fingerprint(cid)
        compare(group, arm, report["results"][f"ordered.{stage}"], size, rows)
        print(f"{key}.{arm} {group['catalog'][arm]}", flush=True)
        del report["pending"]
        save(path, report)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-log-maintenance.json"
    print(f"Maintenance report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), arms=ARMS, results={}, fixtures={})
    save(path, report)
    try:
        for profile in ("ordered", "backfill"):
            for stage in ("inserted", "deleted"):
                key = f"{profile}.{stage}"
                report["pending"] = dict(group=key)
                with cluster() as (run, cid):
                    manifest = load_fixture(run, cid, params, args.language, "after")
                    env = preflight(cid, run, manifest, "logs")
                    report["fixtures"][key] = dict(dataset=manifest, environment=env)
                    first = report["fixtures"]["ordered.inserted"]
                    if (any(manifest[k] != first["dataset"][k] for k in
                            ("dataset_sha256", "image", "api", "page_sha256"))
                            or any(env[k] != first["environment"][k] for k in
                                   ("settings", "cpus", "memory_bytes"))):
                        raise RuntimeError("Unmatched initial fixtures")
                    collect(cid, report, path, profile, stage, params["rows"])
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
        sys.exit(f"Maintenance probe failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"Maintenance probe failed: {error}")
