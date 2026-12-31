"""Compare recorded URI plans and SQL rounds offline, without executing the saved SQL."""

import argparse
import json
import math
from pathlib import Path

from filter_queries import TERMS, comparisons
from filter_runner import INDEXES
from plan_visits import count_visits, nodes, visits
from queries import TABLE
from reports_io import ROUNDS


def matched_trials(report):
    if (report["group"] != "uri" or report["complete"] is not True or "failure" in report
            or report["rounds"] != ROUNDS or report["clients"] not in (1, 8)
            or not 1 <= report["transactions_per_client"] <= 125):
        raise ValueError("Expected a complete URI comparison")
    base, indexed = report["trials"]
    ddl = f"CREATE INDEX filter_trial ON {TABLE} {INDEXES['uri']['trigram']}"
    if (base["index"] != "v1" or "build" in base or indexed["index"] != "trigram"
            or indexed["build"]["ddl"] != ddl):
        raise ValueError("Unexpected URI index trials")
    a, b = base["dataset"], indexed["dataset"]
    fields = ("parameters", "api", "image", "postgres", "language", "dataset_sha256", "page_sha256",
              "checks", "commit", "inputs_dirty", "index_build")
    if (a["run"] == b["run"] or any(a[k] != b[k] for k in fields) or a["index_build"] != "after"
            or not a["checks"] or not all(a["checks"].values()) or not a["api"]["consistent"]
            or a["api"]["rows"] not in (10_000, 100_000) or a["parameters"]["rows"] != a["api"]["rows"]):
        raise ValueError("Unmatched URI fixtures")
    left, right = base["baseline_environment"], indexed["baseline_environment"]
    if (any(left[k] != right[k] for k in ("cpus", "memory_bytes", "settings", "pgbench"))
            or not left["index_bytes"] or set(left["index_bytes"]) != set(right["index_bytes"])
            or "filter_trial" in left["index_bytes"]):
        raise ValueError("Unmatched baseline environments")
    return base, indexed


def plan_cost(root, total, indexed):
    rows = min(total, 21)
    count = count_visits(root, reuse=True, rows=rows)
    page, = (n for n in nodes(root) if n.get("Subplan Name") == "CTE page_rows")
    full, = (n for n in nodes(root) if n["Node Type"] == "Aggregate"
             and n.get("Parent Relationship") == "InitPlan")
    if (root["Actual Loops"] != 1 or root["Actual Rows"] != max(rows, 1)
            or visits(page) <= 0 or count < 0 or visits(page) + count > visits(root)):
        raise ValueError("Inconsistent URI plan counters")

    # A never-executed count can still contain a bitmap index scan.
    scans = [n for n in nodes(root) if n.get("Index Name") == "filter_trial"]
    if scans and not indexed:
        raise ValueError("Trial index in baseline")
    used = []
    for scan in scans:
        if not scan["Actual Loops"]:
            continue
        branch, = (name for name, subtree in (("page", page), ("count", full))
                   if any(n is scan for n in nodes(subtree)))
        if branch == "count" and not count:
            raise ValueError("Index used inside skipped count")
        used.append(branch)
    temp = root["Temp Read Blocks"], root["Temp Written Blocks"]
    if min(temp) < 0:
        raise ValueError("Invalid temporary block counters")
    return f"{visits(root):,} ({visits(page):,} / {count:,})", " + ".join(used) or "none", temp


def percentiles(rounds, samples):
    if len(rounds) != ROUNDS:
        raise ValueError("Missing SQL rounds")
    values = []
    for r in rounds:
        p95 = r["p95_ms"]
        if (r["samples"] != samples or r["errors"] != 0 or (p95 is not None) != (samples >= 100)
                or (p95 is not None and not 0 <= r["p50_ms"] <= p95 <= r["max_ms"] < math.inf)):
            raise ValueError("Inconsistent SQL round")
        values.append("n/a" if p95 is None else f"{p95:.3f}")
    return " / ".join(values)


