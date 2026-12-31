"""Independent offset oracle, resolved before the first HTTP request."""

import json
from urllib.parse import urlencode
from uuid import UUID

from queries import read, scenarios

WINDOW = dict(apiTimeStart="2025-09-03T00:00:00Z", apiTimeEnd="2025-12-31T23:59:59.999999Z")


def pages(rows):
    # AuditAuthorization.require grants global log access, not an organization scope.
    result = dict(detail=1, latest=1, cursor=2, hot=1, recent=1, crossMonth=1, rare=1, none=1,
                  textMiss=1, textMatch=1, half=1 + rows // 40, p90=1 + rows * 9 // 200, last=rows // 20)
    if rows > 800_000:
        result["offset800k"] = 40_001
    return result


def filters_for(cid):
    account = UUID(read(cid, "SELECT id FROM freesia.sys_account WHERE username='bench_1'"))
    return dict(hot=dict(accountId=str(account)), recent=dict(apiTimeStart="2025-12-31T00:00:00Z"),
                crossMonth=dict(apiTimeStart="2025-11-29T00:00:00Z", apiTimeEnd="2025-12-02T00:00:00Z"),
                textMiss=dict(requestUri="/absent"), textMatch=dict(requestUri="api"),
                rare=dict(result=0, httpStatus=500, businessCode=500), none=dict(traceId="0" * 32))


def expectations(cid, rows, names):
    queries = scenarios(cid, rows)
    filters = filters_for(cid)
    expected = {}
    # There is no live traffic yet. Use the original unbounded SQL so an incorrect
    # historical window in the HTTP client cannot silently change both sides.
    for name in dict.fromkeys(["latest", *names]):
        query = queries[name]
        current = pages(rows)[name]
        records = read(cid, f"""
            SELECT json_build_object('id',l.id,'httpStatus',l.http_status,
                        'businessCode',l.business_code,'result',l.result)
            FROM ({query.reference}) keys JOIN freesia.sys_api_log l USING (id)
            ORDER BY api_time DESC,l.id DESC LIMIT 20
        """)
        data = [json.loads(line) for line in records.splitlines()]
        if name == "detail":
            expected[name] = dict(path=data[0]["id"], records=data)
            continue
        total = int(read(cid, query.count)) if name in filters else rows
        if len(data) != min(20, max(0, total - (current - 1) * 20)):
            raise RuntimeError("Reference page length mismatch")
        params = dict(WINDOW, current=current, size=20)
        params.update(filters.get(name, {}))
        expected[name] = dict(path="list?" + urlencode(params), records=data, total=total, current=current)
    return expected
