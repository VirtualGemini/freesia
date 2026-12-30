"""Compare API log filter plans and write costs on disposable small fixtures only."""

import argparse
import json
import secrets
import shutil
import signal
import subprocess
import sys

import uri_tail
from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from filter_queries import OUTCOME, comparisons
from pgbench import measure
from queries import TABLE, listing, read
from reports_io import REPORTS, ROUNDS, save
from sql_runner import preflight

INDEXES = {
    "codes": {
        "composite": "(result,http_status,business_code,api_time DESC,id DESC)",
        "partial": "(http_status,business_code,api_time DESC,id DESC) WHERE result=0",
    },
    "uri-tail": {},
    "uri": {"trigram": "USING gin (lower(request_uri) gin_trgm_ops)"},
}
EXPLAIN = "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) "


def build_index(cid, name, definition):
    if name == "trigram":
        execute(cid, "CREATE EXTENSION pg_trgm")
    ddl = f"CREATE INDEX filter_trial ON {TABLE} {definition}"
    # Observe the table lock before COMMIT. This is not a concurrent/online build.
    result = execute(cid, rf"""
        BEGIN;
        SELECT clock_timestamp() AS started, pg_current_wal_insert_lsn() AS wal_start \gset
        {ddl};
        SELECT json_build_object(
            'elapsed_ms', extract(epoch FROM clock_timestamp()-:'started'::timestamptz)*1000,
            'wal_bytes', pg_wal_lsn_diff(pg_current_wal_insert_lsn(), :'wal_start'),
            'bytes', pg_relation_size('freesia.filter_trial'),
            'locks', (SELECT json_agg(mode ORDER BY mode) FROM pg_locks
                      WHERE pid=pg_backend_pid() AND relation='{TABLE}'::regclass AND granted));
        COMMIT;
    """)
    return dict(json.loads(result), ddl=ddl)


def bound_plans(cid):
    # A literal failure predicate can hide a partial index's generic-plan limitation.
    sql = listing(OUTCOME.format("$1", "$2", "$3"), reuse_page_count=True).full
    return {mode: json.loads(read(cid, f"""
        SET plan_cache_mode=force_{mode}_plan;
        PREPARE probe(int,int,int) AS {sql};
        {EXPLAIN} EXECUTE probe(0,500,500)
    """))[0] for mode in ("custom", "generic")}


def write_probe(cid, initial):
    # Replay the first 10k events in chronological order with fresh keys and traces.
    # Stage once, then time three committed batches on the same growing table.
    setup = f"""
        CREATE TEMP TABLE replay AS SELECT * FROM {TABLE} ORDER BY api_time,id LIMIT 10000;
        CHECKPOINT;
    """
    batch = rf"""
        SELECT clock_timestamp() AS started, pg_current_wal_insert_lsn() AS wal_start \gset
        INSERT INTO {TABLE} (account_id,username,organization_id,session_id,trace_id,
            creator_id,creator_name,client_ip,request_method,request_uri,user_agent,
            http_status,business_code,result,cost_time_ms,request_size,response_size,api_time,created_at)
        SELECT account_id,username,organization_id,session_id,md5(trace_id || :'n'),
            creator_id,creator_name,client_ip,request_method,request_uri,user_agent,
            http_status,business_code,result,cost_time_ms,request_size,response_size,
            api_time + :n * interval '1 year',created_at + :n * interval '1 year' FROM replay;
        SELECT json_build_object(
            'elapsed_ms', extract(epoch FROM clock_timestamp()-:'started'::timestamptz)*1000,
            'wal_bytes', pg_wal_lsn_diff(pg_current_wal_insert_lsn(), :'wal_start'));
    """
    script = setup + "".join(f"\\set n {n}\n" + batch for n in range(1, ROUNDS + 1))
    samples = [json.loads(line) for line in execute(cid, script).splitlines()]
    rows = int(read(cid, f"SELECT count(*) FROM {TABLE}"))
    if len(samples) != ROUNDS or rows != initial + 10000 * ROUNDS:
        raise RuntimeError("Incomplete write replay")
    for sample in samples:
        sample.update(rows=10000, rows_per_second=10000 * 1000 / sample["elapsed_ms"])
    return samples


def collect(cid, args, trial, expected, save_progress):
    if args.group == "codes":
        trial["bound_plans"] = bound_plans(cid)
    indexed_variant = "current" if args.group == "codes" else "pattern"
    pairs = comparisons(args.group)
    totals = {}
    for name, pair in pairs.items():
        for variant, sql in pair.items():
            # Compare all columns in wire order, not just match counts.
            rows = read(cid, f"SELECT row_to_json(p) FROM ({sql}) p")
            if not rows or expected.setdefault(name, rows) != rows:
                raise RuntimeError(f"Result mismatch: {name}.{variant}")
        totals[name] = json.loads(expected[name].splitlines()[0])["total"]

    for name, pair in pairs.items():
        for variant, sql in pair.items():
            if trial["index"] != "v1" and variant != indexed_variant:
                continue
            plan = json.loads(read(cid, EXPLAIN + sql))[0]
            item = dict(case=name, variant=variant, sql=sql, explain=plan, rounds=[],
                        total=totals[name])
            trial["results"].append(item)
            measure(cid, sql, args.clients, 1)
            for _ in range(ROUNDS):
                item["rounds"].append(measure(cid, sql, args.clients, args.transactions))
                save_progress()
            print(f"{trial['index']}.{name}.{variant}: total={item['total']}", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("group", choices=INDEXES)
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    parser.add_argument("--clients", type=int, choices=(1, 8), default=1)
    parser.add_argument("--transactions", type=int, default=1)
    args = parser.parse_args(argv)
    if not 1 <= args.transactions <= 125:
        parser.error("Expected 1..125 transactions per client")
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-filters.json"
    print(f"Filter report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), group=args.group, clients=args.clients,
                  transactions_per_client=args.transactions, rounds=ROUNDS, trials=[])
    expected = {}
    identity = None

    def save_progress():
        save(path, report)

    save_progress()
    try:
        for name, definition in {"v1": None, **INDEXES[args.group]}.items():
            with cluster() as (run, cid):
                manifest = load_fixture(run, cid, params, args.language, "after")
                current = (manifest["dataset_sha256"], manifest["image"], manifest["api"], manifest["page_sha256"])
                if identity is not None and current != identity:
                    raise RuntimeError("Cannot compare different fixtures or images")
                identity = current
                environment = preflight(cid, run, manifest, "logs")
                trial = dict(index=name, dataset=manifest, baseline_environment=environment, results=[])
                report["trials"].append(trial)
                if args.group == "uri-tail":
                    uri_tail.collect(cid, args, trial, save_progress)
                    continue
                if definition:
                    trial["build"] = build_index(cid, name, definition)
                # Refresh statistics for every arm, including the URI expression index.
                execute(cid, f"ANALYZE {TABLE}")
                save_progress()
                collect(cid, args, trial, expected, save_progress)
                trial["writes"] = write_probe(cid, params["rows"])
                save_progress()
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        save_progress()
        raise
    report["complete"] = True
    save_progress()
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"Filter trial failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"Filter trial failed: {error}")
