"""Windowed diagnostics for a disposable, instrumented HTTP stack only."""

import json
import math
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager, nullcontext
from threading import Event

from database import docker
from queries import read

# Count reads of the singleton table, never infer bind values from normalized SQL.
# Keep the observer's own query out of the match and never export statement text.
BRAND = r"""
    SELECT count(*), coalesce(sum(calls),0), coalesce(sum(rows),0),
           coalesce(sum(shared_blks_hit),0), coalesce(sum(shared_blks_read),0),
           coalesce(sum(total_exec_time),0), (SELECT dealloc FROM pg_stat_statements_info)
    FROM pg_stat_statements
    WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database()) AND toplevel
      AND query NOT ILIKE '%pg_stat_statements%'
      AND query ~* '^\s*select\s' AND query ~* '\mfrom\s+freesia\.sys_brand\M'
"""


def brand(pg):
    shapes, calls, rows, hits, reads, elapsed, evictions = read(pg, BRAND).split("|")
    if int(shapes) != 1 or int(calls) != int(rows) or int(evictions):
        raise RuntimeError("Expected one observed singleton SELECT, one row per call and no evictions")
    return dict(calls=int(calls), shared_hits=int(hits), shared_reads=int(reads), execution_ms=float(elapsed))


def delta(start, end):
    difference = {key: end[key] - value for key, value in start.items()}
    if any(not math.isfinite(n) or n < 0 for n in difference.values()):
        raise RuntimeError("Invalid or reset observation")
    return difference


def timer(app, name):
    raw = docker("exec", app, "wget", "-q", "-T", "3", "-O", "-",
                 f"http://127.0.0.1:8080/actuator/metrics/{name}")
    metric = json.loads(raw)
    if metric["name"] != name or metric["baseUnit"] != "seconds":
        raise RuntimeError(f"Unexpected timer: {name}")
    values = {m["statistic"]: m["value"] for m in metric["measurements"]}
    return dict(count=int(values["COUNT"]), total_ms=1000 * values["TOTAL_TIME"])


def sample_locks(pg, stop):
    polls = active = waiting = 0
    oldest = None
    while not stop.is_set():
        counts = read(pg, """
            SELECT count(*) FILTER (WHERE state='active'),
                   count(*) FILTER (WHERE state='active' AND wait_event_type='Lock'),
                   max(extract(epoch FROM clock_timestamp() - xact_start) * 1000)
            FROM pg_stat_activity WHERE datname=current_database() AND client_addr IS NOT NULL
                AND backend_type='client backend'
        """)
        sessions, blocked, age = counts.split("|")
        if age:
            oldest = max(oldest or 0, float(age))
        polls += 1
        active += int(sessions)
        waiting += int(blocked)
        stop.wait(.1)
    return dict(polls=polls, active_samples=active, lock_samples=waiting if active else None,
                max_observed_transaction_ms=oldest)


@contextmanager
def observe(services, trial, *, hot):
    pg, app = services["postgres"], services["admin"]
    pool = timer(app, "hikaricp.connections.acquire")
    if hot:
        pauses = timer(app, "jvm.gc.pause")
        initial = brand(pg)
    stop = Event()
    with ThreadPoolExecutor(max_workers=1) as workers:
        waits = workers.submit(sample_locks, pg, stop)
        try:
            yield
        finally:
            stop.set()
        trial["postgres_activity"] = waits.result()
    if hot:
        trial["brand_global"] = delta(initial, brand(pg))
        trial["gc_pause"] = delta(pauses, timer(app, "jvm.gc.pause"))
    trial["pool_acquire"] = delta(pool, timer(app, "hikaricp.connections.acquire"))


def counters(services):
    result = {}
    for name, cid in services.items():
        values = docker("exec", cid, "sh", "-c", """
            cd /sys/fs/cgroup || exit 0
            if test -r cpu.stat; then cat cpu.stat; fi
            if test -r memory.peak; then echo peak $(cat memory.peak); fi
        """)
        result[name] = {key: int(value) for key, value in (line.split() for line in values.splitlines())}
    return result


def resources(before, after):
    result = {}
    for name, end in after.items():
        start = before[name]
        result[name] = {key: end[key] - start[key] for key in ("usage_usec", "throttled_usec")
                        if key in end and key in start}
        if "peak" in end:
            result[name]["lifetime_memory_peak_bytes"] = end["peak"]
    return result


@contextmanager
def window(services, trial, *, observe_db, hot=False):
    before = counters(services)
    with observe(services, trial, hot=hot) if observe_db else nullcontext():
        yield
    trial["cgroup"] = resources(before, counters(services))
