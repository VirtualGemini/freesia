"""One fixed-work pgbench round; never infer throughput from host wall time."""

import math
import re

from database import DATABASE, docker

# Each process owns its logs. Capture stdout and transaction logs separately
# from stderr. No sampled logging, retries, connection churn or pgbench vacuum.
SCRIPT = """
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
cd "$dir"
stats() {
    if [ -r /sys/fs/cgroup/cpu.stat ]; then
        cat /sys/fs/cgroup/cpu.stat
        for field in memory.current memory.peak; do
            if [ -r "/sys/fs/cgroup/$field" ]; then
                echo "$field $(cat /sys/fs/cgroup/$field)"
            fi
        done
    fi
    echo ---
}
stats
db=$1 clients=$2 threads=$3 transactions=$4
shift 4
timeout 900 pgbench -n -M simple "$@" --exit-on-abort -h /var/run/postgresql \
    -U "$db" -c "$clients" -j "$threads" -t "$transactions" -l -f - "$db"
echo ---
stats
cat pgbench_log.*
"""


def parse(output, clients, transactions, *, paced=False):
    before, summary, after, raw = output.split("---\n")
    start = dict(line.split() for line in before.splitlines())
    end = dict(line.split() for line in after.splitlines())
    n = clients * transactions
    if (f"number of transactions actually processed: {n}/{n}" not in summary.splitlines()
            or not re.search(r"^number of failed transactions: 0 ", summary, re.M)):
        raise ValueError("pgbench did not complete all transactions")
    tps = re.search(r"^tps = ([0-9.]+) \(without initial connection time\)$", summary, re.M)
    if not tps or float(tps[1]) <= 0:
        raise ValueError("Missing or invalid pgbench throughput")

    seen = set()
    durations = []
    max_lag = 0
    for line in raw.splitlines():
        client, sequence, micros, script, _, _, *extra = map(int, line.split())
        if len(extra) != int(paced):
            raise ValueError("Unexpected pgbench log format")
        if paced:
            # Rate-limited pgbench measures from the scheduled start, not dispatch.
            lag, = extra
            if lag < 0:
                raise ValueError("Negative schedule lag")
            max_lag = max(max_lag, lag)
            micros -= lag
        if (not 0 <= client < clients or not 1 <= sequence <= transactions
                or script != 0 or micros < 0 or (client, sequence) in seen):
            raise ValueError("Unexpected transaction log entry")
        seen.add((client, sequence))
        durations.append(micros)
    if len(durations) != n:
        raise ValueError("Incomplete transaction log")
    durations.sort()

    def percentile(p):
        return durations[math.ceil(p * n / 100) - 1] / 1000

    resources = {}
    for name in ("usage_usec", "throttled_usec"):
        if name in start and name in end:
            resources[name] = int(end[name]) - int(start[name])
    if "memory.current" in end:
        resources["memory_end_bytes"] = int(end["memory.current"])
    if "memory.peak" in end:
        resources["lifetime_memory_peak_bytes"] = int(end["memory.peak"])
    result = dict(samples=n, errors=0, cgroup=resources, zero_us=durations.count(0),
                  tps=float(tps[1]), p50_ms=percentile(50),
                  p95_ms=percentile(95) if n >= 100 else None,
                  p99_ms=percentile(99) if n >= 1000 else None, max_ms=durations[-1] / 1000)
    if paced:
        result["max_lag_ms"] = max_lag / 1000
    return result


def measure(cid, sql, clients, transactions, *, rate=None):
    options = () if rate is None else ("-R", str(rate), "--random-seed=42")
    output = docker("exec", "-i", "-e", "LC_ALL=C", "-e",
                    "PGOPTIONS=-c default_transaction_read_only=on -c statement_timeout=150000",
                    cid, "sh", "-ec", SCRIPT, "round", DATABASE, str(clients),
                    str(min(2, clients)), str(transactions), *options, sql=sql + ";\n")
    return parse(output, clients, transactions, paced=rate is not None)
