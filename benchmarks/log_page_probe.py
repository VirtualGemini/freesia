"""Matched plan probes for exact API log counts and ordered pages."""

import csv
import hashlib
import io

from http_cases import pages
from log_plans import execute_plan, statements
from plan_visits import count_node, nodes, visits
from queries import FIELDS, TABLE, fixture_keys, read

TARGETS = ("latest", "cursor", "offset8pct", "half", "p90", "last")
CONTROLS = ("recent", "crossMonth", "unbounded")


def offsets(rows):
    current = dict(pages(rows), offset8pct=1 + (rows * 8 // 100) // 20, unbounded=1)
    return {case: (current[case] - 1) * 20 for case in TARGETS + CONTROLS}


def reference(cid, case, offset, rows):
    # Independent of seek keys, reverse jumps and the HTTP date binds. All
    # events are historical. Check the exact projection, including lookahead.
    condition = {
        "hot": "username = 'bench_1'",
        "recent": "api_time >= '2025-12-31 00:00Z'",
        "crossMonth": "api_time BETWEEN '2025-11-29 00:00Z' AND '2025-12-02 00:00Z'",
    }.get(case, "true")
    data = read(cid, rf"""
        \pset format csv
        \pset tuples_only off
        SELECT (SELECT count(*) FROM {TABLE} WHERE {condition}) AS total,{FIELDS}
        FROM {TABLE} WHERE {condition} ORDER BY api_time DESC,id DESC LIMIT 21 OFFSET {offset};
    """)
    records = list(csv.DictReader(io.StringIO(data)))
    total = int(records[0]["total"]) if records else 0
    if not total or (condition == "true" and total != rows) or len(records) != min(21, total - offset):
        raise RuntimeError("Unexpected reference total or page length")
    return data, total


def measure(cid, mode, sql, binds, expected, length):
    data, prepared, explain = execute_plan(cid, mode, sql, binds)
    root = explain["Plan"]
    if data != expected or root["Actual Rows"] != length or root["Actual Loops"] != 1:
        raise RuntimeError("Invalid projection, order or total")
    count = count_node(root, reuse=False, rows=length)
    if visits(count) > visits(root):
        raise RuntimeError("Invalid count attribution")
    scans = [n for n in nodes(count) if n["Actual Loops"] and "Scan" in n["Node Type"]]
    return dict(prepared=prepared, explain=explain, visits=visits(root), count=visits(count),
                outside=visits(root) - visits(count),
                count_scans=[n.get("Index Name", n["Node Type"]) for n in scans],
                heap_fetches=sum(n.get("Heap Fetches", 0) for n in scans),
                temp=root["Temp Read Blocks"] + root["Temp Written Blocks"])


def passes(case, before, after):
    limit = 70 if case in TARGETS else 105
    return not (before["temp"] or after["temp"]) and after["visits"] * 100 <= before["visits"] * limit


def probe_pages(cid, rows, filters, pairs, arm, baseline, pending):
    _, _, at, key = fixture_keys(cid)
    for case, offset in offsets(rows).items():
        expected, total = reference(cid, case, offset, rows)
        cursor = (at.isoformat() + "+00:00", str(key)) if case == "cursor" else None
        parts, binds = statements(filters.get(case, {}), offset, total, cursor, historical=case != "unbounded")
        inputs = dict(offset=offset, total=total, binds=binds,
                      csv_sha256=hashlib.sha256(expected.encode()).hexdigest())
        for mode in ("custom", "generic"):
            name = f"{case}.{mode}"
            pending.update(case=case, mode=mode)
            if arm == baseline:
                pairs[name] = dict(inputs=inputs)
            pair = pairs[name]
            if pair["inputs"] != inputs:
                raise RuntimeError("Mismatched binds or reference")
            sample = measure(cid, mode, parts["full"], binds, expected, min(21, total - offset))
            if arm != baseline and sample["prepared"] != pair[baseline]["prepared"]:
                raise RuntimeError("Mismatched SQL")
            pair[arm] = sample
