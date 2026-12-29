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


class InvalidTrial(ValueError):
    def __init__(self, raw, expected):
        super().__init__("Invalid, missing or dropped HTTP iterations")
        self.counts = dict(expected=expected, **{key: raw[key] for key in ("iterations", "errors", "dropped")
                                                if type(raw.get(key)) is int})


def summary(raw, expected):
    times = raw["latency"]
    if (raw["iterations"] != expected or times["count"] != expected
            or raw["dropped"] != 0 or raw["errors"] != 0):
        raise InvalidTrial(raw, expected)
    elapsed = raw["elapsed"]
    median, p95, p99, maximum = (times[k] for k in ("p(50)", "p(95)", "p(99)", "max"))
    if (not 0 < elapsed < math.inf or not 0 < median <= p95 <= p99 <= maximum < math.inf):
        raise ValueError("Invalid HTTP timings")
    return dict(samples=expected, errors=0, dropped=0, elapsed_ms=elapsed,
                requests_per_second=1000 * expected / elapsed, p50_ms=median,
                p95_ms=p95 if expected >= 100 else None, p99_ms=p99 if expected >= 1000 else None,
                max_ms=maximum)


def audit(pg, number, expected):
    # ApiLogCaptureFilter excludes /log/ routes. Filtered reads and details
    # instead commit a synchronous operation audit for every successful request.
    sql = f"""
        SELECT count(*), count(DISTINCT trace_id),
               count(*) FILTER (WHERE action='system:log:api:query' AND result=1
                                AND username='fixture-reader' AND actor_id IS NOT NULL)
        FROM freesia.sys_operation_log
        WHERE occurred_at >= '2026-01-01' AND user_agent='Trial/{int(number)}'
    """
    counts = list(map(int, read(pg, sql).split("|")))
    if counts != [expected] * 3:
        raise RuntimeError(f"Audit count mismatch: expected {expected}, found {counts}")
    return expected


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
