"""One bounded partition trial; no application DSN, persistent cluster or capacity verdict."""

import argparse
import json
import re
import secrets
import signal
import time
from uuid import UUID

from benchmark import interrupt, load_fixture, parameters, provenance
from database import cluster, execute
from failure_index_writes import compare, replay, schedule
from http_cases import WINDOW, filters_for
from log_plans import execute_plan, prepare
from log_seal import ACTIVE, COLD, PARENT, install, listing
from pgbench import measure
from queries import TABLE, fixture_keys, read
from reports_io import REPORTS, save


def literal(sql, binds):
    # Use the same narrow, typed fixture allowlist as the prepared plan checks.
    # No fixture value may contain a comma or a pgbench meta-command.
    statement, call = prepare(sql, binds)
    values = call.removeprefix("EXECUTE probe(").removesuffix(")").split(",")
    return re.sub(r"\$(\d+)", lambda m: values[int(m[1]) - 1], statement.split(" AS ", 1)[1])


def setup(cid, run, scale):
    manifest = load_fixture(run, cid, parameters(scale), "en", "after")
    started = time.monotonic()
    install(cid)
    elapsed = time.monotonic() - started
    stats = json.loads(read(cid, f"""
        SELECT json_build_object(
            'active',(SELECT count(*) FROM {ACTIVE}), 'sealed',sum(n), 'groups',count(*),
            'source_bytes',pg_total_relation_size('{TABLE}'),
            'partition_bytes',(SELECT sum(pg_total_relation_size(relid))
                               FROM pg_partition_tree('{PARENT}') WHERE isleaf),
            'summary_bytes',pg_total_relation_size('freesia.seal_groups')
                            + pg_total_relation_size('freesia.seal_state'))
        FROM freesia.seal_groups
    """))
    if stats["active"] + stats["sealed"] != parameters(scale)["rows"]:
        raise RuntimeError("Invalid coverage")
    return dict(dataset=manifest, copy_seal_vacuum_seconds=elapsed, **stats)


def reads(cid, report, path):
    _, _, at, key = fixture_keys(cid)
    cursor = (at.isoformat() + "+00:00", str(key))
    filters = filters_for(cid)
    for case in ("latest", "cursor", "rare", "textMiss", "textMatch", "recent", "hot", "none"):
        a, b, binds = listing({**WINDOW, **filters.get(case, {})}, cursor if case == "cursor" else None)
        item = report["reads"][case] = dict(plans={}, rounds=[])
        queries = {"V1": a, "seal": b}
        reference = None
        for mode in ("custom", "generic"):
            for arm, sql in queries.items():
                rows, _, explain = execute_plan(cid, mode, sql, binds)
                if not rows or (reference is not None and rows != reference):
                    raise RuntimeError(f"Projection, order or total mismatch: {case}/{mode}/{arm}")
                reference = rows
                root = explain["Plan"]
                item["plans"][mode + "_" + arm] = dict(
                    visits=root["Shared Hit Blocks"] + root["Shared Read Blocks"],
                    spill=root["Temp Written Blocks"], explain=explain)
        scripts = {arm: literal(sql, binds) for arm, sql in queries.items()}
        for script in scripts.values():
            measure(cid, script, 8, 1)
        for order in (("V1", "seal"), ("seal", "V1"), ("V1", "seal")):
            pair = {}
            for arm in order:
                pair[arm] = measure(cid, scripts[arm], 8, 125)
            item["rounds"].append(pair)
            save(path, report)
            print(case, "P95 ms", pair["V1"]["p95_ms"], pair["seal"]["p95_ms"], flush=True)


def writes(cid, report, path):
    account, org = map(UUID, read(cid, """
        SELECT id,organization_id FROM freesia.sys_account WHERE username='bench_1' AND NOT enabled
    """).split("|"))
    execute(cid, f"CREATE TABLE replay_seed AS SELECT * FROM {TABLE}")
    # Keep historical data intact. Restore only the mutable leaf on the candidate.
    start = UUID(read(cid, f"SELECT id FROM {ACTIVE} ORDER BY id LIMIT 1"))
    for period, clients, order in schedule():
        if period != 1000:
            continue
        arms = {}
        trial = dict(clients=clients, order=order, arms=arms)
        report["writes"].append(trial)
        for arm in order:
            target, reset, condition = (PARENT, ACTIVE, f"WHERE id>='{start}'") if arm == "I" else (TABLE, TABLE, "")
            execute(cid, f"""
                TRUNCATE {reset};
                INSERT INTO {reset} SELECT * FROM replay_seed {condition} ORDER BY api_time,id;
                VACUUM (ANALYZE) {reset};
                CHECKPOINT;
            """)
            arms[arm] = {}
            for phase in ("warm", "timed"):
                arms[arm][phase] = replay(cid, period, clients, phase, account, org, table=target)
            if read(cid, f"SELECT count(*),count(DISTINCT trace_id),count(*) FILTER (WHERE result=0) "
                         f"FROM {target}") != "20000|20000|20":
                raise RuntimeError("Invalid post-write cardinality")
            if read(cid, "SELECT count(*) FROM freesia.seal_state WHERE valid") != str(len(COLD)):
                raise RuntimeError("Active insert invalidated a historical leaf")
            save(path, report)
        trial["comparison"] = compare(arms)
        print(clients, order, trial["comparison"], flush=True)
        save(path, report)


def main(argv=None):
    argparse.ArgumentParser(description=__doc__, allow_abbrev=False).parse_args(argv)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-seal.json"
    print(path, flush=True)
    report = dict(complete=False, runner=provenance(), reads={}, writes=[])
    save(path, report)
    for name, scale, collect in (("read", "100k", reads), ("write", "10k", writes)):
        with cluster() as (run, cid):
            report[name] = setup(cid, run, scale)
            save(path, report)
            collect(cid, report, path)
    if provenance() != report["runner"]:
        raise RuntimeError("Inputs changed")
    report["complete"] = True
    report["write_gate"] = all(t["comparison"]["stable"] and t["comparison"]["within_budget"]
                               for t in report["writes"]) and len(report["writes"]) == 6
    save(path, report)
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    main()
