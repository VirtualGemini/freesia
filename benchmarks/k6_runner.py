"""Run the pinned k6 client in the private network and admit only complete trials."""

import json
import math
import time

from benchmark import HERE
from database import docker
from queries import read

# Match the single-CPU generator budget during stepped runs, including
# initialization of all per-window submetrics.
STEP_PROCS = 1


def install(cid):
    for file in ("api.ts", "hot.ts", "mail.ts", "preflight.ts", "trial.ts", "steps.ts", "mixed.ts"):
        docker("exec", "-i", cid, "sh", "-ec", "cat >/tmp/" + file,
               sql=(HERE / "k6" / file).read_text())


def run_k6(cid, config, script):
    # Keep credentials and raw responses out of Docker inspect, logs and reports.
    command = """
        umask 077
        trap 'rm -f /tmp/input.json /tmp/receipts' EXIT
        cat >/tmp/input.json
        timeout 1200 k6 run -q --no-usage-report --address '' --log-format raw "$@"
        if [ -f /tmp/receipts ]; then echo; cat /tmp/receipts; fi
    """
    flags = ("--summary-mode=disabled", "--log-output=stdout") if script == "preflight" else ()
    if script == "mixed" and config.get("writerPassword"):
        flags = ("--console-output=/tmp/receipts",)
    env = ("-e", f"GOMAXPROCS={STEP_PROCS}") if config.get("steps") else ()
    return docker("exec", "-i", *env, cid, "sh", "-ec", command, "run", *flags, "/tmp/" + script + ".ts",
                  sql=json.dumps(config))


def invoke(cid, config, preflight=False):
    output = run_k6(cid, config, "preflight" if preflight else "trial")
    if preflight:
        if output != "preflight-ok":
            raise RuntimeError("HTTP preflight failed: login, grants or query contract")
        return
    return summary(json.loads(output), config["clients"] * config["transactions"])


def duration_limit(counts, expected, clients):
    """Only a partial per-VU round with a complete accounting of started work."""
    duration = counts.get("duration_ms")
    return (type(duration) in (int, float) and 900_000 <= duration < 1_200_000
            and all(type(counts.get(k)) is int for k in ("iterations", "started", "dropped", "errors", "expected"))
            and counts["expected"] == expected and counts["errors"] == 0
            and 0 < counts["iterations"] < expected and counts["dropped"] >= 0
            and counts["started"] + counts["dropped"] == expected
            and 0 <= counts["started"] - counts["iterations"] <= clients)


class InvalidTrial(ValueError):
    def __init__(self, raw, expected):
        super().__init__("Invalid, missing or dropped HTTP iterations")
        self.counts = dict(expected=expected, **{key: raw[key] for key in ("iterations", "errors", "dropped")
                                                if type(raw.get(key)) is int})

        self.timeout = None
        times = raw.get("latency") or {}
        duration = raw.get("duration_ms")
        if (type(times.get("count")) is int and times["count"] == raw.get("iterations")
                and valid_times(raw) and type(duration) in (int, float) and raw["elapsed"] <= duration):
            self.timeout = dict(self.counts, started=raw.get("started"), duration_ms=duration)


def valid_times(raw):
    times = raw.get("latency") or {}
    median, p95, p99, maximum = (times.get(k) for k in ("p(50)", "p(95)", "p(99)", "max"))
    elapsed = raw.get("elapsed")
    return (all(type(n) in (int, float) for n in (elapsed, median, p95, p99, maximum))
            and 0 < elapsed < math.inf and 0 < median <= p95 <= p99 <= maximum < math.inf)


def summary(raw, expected):
    times = raw.get("latency") or {}
    counts = (raw.get("started"), raw.get("iterations"), times.get("count"), raw.get("dropped"), raw.get("errors"))
    if not all(type(n) is int for n in counts) or counts != (expected, expected, expected, 0, 0):
        raise InvalidTrial(raw, expected)
    if not valid_times(raw):
        raise ValueError("Invalid HTTP timings")
    elapsed = raw["elapsed"]
    median, p95, p99, maximum = (times[k] for k in ("p(50)", "p(95)", "p(99)", "max"))
    return dict(samples=expected, errors=0, dropped=0, elapsed_ms=elapsed,
                requests_per_second=1000 * expected / elapsed, p50_ms=median,
                p95_ms=p95 if expected >= 100 else None, p99_ms=p99 if expected >= 1000 else None,
                max_ms=maximum)


def audit(pg, number, expected, *, drain=False):
    # ApiLogCaptureFilter excludes /log/ routes. Filtered reads and details
    # instead commit a synchronous operation audit for every successful request.
    sql = f"""
        SELECT count(*), count(DISTINCT trace_id),
               count(*) FILTER (WHERE action='system:log:api:query' AND result=1
                                AND username='fixture-reader' AND actor_id IS NOT NULL)
        FROM freesia.sys_operation_log
        WHERE occurred_at >= '2026-01-01' AND user_agent='Trial/{int(number)}'
    """
    # k6 may stop while the server is still executing the last request per VU.
    # Require the synchronous audit of every start before warming another case.
    deadline = time.monotonic() + 150
    while True:
        counts = list(map(int, read(pg, sql).split("|")))
        if counts == [expected] * 3:
            return expected
        if not drain or counts != [counts[0]] * 3 or counts[0] >= expected or time.monotonic() >= deadline:
            raise RuntimeError(f"Audit count mismatch: expected {expected}, found {counts}")
        time.sleep(.5)


def access_audit(pg, path, number, expected, *, anonymous=False, serial=False):
    # Access logs are asynchronous, unlike the synchronous operation audits on log queries.
    actor = "account_id IS NULL" if anonymous else "account_id IS NOT NULL AND username='fixture-reader'"
    sql = f"""
        SELECT count(*), count(DISTINCT trace_id),
               count(*) FILTER (WHERE request_method='GET' AND request_uri='/api{path.split('?')[0]}'
                    AND http_status=200 AND business_code=200 AND result=1 AND {actor})
        FROM freesia.sys_api_log
        WHERE api_time >= '2026-01-01' AND user_agent='{"Probe" if serial else "Trial"}/{int(number)}'
    """
    deadline = time.monotonic() + 10
    while True:
        counts = list(map(int, read(pg, sql).split("|")))
        if counts == [expected] * 3:
            return expected
        if counts[0] >= expected or time.monotonic() >= deadline:
            raise RuntimeError(f"Access audit mismatch: expected {expected}, found {counts}")
        time.sleep(.1)
