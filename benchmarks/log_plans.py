"""Read-only prepared plan probes for the HTTP log lists, not a latency benchmark."""

import csv
import io
import json
import re
from datetime import datetime
from uuid import UUID

from http_cases import WINDOW, filters_for, pages
from queries import fixture_keys, listing, read, scenarios
from reports_io import save

# Match LogConditions.filter order and JDBC types, including the repeated
# parameters in the count, forward and reverse subqueries.
FILTERS = {
    "accountId": ("uuid", "account_id=:accountId"),
    "result": ("int", "result=:result"),
    "traceId": ("varchar", "trace_id=:traceId"),
    "apiTimeStart": ("timestamptz", "api_time>=:apiTimeStart"),
    "apiTimeEnd": ("timestamptz", "api_time<=:apiTimeEnd"),
    "requestUri": ("varchar", "strpos(lower(request_uri),lower(:requestUri)) > 0"),
    "businessCode": ("int", "business_code=:businessCode"),
    "httpStatus": ("int", "http_status=:httpStatus"),
}
REUSE = {"result", "traceId", "requestUri", "businessCode", "httpStatus"}


def predicate(filters, *, historical=True):
    params = {**WINDOW, **filters} if historical else filters
    if params.keys() - FILTERS.keys():
        raise ValueError("Unsupported HTTP filter")
    where = ["true", "TRUE"]  # LogConditions starts with true, global DataRange adds TRUE.
    binds = {"limit": ("int", 21)}
    for name, (kind, clause) in FILTERS.items():
        if name in params:
            where.append(clause)
            binds[name] = (kind, params[name])
    return " AND ".join(where), binds


def statements(filters, offset, total, cursor=None, *, historical=True):
    where, binds = predicate(filters, historical=historical)
    seek = ""
    skip = 0
    if cursor:
        seek = "(api_time,id)<(:when,:atId)"
        binds.update(when=("timestamptz", cursor[0]), atId=("uuid", cursor[1]))
    elif offset:
        skip = ":skip"
        binds.update(skip=("bigint", offset), known=("bigint", total))

    case = listing(where, skip, seek, limit=":limit",
                   reuse_page_count=bool(REUSE.intersection(filters)))
    parts = case.statements()
    if skip:
        # Remove only the count scan. Retain both CASE arms and the wide
        # lookup, using the independently verified total for this fixture.
        parts["page"] = case.full.replace(case.count, "SELECT :known AS total", 1)
    return parts, binds


def prepare(sql, binds):
    types, values = [], []

    def parameter(match):
        kind, value = binds[match[1]]
        # Only built-in HTTP inputs and re-serialized fixture keys reach psql.
        if kind in ("int", "bigint"):
            literal = str(int(value))
        elif kind == "uuid":
            literal = f"'{UUID(value)}'"
        elif kind == "timestamptz":
            literal = f"'{datetime.fromisoformat(value.replace('Z', '+00:00')).isoformat()}'"
        elif kind == "varchar" and re.fullmatch("[a-z0-9/]+", value):
            literal = f"'{value}'"
        else:
            raise ValueError("Invalid fixture parameter")
        types.append(kind)
        values.append(literal)
        return f"${len(values)}"

    query = re.sub(r"(?<!:):([A-Za-z]+)", parameter, sql)
    return f"PREPARE probe({','.join(types)}) AS {query}", f"EXECUTE probe({','.join(values)})"


def verify(records, part, expected, total):
    if part == "count":
        if records != [{"total": str(total)}]:
            raise RuntimeError("Count mismatch")
        return
    if part == "full" and (len(records) != max(1, len(expected))
                           or any(r["total"] != str(total) for r in records)):
        raise RuntimeError("Full total mismatch")
    actual = [r["id"] for r in records if r["id"]]
    if actual != expected or (part == "page" and len(records) != len(expected)):
        raise RuntimeError("Page order or lookahead mismatch")
    for row in records:
        if row["id"] and (row["http_status"] != row["business_code"]
                          or int(row["result"]) != int(row["http_status"] == "200")):
            raise RuntimeError("Inconsistent result code")


def execute_plan(cid, mode, sql, binds):
    """Return the original CSV projection and the plan for the same prepared query."""
    if mode not in ("custom", "generic"):
        raise ValueError("Unknown plan mode")
    statement, call = prepare(sql, binds)
    # Check the unwrapped EXECUTE in wire order, then explain that same
    # prepared statement on the same connection. Preserve unexecuted nodes.
    output = read(cid, rf"""
        SET plan_cache_mode=force_{mode}_plan;
        {statement};
        \pset format csv
        \pset tuples_only off
        {call};
        \pset format unaligned
        \pset tuples_only on
        \echo PLAN
        EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) {call};
        SELECT custom_plans, generic_plans FROM pg_prepared_statements WHERE name='probe';
    """)
    data, plan = output.split("\nPLAN\n")
    raw, counters = plan.rsplit("\n", 1)
    if counters != {"custom": "2|0", "generic": "0|2"}[mode]:
        raise RuntimeError("Unexpected plan mode")
    explain, = json.loads(raw)
    return data, statement, explain


def probe(cid, mode, sql, binds, part, expected, total):
    data, statement, explain = execute_plan(cid, mode, sql, binds)
    verify(list(csv.DictReader(io.StringIO(data))), part, expected, total)
    root = explain["Plan"]
    cardinality = {"count": 1, "page": len(expected), "full": max(1, len(expected))}
    if root["Actual Loops"] != 1 or root["Actual Rows"] != cardinality[part]:
        raise RuntimeError("Unexpected plan cardinality")
    return dict(mode=mode, statement=part, prepared=statement, explain=explain)


def collect(cid, names, report, path):
    rows = report["dataset"]["api"]["rows"]
    keys = fixture_keys(cid)
    oracle = scenarios(cid, rows, keys=keys)
    filters = filters_for(cid)
    for name in names:
        current = pages(rows)[name]
        offset = (current - 1) * 20
        reference = oracle[name]
        expected = read(cid, reference.reference).splitlines()
        total = int(read(cid, reference.count)) if name in filters else rows
        if len(expected) != min(21, max(0, total - offset)):
            raise RuntimeError("Invalid reference length")
        cursor = None
        if name == "cursor":
            _, _, at, key = keys
            cursor = (at.isoformat() + "+00:00", str(key))
        parts, binds = statements(filters.get(name, {}), offset, total, cursor)
        report["checks"][name] = dict(total=total, rows=len(expected), current=current)
        for part, sql in parts.items():
            for mode in ("custom", "generic"):
                report["pending"] = dict(case=name, statement=part, mode=mode)
                save(path, report)
                result = probe(cid, mode, sql, binds, part, expected, total)
                report["results"].append(dict(case=name, **result))
                del report["pending"]
                save(path, report)
                root = result["explain"]["Plan"]
                blocks = root["Shared Hit Blocks"] + root["Shared Read Blocks"]
                print(f"{name}.{part}.{mode} total={total} shared_blocks={blocks}", flush=True)
