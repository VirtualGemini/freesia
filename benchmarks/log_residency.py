"""Compare buffer budgets on one disposable, maintained API log fixture."""

import argparse
import hashlib
import json
import math
import secrets
import shutil
import signal
import sys
from itertools import product
from statistics import median

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, docker, execute, wait_ready
from http_cases import filters_for
from log_costs import MODES, shared_blocks
from log_maintenance import fingerprint
from log_page_probe import TARGETS, offsets, reference
from log_plans import prepare, statements
from plan_visits import count_node, nodes
from queries import fixture_keys, read
from reports_io import REPORTS, ROUNDS, save
from sql_runner import preflight

ORDER = (2, 16, 16, 2)
CASES = TARGETS + ("recent", "hot")
CALLS = 40
FIXED = dict(track_io_timing="on", max_parallel_workers_per_gather="0", wal_buffers="1MB", autovacuum="off")
# Fixed path inside the offline container. Include the local psql client and
# background work, but not docker exec, the plan probe or connection startup.
STAMP = """
SELECT json_build_object('wall', extract(epoch FROM clock_timestamp()) * 1000000,
    'cpu', pg_read_file('/sys/fs/cgroup/cpu.stat'));
"""


def inputs(cid, rows):
    filters = filters_for(cid)
    _, _, at, key = fixture_keys(cid)
    position = dict(offsets(rows), hot=0)
    result = {}
    for case in CASES:
        skip = position[case]
        data, total = reference(cid, case, skip, rows)
        if total != (rows if case in TARGETS else rows // 5):
            raise RuntimeError("Unexpected fixture count")
        cursor = (at.isoformat() + "+00:00", str(key)) if case == "cursor" else None
        parts, binds = statements(filters.get(case, {}), skip, total, cursor)
        statement, call = prepare(parts["full"], binds)
        result[case] = dict(statement=statement, call=call, total=total, length=min(21, total - skip),
                            csv_sha256=hashlib.sha256(data.encode()).hexdigest())
    return result


def restart(cid, budget):
    if type(budget) is not int or budget not in ORDER:
        raise ValueError("Unexpected buffer budget")
    execute(cid, f"ALTER SYSTEM SET shared_buffers='{budget}MB'")
    docker("restart", cid)
    wait_ready(cid)
    expected = dict(FIXED, shared_buffers=f"{budget}MB", listen_addresses="")
    keys = ", ".join(f"'{k}'" for k in expected)
    settings = read(cid, f"""
        SELECT json_object_agg(name, current_setting(name)) FROM pg_settings WHERE name IN ({keys})
    """)
    if json.loads(settings) != expected:
        raise RuntimeError("Unexpected PostgreSQL configuration")


def batch(start, end):
    def counters(stamp):
        values = dict(line.split() for line in stamp["cpu"].splitlines())
        return stamp["wall"], int(values["usage_usec"]), int(values["throttled_usec"])

    wall, cpu, throttle = (b - a for a, b in zip(counters(start), counters(end)))
    if not (math.isfinite(wall) and wall > 0 and cpu > 0 and throttle >= 0):
        raise ValueError("Invalid batch counters")
    return dict(wall_ms=wall / 1000, cpu_ms=cpu / 1000, throttled_us=throttle)


def sample(explain, length, start, end):
    root = explain["Plan"]
    if root["Actual Rows"] != length or root["Actual Loops"] != 1:
        raise ValueError("Unexpected full page")
    count = count_node(root, reuse=False, rows=length)
    hits, reads = shared_blocks(root)
    count_hits, count_reads = shared_blocks(count)
    io = root["Shared I/O Read Time"]
    if count_hits > hits or count_reads > reads or not math.isfinite(io) or io < 0:
        raise ValueError("Inconsistent shared reads")
    return dict(explain=explain, visits=hits + reads, reads=reads, count_reads=count_reads,
                read_ms=io, **batch(start, end))


def measure(cid, query, mode):
    if mode not in MODES:
        raise ValueError("Unexpected plan mode")
    call = query["call"] + ";\n"
    # Warm once with the complete projection. Then keep the same prepared
    # statement alive for plan snapshots and separate uninstrumented batches.
    block = rf"""
        \echo ROUND
        EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) {call}
        {STAMP}
        \o /dev/null
        {call * CALLS}
        \o
        {STAMP}
    """
    output = read(cid, rf"""
        SET plan_cache_mode=force_{mode}_plan;
        {query['statement']};
        \pset format csv
        \pset tuples_only off
        {call}
        \pset format unaligned
        \pset tuples_only on
        {block * ROUNDS}
        SELECT custom_plans, generic_plans FROM pg_prepared_statements WHERE name='probe';
    """)
    output, counters = output.rsplit("\n", 1)
    expected = 1 + ROUNDS * (CALLS + 1)
    if counters != {"custom": f"{expected}|0", "generic": f"0|{expected}"}[mode]:
        raise ValueError("Unexpected execution count or plan mode")
    data, *rounds = output.split("\nROUND\n")
    if len(rounds) != ROUNDS or hashlib.sha256(data.encode()).hexdigest() != query["csv_sha256"]:
        raise ValueError("Incomplete rounds or invalid projection, order or total")
    results = []
    for raw in rounds:
        plan, start, end = raw.rsplit("\n", 2)
        explain, = json.loads(plan)
        results.append(sample(explain, query["length"], json.loads(start), json.loads(end)))
    return results


def shape(root):
    keys = ("Node Type", "Relation Name", "Index Name", "Scan Direction", "Join Type", "Subplan Name",
            "Sort Key", "Index Cond", "Filter", "Actual Rows", "Actual Loops", "Heap Fetches",
            "Workers Planned", "Workers Launched")
    return [(len(n.get("Plans", [])), *(n.get(k) for k in keys)) for n in nodes(root)]


def compare(arms):
    if len(arms) != 4 or any(len(a) != ROUNDS for a in arms):
        raise ValueError("Incomplete buffer comparison")
    reference_shape = shape(arms[0][0]["explain"]["Plan"])
    for arm in arms:
        for item in arm:
            root = item["explain"]["Plan"]
            if (item["throttled_us"] or root["Temp Read Blocks"] or root["Temp Written Blocks"]
                    or shape(root) != reference_shape or any(n.get("Workers Launched") for n in nodes(root))):
                return dict(matched=False)
    medians = [{key: median(r[key] for r in arm)
                for key in ("reads", "count_reads", "visits", "read_ms", "cpu_ms", "wall_ms")} for arm in arms]
    pairs = [(medians[0], medians[1]), (medians[3], medians[2])]
    return dict(matched=True, medians=medians,
                separated=all(a["reads"] > 0 and b["reads"] * 5 <= a["reads"] for a, b in pairs),
                cheaper=all(b[k] * 10 <= a[k] * 9 for a, b in pairs for k in ("cpu_ms", "wall_ms")),
                regression=any(all(b[k] * 10 > a[k] * 11 for a, b in pairs) for k in ("cpu_ms", "wall_ms")),
                fewer_visits=all(b["visits"] * 10 <= a["visits"] * 7 for a, b in pairs))


def collect(run, cid, report, path):
    manifest = report["dataset"]
    rows = manifest["api"]["rows"]
    env = preflight(cid, run, manifest, "logs")
    if (env["cpus"], env["memory_bytes"]) != (2, 768 * 1024**2):
        raise RuntimeError("Unexpected container limits")
    if rows == 100_000 and not all(min(ORDER) < env["index_bytes"][index] / 1024**2 < max(ORDER)
                                   for index in ("ix_api_log_time", "ix_api_log_org")):
        raise RuntimeError("Budgets do not bracket measured indexes")
    report.update(environment=env, data=fingerprint(cid), inputs=inputs(cid, rows))
    # Freeze maintenance and serial execution. Otherwise PostgreSQL sizes WAL
    # buffers from shared_buffers, introducing another variable.
    execute(cid, "\n".join(f"ALTER SYSTEM SET {key}='{value}';" for key, value in FIXED.items()))
    report["fixed_settings"] = FIXED
    for index, budget in enumerate(ORDER):
        report["pending"] = dict(index=index)
        restart(cid, budget)
        live = preflight(cid, run, manifest, "logs")
        expected = dict(env, settings=dict(env["settings"], shared_buffers=f"{budget}MB",
                                           max_parallel_workers_per_gather="0"))
        if live != expected:
            raise RuntimeError("Fixture environment drift")
        arm = dict(environment=live, results={})
        report["arms"].append(arm)
        for case, query in report["inputs"].items():
            for mode in MODES:
                name = f"{case}.{mode}"
                report["pending"]["name"] = name
                arm["results"][name] = measure(cid, query, mode)
        arm["data"] = fingerprint(cid)
        if arm["data"] != report["data"]:
            raise RuntimeError("Unmatched log contents")
        print(f"Arm {index + 1}: {budget} MiB", flush=True)
        save(path, report)
    report["comparisons"] = {}
    for case, mode in product(CASES, MODES):
        name = f"{case}.{mode}"
        report["comparisons"][name] = compare([arm["results"][name] for arm in report["arms"]])
    del report["pending"]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-log-residency.json"
    print(f"Buffer report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), order_mib=ORDER, calls=CALLS, arms=[])
    save(path, report)
    try:
        with cluster() as (run, cid):
            report["dataset"] = load_fixture(run, cid, params, args.language, "after")
            collect(run, cid, report, path)
        if provenance() != report["runner"]:
            raise RuntimeError("Benchmark inputs changed")
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__)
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
