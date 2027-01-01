"""Review observed HTTP log rounds offline, without combining runs or certifying capacity."""

import argparse
import json
import math
from pathlib import Path

from http_baseline import FIXTURES, check, diagnose, review
from http_budget import LIMITS_MS


def counter(value, *, minimum=0):
    check(type(value) is int and value >= minimum, "Missing or reset counter")
    return value


def costs(row):
    """Normalize resource deltas by their own denominators, not by k6 wall time."""
    requests = counter(row["samples"], minimum=1)
    pg = row["cgroup"]["postgres"]
    admin = row["cgroup"]["admin"]
    pool = row["pool_acquire"]
    acquisitions = counter(pool["count"], minimum=1)
    elapsed = pool["total_ms"]
    check(type(elapsed) in (float, int) and 0 <= elapsed < math.inf, "Invalid acquisition timer")

    activity = row["postgres_activity"]
    polls = counter(activity["polls"], minimum=1)
    active = counter(activity["active_samples"])
    locks = activity["lock_samples"]
    if active:
        check(counter(locks) <= active, "Inconsistent lock observations")
    else:
        check(locks is None, "Expected unavailable lock samples")

    return dict(pg_ms=counter(pg["usage_usec"]) / (1000 * requests),
                admin_ms=counter(admin["usage_usec"]) / (1000 * requests),
                throttled_us=counter(pg["throttled_usec"]) / requests,
                pool_us=1000 * elapsed / acquisitions, polls=polls, active=active, locks=locks)


def within(row, limits):
    return row["p95_ms"] <= limits[0] and row["p99_ms"] <= limits[1]


def render(report, revision, scale):
    check(report["suite"] == "logs", "Expected the log suite")
    if report["complete"] is True:
        review(report, revision, scale)
        status = "Complete"
    else:
        # Validate the full sequence and interruption accounting before extracting any rows.
        diagnose(report, revision, scale)
        status = "INCOMPLETE: " + report["failure"]["kind"]

    rows = [t for t in report["results"] if "audited" in t]
    slots = len(report["cases"]) * report["rounds"]
    check(rows, "No audited rounds")
    lines = [
        f"### {status} · logs · {scale} · `{revision}`",
        "",
        f"{len(rows)}/{slots} audited rounds. No resource estimates for missing rounds. "
        "Diagnostic only, not an acceptance result.",
        "",
        "| Case | Round | P95 Δ ms | P99 Δ ms | v1 | PG ms | Admin ms | Throttled µs | Pool µs | Polls | Locks / active |",
        "| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: |",
    ]
    for row in rows:
        name = row["case"]
        limits = LIMITS_MS[name]
        verdict = "within" if within(row, limits) else "exceeded"
        c = costs(row)
        locks = "n/a" if not c["active"] else f'{c["locks"]} / {c["active"]}'
        lines.append(f'| {name} | {row["round"]} | {row["p95_ms"] - limits[0]:+.2f} | '
                     f'{row["p99_ms"] - limits[1]:+.2f} | {verdict} | {c["pg_ms"]:.3f} | '
                     f'{c["admin_ms"]:.3f} | {c["throttled_us"]:.3f} | {c["pool_us"]:.2f} | '
                     f'{c["polls"]} | {locks} |')

    lines.extend(["", "Δ = measured minus v1 limit. CPU and PostgreSQL throttling per audited request; "
                  "pool time per acquisition. Locks count sampled waiting sessions, not distinct waits."])
    names = ("hot", "recent")
    groups = [[row for row in rows if row["case"] == name] for name in names]
    if all(len(group) == report["rounds"] for group in groups):
        total = report["dataset"]["api"]["rows"] // 5
        check(all(report["checks"][name] == dict(rows=20, total=total) for name in names),
              "Unexpected hot or recent preflight cardinality")
        lines.extend(["", f"Same limits for both lists ({total:,} matches each). Diagnostic only:",
                      "", "| P95/P99 ms | Hot rounds within | Recent rounds within |",
                      "| --- | ---: | ---: |"])
        for name in names:
            limits = LIMITS_MS[name]
            counts = [sum(within(row, limits) for row in group) for group in groups]
            lines.append(f'| {limits[0]}/{limits[1]} | {counts[0]} | {counts[1]} |')
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("report", type=Path)
    parser.add_argument("--revision", required=True)
    parser.add_argument("--scale", choices=FIXTURES, required=True)
    args = parser.parse_args()
    try:
        data = json.loads(args.report.read_text())
        print(render(data, args.revision, args.scale))
        if not data["complete"]:
            raise SystemExit(1)
    except (OSError, KeyError, TypeError, ValueError, AttributeError, OverflowError) as error:
        parser.error(f"Invalid HTTP observations: {error}")
