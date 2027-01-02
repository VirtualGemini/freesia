"""Exact API-log spans on the unpartitioned benchmark table. No production installation."""

from benchmark import HERE
from database import execute
from log_plans import predicate, statements
from queries import FIELDS, ORDER, TABLE
from slice_queries import instant, midnight

DIMS = {"result", "httpStatus", "businessCode", "requestUri"}
DATES = {"apiTimeStart", "apiTimeEnd"}
DDL = (HERE / "datasets/log_spans.sql").read_text()


def guard(end):
    """Advance only. Drain pre-guard writers or abort without publishing."""
    at = instant(end)
    if at.minute or at.second or at.microsecond:
        raise ValueError("Expected a whole UTC hour")
    return f"""
        BEGIN;
        LOCK TABLE {TABLE} IN SHARE ROW EXCLUSIVE MODE NOWAIT;
        DO $$ BEGIN
            UPDATE freesia.span_guard SET boundary='{at.isoformat()}' WHERE boundary <= '{at.isoformat()}';
            IF NOT FOUND THEN RAISE EXCEPTION 'Cannot move guard backwards'; END IF;
        END $$;
        CREATE OR REPLACE TRIGGER late AFTER INSERT ON {TABLE}
        FOR EACH ROW WHEN (NEW.api_time < TIMESTAMPTZ '{at.isoformat()}')
        EXECUTE FUNCTION freesia.mark_day();
        COMMIT;
    """


def refresh(start, end):
    # No source write lock during aggregation. Only retire receipts visible in
    # the build snapshot. Changes committed later still veto their entire day.
    lo, hi = instant(start), instant(end)
    if lo >= hi or lo != midnight(lo) or hi.minute or hi.second or hi.microsecond:
        raise ValueError("Expected midnight through a later UTC hour")
    bounds = f">= '{lo.isoformat()}' AND starts < '{hi.isoformat()}'"
    return f"""
        BEGIN ISOLATION LEVEL REPEATABLE READ;
        SET LOCAL statement_timeout='30s';
        LOCK TABLE {TABLE} IN ACCESS SHARE MODE;
        LOCK TABLE freesia.log_spans IN SHARE ROW EXCLUSIVE MODE NOWAIT;
        DO $$ BEGIN
            IF NOT EXISTS (SELECT FROM freesia.span_guard WHERE boundary >= '{hi.isoformat()}')
                THEN RAISE EXCEPTION 'Unguarded range'; END IF;
        END $$;
        DELETE FROM freesia.changed_days WHERE starts {bounds};
        DELETE FROM freesia.log_spans WHERE starts {bounds};
        INSERT INTO freesia.log_spans
        SELECT starts,least(starts + interval '24 hours', '{hi.isoformat()}'),sum(n)::bigint,array_agg(
            ROW(result,http_status,business_code,request_uri,n)::freesia.span_group)
        FROM (
            SELECT date_trunc('day',api_time,'UTC') starts,result,http_status,
                   business_code,request_uri,count(*) n
            FROM {TABLE} WHERE api_time >= '{lo.isoformat()}' AND api_time < '{hi.isoformat()}'
            GROUP BY 1,2,3,4,5
        ) g GROUP BY starts;
        COMMIT;
    """


def install(cid, start, end):
    execute(cid, DDL + guard(end) + refresh(start, end))
    execute(cid, "VACUUM (ANALYZE) freesia.log_spans; ANALYZE freesia.changed_days;")


def listing(filters, cursor=None, offset=0, scope="TRUE"):
    """Compare a single-snapshot read to V1. Never project a global count into scoped SQL."""
    if scope not in ("TRUE", "FALSE", "organization_id=:org"):
        raise ValueError("Unsupported scope")
    if cursor and offset:
        raise ValueError("Use either a cursor or an offset")
    parts, binds = statements(filters, offset, 0, cursor, historical=False)
    base = parts["full"].replace("true AND TRUE", "true AND " + scope)
    grouped = bool(filters.keys() & DIMS)
    if scope != "TRUE" or filters.keys() - DIMS - DATES or (grouped and cursor):
        return base, base, binds

    dims, _ = predicate({k: v for k, v in filters.items() if k in DIMS}, historical=False)
    lo = ":apiTimeStart" if "apiTimeStart" in filters else "'-infinity'::timestamptz"
    hi = "(:apiTimeEnd + interval '1 microsecond')" if "apiTimeEnd" in filters else "'infinity'::timestamptz"
    # Missing, invalid and partial spans are the complement of the usable
    # intervals. Merge adjacent gaps before touching the original time index.
    amount = f"(SELECT coalesce(sum(n),0)::bigint FROM unnest(h.groups) WHERE {dims})" if grouped else "h.n"
    ctes = f"""
        WITH covered AS MATERIALIZED (
            SELECT starts,ends, {amount} AS n FROM freesia.log_spans h
            WHERE starts >= {lo} AND starts < {hi} AND ends <= {hi}
            AND NOT EXISTS (SELECT FROM freesia.changed_days d WHERE d.starts=h.starts)
        ), gaps AS (
            SELECT lag(ends,1,{lo}) OVER (ORDER BY starts) AS lo, starts AS hi
            FROM (SELECT starts,ends FROM covered UNION ALL SELECT {hi},NULL) endpoints
        ), counts AS MATERIALIZED (
            SELECT starts AS lo, ends AS hi, n FROM covered
            UNION ALL
            SELECT lo,hi,(SELECT count(*) FROM {TABLE}
                          WHERE api_time>=lo AND api_time<hi AND {dims})
            FROM gaps WHERE lo<hi
        )
    """
    totals = "SELECT coalesce(sum(n),0)::bigint AS total FROM counts"
    if not grouped and not offset:
        # Keep the original index seek, including its strict tie breaker.
        return base, ctes + base.replace(parts["count"], totals, 1), binds

    # Intersect the requested ranks with each span. Skip only within the
    # first intersecting span. The final sort covers pages crossing boundaries.
    skip = ":skip" if offset else "0"
    local = " OFFSET greatest(0,:skip-preceding_matches)" if offset else ""
    sql = ctes + f"""
        , ranked AS (
            SELECT lo,hi,n,(sum(n) OVER (ORDER BY lo DESC)-n)::bigint AS preceding_matches
            FROM counts WHERE n>0
        ), newest AS (
            SELECT api_time,id FROM ranked CROSS JOIN LATERAL (
                SELECT api_time,id FROM {TABLE} WHERE api_time>=lo AND api_time<hi AND {dims}
                {ORDER}{local}
            ) keys WHERE preceding_matches < {skip}+21 AND preceding_matches+n > {skip} {ORDER}
        )
        SELECT totals.total, rows.* FROM ({totals}) totals LEFT JOIN newest ON true
        LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id=newest.id
        ORDER BY rows.event_at DESC,rows.id DESC
    """
    return base, sql, binds
