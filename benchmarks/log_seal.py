"""Physical UUID partitions and exact, invalidatable historical summaries on a private fixture."""

from datetime import timedelta
from uuid import UUID

from benchmark import HERE
from database import execute
from log_plans import predicate, statements
from queries import FIELDS, ORDER, TABLE, read
from slice_queries import instant, midnight

PARENT = "freesia.seal_log"
ACTIVE = "freesia.seal_active"
COLD = tuple(f"freesia.seal_{i}" for i in range(4))
DIMS = {"result", "httpStatus", "businessCode", "requestUri"}
DATES = {"apiTimeStart", "apiTimeEnd"}


def publish(leaf):
    if leaf not in COLD:
        raise ValueError("Not a historical partition")
    # Acquire the write barrier BEFORE taking the aggregation snapshot. Keep
    # readers and unrelated active inserts running. Never publish a partial set.
    return f"""
        BEGIN ISOLATION LEVEL READ COMMITTED;
        SET LOCAL lock_timeout='2s';
        SET LOCAL statement_timeout='30s';
        LOCK TABLE {leaf} IN SHARE ROW EXCLUSIVE MODE;
        DELETE FROM freesia.seal_groups WHERE leaf='{leaf}'::regclass;
        INSERT INTO freesia.seal_groups
        SELECT '{leaf}'::regclass,day,result,http_status,business_code,request_uri,count(*),
               array_agg(api_time ORDER BY api_time DESC,id DESC) FILTER (WHERE pos<=21),
               array_agg(id ORDER BY api_time DESC,id DESC) FILTER (WHERE pos<=21)
        FROM (
            SELECT *,row_number() OVER (PARTITION BY day,result,http_status,business_code,request_uri
                                        ORDER BY api_time DESC,id DESC) AS pos
            FROM (SELECT date_trunc('day',api_time,'UTC') AS day,result,http_status,
                         business_code,request_uri,api_time,id FROM {leaf}) events
        ) ranked GROUP BY day,result,http_status,business_code,request_uri;
        UPDATE freesia.seal_state SET valid=true WHERE leaf='{leaf}'::regclass;
        COMMIT;
    """


def install(cid):
    # Frozen ingestion ranges: cut the synthetic UUID stream at 25/50/75/99%.
    # Never infer event-time bounds, eligibility or retention from UUIDs.
    cuts = read(cid, f"""
        SELECT unnest(percentile_disc(ARRAY[0.25,0.5,0.75,0.99]) WITHIN GROUP (ORDER BY id))
        FROM {TABLE}
    """).splitlines()
    if len(set(cuts)) != len(COLD):
        raise ValueError("Insufficient distinct boundaries")
    bounds = ["MINVALUE", *(f"'{UUID(key)}'" for key in cuts), "MAXVALUE"]
    ddl = (HERE / "datasets/log_seal.sql").read_text()
    for i, leaf in enumerate((*COLD, ACTIVE)):
        ddl += f"CREATE TABLE {leaf} PARTITION OF {PARENT} FOR VALUES FROM ({bounds[i]}) TO ({bounds[i+1]});\n"
    execute(cid, ddl + f"INSERT INTO {PARENT} SELECT * FROM {TABLE} ORDER BY api_time,id;")
    for leaf in COLD:
        execute(cid, f"""
            INSERT INTO freesia.seal_state(leaf) VALUES ('{leaf}'::regclass);
            CREATE TRIGGER invalidate AFTER INSERT OR DELETE OR UPDATE ON {leaf}
                FOR EACH ROW EXECUTE FUNCTION freesia.invalidate_leaf();
            CREATE TRIGGER clear BEFORE TRUNCATE ON {leaf}
                FOR EACH STATEMENT EXECUTE FUNCTION freesia.invalidate_leaf();
        """)
        execute(cid, publish(leaf))
    execute(cid, f"VACUUM (ANALYZE) {PARENT}; ANALYZE freesia.seal_groups; ANALYZE freesia.seal_state;")


def coverage(filters, binds):
    """Only whole UTC event days. Inclusive endpoints leave disjoint raw edges."""
    days, edges = [], []
    if "apiTimeStart" in filters:
        at = instant(filters["apiTimeStart"])
        lo = midnight(at) + timedelta(days=int(at != midnight(at)))
        binds["lo"] = ("timestamptz", lo.isoformat())
        days.append("day>=:lo")
        if lo != at:
            edges.append("api_time<:lo")
    if "apiTimeEnd" in filters:
        end = instant(filters["apiTimeEnd"]) + timedelta(microseconds=1)
        hi = midnight(end)
        binds["hi"] = ("timestamptz", hi.isoformat())
        days.append("day<:hi")
        if hi != end:
            edges.append("api_time>=:hi")
    return " AND ".join(days) or "true", " OR ".join(edges) or "false"


def listing(filters, cursor=None, offset=0, scope="TRUE"):
    """Return a raw V1 reference and a single-snapshot partition query for a fixed 20-row UI."""
    if scope not in ("TRUE", "FALSE", "organization_id=:org"):
        raise ValueError("Unsupported scope")
    parts, binds = statements(filters, offset, 0, cursor, historical=False)
    base = parts["full"].replace("true AND TRUE", "true AND " + scope)
    raw = base.replace(TABLE, PARENT)
    # Never count outside the caller's scope. No key reuse with a cursor,
    # offset, or predicates that can exclude individual group members.
    grouped = bool(filters.keys() & DIMS)
    if scope != "TRUE" or filters.keys() - DIMS - DATES or (grouped and (cursor or offset)):
        return base, raw, binds
    dates, edges = coverage(filters, binds)
    where, _ = predicate(filters, historical=False)
    dims, _ = predicate({k: v for k, v in filters.items() if k in DIMS}, historical=False)
    # A missing seal also selects the entire raw leaf. One-time filters skip
    # valid leaves entirely for whole-day and unbounded requests.
    source = f"SELECT api_time,id FROM {ACTIVE} WHERE {where}"
    for leaf in COLD:
        valid = f"EXISTS (SELECT FROM freesia.seal_state WHERE leaf='{leaf}'::regclass AND valid)"
        source += f" UNION ALL SELECT api_time,id FROM {leaf} WHERE {where} AND (NOT {valid} OR {edges})"
    groups = f"""FROM freesia.seal_groups JOIN freesia.seal_state USING(leaf)
                 WHERE valid AND {dates} AND {dims}"""
    if not grouped:
        count = f"""SELECT coalesce((SELECT sum(n) {groups}),0)::bigint
                    + (SELECT count(*) FROM ({source}) live) AS total"""
        return base, raw.replace(parts["count"].replace(TABLE, PARENT), count, 1), binds

    # All rows within a matching group qualify. Its 22nd key can never
    # enter the global first 21. Count all matches, not just retained keys.
    sql = f"""WITH covered AS MATERIALIZED (SELECT n,times,ids {groups}),
            live AS MATERIALIZED ({source}),
            newest AS (
                SELECT api_time,id FROM covered CROSS JOIN LATERAL unnest(times,ids) k(api_time,id)
                UNION ALL (SELECT api_time,id FROM live {ORDER})
                {ORDER}
            )
            SELECT totals.total, rows.* FROM (
                SELECT coalesce((SELECT sum(n) FROM covered),0)::bigint
                       + (SELECT count(*) FROM live) AS total
            ) totals LEFT JOIN newest ON true
            LEFT JOIN (SELECT {FIELDS} FROM {PARENT}) rows ON rows.id=newest.id
            ORDER BY rows.event_at DESC,rows.id DESC"""
    return base, sql, binds