def read_table(base, indexed, samples):
    size = base["dataset"]["api"]["rows"]
    # generate.sql assigns brand first (every 20th), then role (remaining multiples of three).
    brand, role = size // 20, size // 3 - size // 60
    totals = dict(miss=0, all=size, anonymous=brand, short=role, long=size - brand - role)
    sql = comparisons("uri")
    cells = {}
    for trial in (base, indexed):
        gin = trial is indexed
        pending = {(case, variant) for case in TERMS for variant in sql[case] if not gin or variant == "pattern"}
        for item in trial["results"]:
            case, variant = item["case"], item["variant"]
            if ((case, variant) not in pending or item["sql"] != sql[case][variant]
                    or item["total"] != totals[case]):
                raise ValueError("Unexpected URI probe")
            pending.remove((case, variant))
            cost, used, (reads, writes) = plan_cost(item["explain"]["Plan"], totals[case], gin)
            p95 = percentiles(item["rounds"], samples)
            arm = "LIKE + GIN" if gin else "LIKE" if variant == "pattern" else "strpos"
            cells[case, arm] = (f"| {TERMS[case]} | {totals[case]:,} | {arm} | {cost} | {used} | "
                                f"{reads} / {writes} | {p95} |")
        if pending:
            raise ValueError("Missing URI probes")
    yield "| Term | Matches | SQL | Root (page / count) | GIN used | Temp R/W | SQL P95 by round (ms) |"
    yield "| --- | ---: | --- | ---: | --- | ---: | ---: |"
    for case in TERMS:
        for arm in ("strpos", "LIKE", "LIKE + GIN"):
            yield cells[case, arm]


def replay(batch):
    rate = batch["rows_per_second"]
    duration = batch["elapsed_ms"]
    if (batch["rows"] != 10_000 or not 0 < duration < math.inf or batch["wal_bytes"] <= 0
            or not math.isclose(rate, 10_000_000 / duration)):
        raise ValueError("Inconsistent replay batch")
    return rate, batch["wal_bytes"]


def write_table(base, indexed):
    build = indexed["build"]
    if (not 0 < build["elapsed_ms"] < math.inf or build["bytes"] <= 0 or build["wal_bytes"] <= 0
            or "ShareLock" not in build["locks"]):
        raise ValueError("Incomplete GIN build evidence")
    if any(len(t["writes"]) != ROUNDS for t in (base, indexed)):
        raise ValueError("Missing replay batches")
    yield (f"Build: {build['bytes']:,} bytes, {build['elapsed_ms']} ms, {build['wal_bytes']:,} WAL bytes, "
           f"locks: {', '.join(build['locks'])}.")
    yield ""
    yield "| Batch | V1 rows/s | GIN rows/s | Change | V1 WAL bytes | GIN WAL bytes |"
    yield "| ---: | ---: | ---: | ---: | ---: | ---: |"
    within = old = new = 0
    for i, (a, b) in enumerate(zip(base["writes"], indexed["writes"]), 1):
        before, wal = replay(a)
        after, candidate = replay(b)
        within += after >= 0.95 * before
        old += wal
        new += candidate
        yield (f"| {i} | {before:,.0f} | {after:,.0f} | {after / before - 1:+.2%} | "
               f"{wal:,} | {candidate:,} |")
    yield ""
    yield (f"Throughput loss at most 5%: {within}/{ROUNDS} batches. "
           f"Replay WAL: {old:,} → {new:,} bytes ({new / old - 1:+.2%}).")


def render(report):
    base, indexed = matched_trials(report)
    samples = report["clients"] * report["transactions_per_client"]
    return "\n".join([*read_table(base, indexed, samples), "", *write_table(base, indexed)])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    try:
        print(render(json.loads(args.report.read_text())))
    except (OSError, KeyError, TypeError, ValueError) as error:
        parser.error(f"Cannot compare URI costs: {error}")
