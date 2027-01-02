"""Bounded single-event write controls for the disposable failure time index."""

import argparse
import secrets
import signal
from uuid import UUID

from benchmark import interrupt, load_fixture, parameters, provenance
from database import DATABASE, cluster, docker, execute
from failure_index import DEFINITION
from filter_runner import build_index
from pgbench import PREPARED_WRITES, parse
from queries import TABLE, read
from reports_io import REPORTS, save
from sql_runner import preflight


def schedule():
    # Rotate both identical baselines and the index through all three positions.
    for period in (1000, 10):
        for clients in (2, 8):
            order = "AIB" if clients == 2 else "BIA"
            for i in range(3):
                yield period, clients, order[i:] + order[:i]


def reset(cid, indexed):
    execute(cid, f"""
        DROP INDEX IF EXISTS freesia.filter_trial;
        TRUNCATE {TABLE};
        INSERT INTO {TABLE} SELECT * FROM replay_seed ORDER BY api_time,id;
        VACUUM (ANALYZE) {TABLE};
    """)
    build = build_index(cid, "time", DEFINITION) if indexed else None
    execute(cid, "CHECKPOINT")
    return build


def replay(cid, period, clients, phase, account, org, *, table=TABLE):
    if table not in (TABLE, "freesia.seal_log"):
        raise ValueError("Unexpected benchmark write target")
    size = {"warm": 2000, "timed": 8000}[phase]
    # One failure per period. Rotate its position so it does not always
    # land on the same client when the period is a multiple of the writer count.
    sql = rf"""\set iteration :iteration + 1
\set n (:iteration - 1) * {clients} + :client_id
\set failed CASE WHEN (:n % {period}) = ((:n / {period} + 42) % {period}) THEN 1 ELSE 0 END
\set status 200 + 300 * :failed
\set outcome 1 - :failed
INSERT INTO {table} (creator_id,creator_name,account_id,username,organization_id,
    session_id,trace_id,client_ip,user_agent,api_time,request_method,request_uri,
    http_status,business_code,result,cost_time_ms,request_size,response_size)
VALUES ('{account}','bench_1','{account}','bench_1','{org}',
    '{phase}-' || :client_id::integer,md5('{phase}-' || :n::integer),'192.0.2.1',
    'Freesia fixture/' || repeat('x',90),clock_timestamp(),'GET','/api/account/list',
    :status,:status,:outcome,23,512,16384);
"""
    start = read(cid, "SELECT pg_current_wal_insert_lsn()")
    output = docker("exec", "-i", "-e", "LC_ALL=C", "-e",
                    "PGOPTIONS=-c statement_timeout=15000 -c lock_timeout=5000",
                    cid, "sh", "-ec", PREPARED_WRITES, "write", DATABASE, str(clients),
                    "2", str(size // clients), sql=sql)
    sample = parse(output, clients, size // clients)
    wal = int(read(cid, f"SELECT pg_wal_lsn_diff(pg_current_wal_insert_lsn(), '{start}')"))
    # Reconcile every committed event against its intended client and outcome.
    receipts = read(cid, f"""
        WITH expected AS (
            SELECT md5('{phase}-' || n) trace_id, '{phase}-' || (n%{clients}) session_id,
                   (n%{period}<>(n/{period}+42)%{period})::int result
            FROM generate_series(0,{size-1}) n
        )
        SELECT count(*),count(DISTINCT trace_id),count(*) FILTER (WHERE result=0)
        FROM expected JOIN {table} USING(trace_id,session_id,result)
        WHERE http_status=500-300*result AND business_code=http_status AND account_id='{account}'
    """)
    if wal <= 0 or receipts != f"{size}|{size}|{size//period}":
        raise RuntimeError("Write receipt or WAL mismatch")
    return dict(sample, failed_events=size // period, wal_bytes=wal)


def compare(arms):
    a, b, i = (arms[key]["timed"]["tps"] for key in "ABI")
    return dict(stable=0.95 * a <= b <= 1.05 * a, within_budget=i >= 0.95 * max(a, b),
                baseline_pct=100 * (b / a - 1), vs_a_pct=100 * (i / a - 1), vs_b_pct=100 * (i / b - 1))


def collect(cid, report, path):
    account, org = map(UUID, read(cid, """
        SELECT id,organization_id FROM freesia.sys_account WHERE username='bench_1' AND NOT enabled
    """).split("|"))
    execute(cid, f"CREATE TABLE replay_seed AS SELECT * FROM {TABLE}")
    for period, clients, order in schedule():
        arms = {}
        trial = dict(period=period, clients=clients, order=order, arms=arms)
        report["trials"].append(trial)
        for key in order:
            report["pending"] = key
            save(path, report)
            arm = arms[key] = dict(build=reset(cid, key == "I"))
            for phase in ("warm", "timed"):
                arm[phase] = replay(cid, period, clients, phase, account, org)
            totals = read(cid, f"""
                SELECT count(*),count(DISTINCT trace_id),count(*) FILTER (WHERE result=0)
                FROM {TABLE}
            """)
            if totals != f"20000|20000|{10 + 10000 // period}":
                raise RuntimeError("Unexpected final table")
            del report["pending"]
            save(path, report)
        trial["comparison"] = compare(arms)
        print(period, clients, order, trial["comparison"], flush=True)


def main(argv=None):
    argparse.ArgumentParser(description=__doc__, allow_abbrev=False).parse_args(argv)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-failure-index-writes.json"
    print(f"Write report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), trials=[])
    save(path, report)
    with cluster() as (run, cid):
        manifest = load_fixture(run, cid, parameters("10k"), "en", "after")
        report["dataset"] = manifest
        report["environment"] = preflight(cid, run, manifest, "logs")
        collect(cid, report, path)
        if provenance() != report["runner"]:
            raise RuntimeError("Benchmark inputs changed")
    report["complete"] = True
    save(path, report)
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    main()
