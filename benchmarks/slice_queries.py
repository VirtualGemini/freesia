"""Global API log first pages only. Static contiguous UTC coverage, never a live cache."""

import hashlib
import json
from datetime import datetime, timedelta, timezone

from database import execute
from http_cases import WINDOW
from log_plans import prepare, statements
from queries import FIELDS, ORDER, TABLE, read

SUMMARY = "freesia.trial_days"
START = WINDOW["apiTimeStart"]
END = "2026-01-01T00:00:00Z"  # Exclusive
LAST = "2025-12-31T00:00:00Z"
HALF = "2025-11-01T00:00:00Z"


def build(cid, stop):
    if stop not in (END, LAST, HALF):
        raise ValueError("Unknown coverage")
    # Store parallel arrays in identical deterministic order. Build costs include
    # discarded keys, unlike storage. No additional index or planner settings.
    raw = execute(cid, f"""
        SET statement_timeout='30s';
        EXPLAIN (ANALYZE, BUFFERS, WAL, TIMING OFF, FORMAT JSON)
        CREATE TABLE {SUMMARY} AS
        SELECT date_trunc('day',api_time,'UTC') AS day,result,http_status,business_code,
               count(*) AS n,
               (array_agg(api_time ORDER BY api_time DESC,id DESC))[1:21] AS times,
               (array_agg(id ORDER BY api_time DESC,id DESC))[1:21] AS ids
        FROM {TABLE} WHERE api_time>='{START}' AND api_time<'{stop}'
        GROUP BY 1,2,3,4;
        GRANT SELECT ON {SUMMARY} TO plan_reader;
        ANALYZE {SUMMARY};
        SELECT json_build_object('groups',count(*),'rows',sum(n),'keys',sum(cardinality(ids)),
                                 'bytes',pg_total_relation_size('{SUMMARY}'),
                                 'source_bytes',pg_total_relation_size('{TABLE}'))
        FROM {SUMMARY};
    """)
    plan, sizes = raw.rsplit("\n", 1)
    return dict(json.loads(sizes), explain=json.loads(plan)[0])


def instant(value):
    pattern = "%Y-%m-%dT%H:%M:%S" + (".%f" if "." in value else "") + "%z"
    return datetime.strptime(value, pattern).astimezone(timezone.utc)


def midnight(value):
    return value.replace(hour=0, minute=0, second=0, microsecond=0)


def queries(filters, stop):
    parts, binds = statements(filters, 0, 0, historical=False)
    original = parts["full"]
    if not stop or not {"result", "httpStatus"} <= filters.keys() or filters.keys() - {
            "result", "httpStatus", "businessCode", "apiTimeStart", "apiTimeEnd"}:
        return original, original, binds

    # Round inward, accounting for inclusive PostgreSQL microsecond endpoints.
    start = instant(filters.get("apiTimeStart", START))
    end = instant(filters.get("apiTimeEnd", WINDOW["apiTimeEnd"]))
    lo = max(instant(START), midnight(start) + timedelta(days=int(start != midnight(start))))
    hi = min(instant(stop), midnight(end + timedelta(microseconds=1)))
    if hi <= lo:
        return original, original, binds
    binds.update(lo=("timestamptz", lo.isoformat()), hi=("timestamptz", hi.isoformat()))
    outcome = "result=:result AND http_status=:httpStatus"
    if "businessCode" in filters:
        outcome += " AND business_code=:businessCode"
    edges = []
    if "apiTimeStart" not in filters or start < lo:
        edges.append("api_time<:lo" + (" AND api_time>=:apiTimeStart" if "apiTimeStart" in filters else ""))
    if "apiTimeEnd" not in filters or end >= hi:
        edges.append("api_time>=:hi" + (" AND api_time<=:apiTimeEnd" if "apiTimeEnd" in filters else ""))
    raw = " UNION ALL ".join(f"SELECT api_time,id FROM {TABLE} WHERE {outcome} AND {edge}"
                             for edge in edges) or "SELECT NULL::timestamptz AS api_time,NULL::uuid AS id WHERE false"
    # The 22nd key in a qualifying group has 21 matching predecessors. This
    # proof does not cover predicates that could remove individual predecessors.
    candidate = f"""WITH covered AS MATERIALIZED (
            SELECT n,times,ids FROM {SUMMARY} WHERE day>=:lo AND day<:hi AND {outcome}
        ), edges AS MATERIALIZED ({raw}), newest AS (
            SELECT api_time,id FROM covered CROSS JOIN LATERAL unnest(times,ids) AS k(api_time,id)
            UNION ALL (SELECT api_time,id FROM edges {ORDER})
            {ORDER}
        )
        SELECT totals.total, rows.* FROM (
            SELECT coalesce((SELECT sum(n) FROM covered),0)::bigint + (SELECT count(*) FROM edges) AS total
        ) totals LEFT JOIN newest ON true
        LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id=newest.id
        ORDER BY rows.event_at DESC,rows.id DESC"""
    return original, candidate, binds


def fingerprint(row):
    digest = hashlib.sha256()
    for name, value in row.items():
        digest.update(name.encode() + b"\0")
        if value is not None:
            if name in ("created_at", "event_at"):
                delta = instant(value) - datetime(1970, 1, 1, tzinfo=timezone.utc)
                value = delta // timedelta(microseconds=1)
            digest.update(b"\1" + str(value).encode())
        digest.update(b"\0")
    return digest.hexdigest()


def oracle(cid, filters):
    # Independent raw count and ordered projection. No coverage or group logic.
    conditions = {"result": "result=:result", "httpStatus": "http_status=:httpStatus",
                  "businessCode": "business_code=:businessCode",
                  "apiTimeStart": "api_time>=:apiTimeStart", "apiTimeEnd": "api_time<=:apiTimeEnd"}
    source = f"FROM {TABLE} WHERE " + (" AND ".join(conditions[k] for k in filters) or "TRUE")
    sql = f"""SELECT row_to_json(r) FROM (
        SELECT totals.total, page.* FROM (SELECT count(*) AS total {source}) totals
        LEFT JOIN (SELECT {FIELDS} {source} {ORDER}) page ON true
        ORDER BY page.event_at DESC,page.id DESC) r"""
    binds = {k: ("timestamptz" if k.startswith("apiTime") else "int", v) for k, v in filters.items()}
    if binds:
        statement, call = prepare(sql, binds)
        sql = f"{statement}; {call}"
    page = [json.loads(line) for line in read(cid, sql).splitlines()]
    total = page[0]["total"]
    if len(page) != max(1, min(21, total)) or sum(r["id"] is not None for r in page) != min(21, total):
        raise RuntimeError("Invalid reference lookahead")
    return total, ",".join(map(fingerprint, page))
