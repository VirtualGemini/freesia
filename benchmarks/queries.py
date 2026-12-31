"""API log SQL mirrored from LogQueries.list/detail and LogConditions.page."""

import json
from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

from database import execute

TABLE = "freesia.sys_api_log"
FIELDS = ("id,username,organization_id,session_id,trace_id,result,country_name,province_name,"
          "city_name,isp,country_code,user_agent,created_at,account_id AS subject_id,"
          "host(client_ip) AS ip,api_time AS event_at,request_method,request_uri,http_status,"
          "business_code,cost_time_ms,request_size,response_size")
SORT = " ORDER BY api_time DESC,id DESC LIMIT "
ORDER = SORT + "21"


def read(cid, sql):
    return execute(cid, "SET default_transaction_read_only=on; SET statement_timeout='150s'; " + sql)


@dataclass(frozen=True)
class Scenario:
    reference: str
    page: str
    count: str
    full: str
    baseline: str = ""

    def statements(self):
        if not self.full:
            return {"detail": self.page}
        return {"page": self.page, "count": self.count, "full": self.full}


def listing(predicate="TRUE", offset=0, seek="", *, reuse_page_count=False, limit=21):
    ordered = SORT + str(limit)
    source = f" FROM {TABLE} WHERE {predicate}"
    count = "SELECT count(*) AS total" + source
    reference = "SELECT id" + source + ordered + f" OFFSET {offset}"
    order = " ORDER BY rows.event_at DESC, rows.id DESC"
    # Keep the isolated page probe independent of the total, even on deep jumps.
    if seek:
        page = "SELECT " + FIELDS + source + " AND " + seek + ordered
    elif offset:
        page = f"SELECT {FIELDS} FROM {TABLE} JOIN ({reference}) keys USING (id)"
    else:
        page = "SELECT " + FIELDS + source + ordered
    baseline = f"SELECT totals.total, rows.* FROM ({count}) totals LEFT JOIN ({page}) rows ON true" + order
    if offset and not seek:
        full = f"""SELECT totals.total, rows.* FROM ({count}) totals
            LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id = ANY(CASE
                WHEN totals.total <= {offset} THEN ARRAY[]::uuid[]
                WHEN {offset} <= totals.total - {offset} THEN ARRAY({reference})
                ELSE ARRAY(SELECT id{source} ORDER BY api_time ASC,id ASC
                           LIMIT least({limit}, totals.total - {offset})
                           OFFSET greatest(0, totals.total - {offset} - {limit}))
            END)""" + order
    elif reuse_page_count and not seek:
        full = f"""WITH page_rows AS MATERIALIZED ({page})
            SELECT totals.total, rows.* FROM (
                SELECT CASE WHEN count(*) < {limit} THEN count(*) ELSE ({count}) END AS total FROM page_rows
            ) totals LEFT JOIN page_rows rows ON true""" + order
    else:
        return Scenario(reference, page, count, baseline)
    return Scenario(reference, page, count, full, baseline)


def fixture_keys(cid):
    # Resolve fixtures outside measured statements. Re-serialize typed literals:
    # never feed arbitrary database text to pgbench's script interpreter.
    account, org, at, key = read(cid, f"""
        SELECT (SELECT id FROM freesia.sys_account WHERE username='bench_1'),
               (SELECT id FROM freesia.sys_organization WHERE code='BENCH_2'),
               to_char(api_time AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US'), l.id
        FROM {TABLE} l ORDER BY api_time DESC,l.id DESC LIMIT 1 OFFSET 19
    """).split("|")
    return UUID(account), UUID(org), datetime.fromisoformat(at), UUID(key)


def scenarios(cid, rows, *, keys=None):
    account, org, at, key = keys or fixture_keys(cid)
    cursor = f"'{key}'::uuid"
    seek = f"(api_time,id)<('{at.isoformat()}+00'::timestamptz,{cursor})"
    detail = f" FROM {TABLE} WHERE id={cursor}"
    cases = {
        "detail": Scenario("SELECT id" + detail, "SELECT " + FIELDS + detail, "", ""),
        "latest": listing(),
        "cursor": listing(offset=20, seek=seek),
        "hot": listing(f"account_id='{account}'"),
        "organization": listing(f"organization_id IN ('{org}')"),
        "denied": listing("FALSE"),
        "recent": listing("api_time >= '2025-12-31 00:00Z'"),
        "crossMonth": listing("api_time >= '2025-11-29 00:00Z' AND api_time <= '2025-12-02 00:00Z'"),
        "failure": listing("result=0", reuse_page_count=True),
        "failureStatus": listing("result=0 AND http_status=500", reuse_page_count=True),
        "failureMiss": listing("result=0 AND http_status=503", reuse_page_count=True),
        "failureDay": listing("result=0 AND api_time >= '2025-12-31 00:00Z' "
                              "AND api_time <= '2025-12-31 23:59:59.999999Z' AND http_status=500",
                              reuse_page_count=True),
        "rare": listing("result=0 AND http_status=500 AND business_code=500", reuse_page_count=True),
        "trace": listing("trace_id=md5('freesia-v1:1')", reuse_page_count=True),
        "none": listing("trace_id='00000000000000000000000000000000'", reuse_page_count=True),
        "session": listing("session_id='fixture-bench_1-0'", reuse_page_count=True),
        "textMiss": listing("strpos(lower(request_uri),lower('/absent')) > 0", reuse_page_count=True),
        "textMatch": listing("strpos(lower(request_uri),lower('api')) > 0", reuse_page_count=True),
        "half": listing(offset=rows // 2),
        "p90": listing(offset=rows * 9 // 10),
        "last": listing(offset=rows - 20),
    }
    if rows > 800_000:
        cases["offset800k"] = listing(offset=800_000)
    return cases


def verify(cid, case):
    """Compare actual result order, not a re-sorted copy of the full query."""
    reference = read(cid, case.reference).splitlines()
    page = read(cid, f"SELECT id FROM ({case.page}) p").splitlines()
    if not case.full:
        if page != reference or len(page) != 1:
            raise RuntimeError("Detail mismatch")
        return 1, 1

    total = int(read(cid, case.count))
    # The inner key join is unordered. The outer SELECT must restore order.
    if sorted(page) != sorted(reference) or ("keys USING" not in case.page and page != reference):
        raise RuntimeError("Page mismatch")
    verify_full(cid, case.full, reference, total)
    if case.baseline:
        verify_full(cid, case.baseline, reference, total)
    return total, len(reference)


def verify_full(cid, sql, reference, total):
    records = read(cid, f"SELECT json_build_array(total,id,http_status,business_code,result) "
                        f"FROM ({sql}) p").splitlines()
    actual = []
    for line in records:
        value, key, status, code, result = json.loads(line)
        if value != total:
            raise RuntimeError("Total mismatch")
        if key is not None:
            if status != code or result != int(status == 200):
                raise RuntimeError("Inconsistent result code")
            actual.append(key)
    if actual != reference or len(records) != max(1, len(reference)):
        raise RuntimeError("Full result mismatch")
