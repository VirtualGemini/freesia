"""Complete sent-message statements mirrored from MailRecordQueries.page."""

import json
from dataclasses import dataclass
from datetime import datetime
from uuid import UUID

import mail_records
from queries import read

ORDER = " ORDER BY created_at DESC,id DESC"
FIRST = "LEFT JOIN (SELECT * FROM filtered" + ORDER + " LIMIT 20 OFFSET {offset}) m ON true"
JUMP = """
    LEFT JOIN freesia.mail_message m ON m.id=ANY(CASE
        WHEN totals.total <= {offset} THEN ARRAY[]::uuid[]
        WHEN {offset} <= totals.total - {offset} THEN
            ARRAY(SELECT id FROM filtered ORDER BY created_at DESC,id DESC LIMIT 20 OFFSET {offset})
        ELSE ARRAY(SELECT id FROM filtered ORDER BY created_at,id
                   LIMIT least(20, totals.total - {offset})
                   OFFSET greatest(0, totals.total - {offset} - 20))
    END)
"""
FULL = """
    WITH filtered AS NOT MATERIALIZED (SELECT m.* FROM freesia.mail_message m WHERE {predicate}),
    totals AS (SELECT count(*) AS total FROM filtered)
    SELECT totals.total,m.id,m.purpose,m.language,m.created_at,m.finished_at,m.result,m.acceptance,
           m.record_confirmed,m.attempt_count,l.account_id,l.account_name,
           t.display_code,t.role,t.masked_address,t.result AS target_result
    FROM totals {messages}
    LEFT JOIN LATERAL (SELECT a.account_id,a.account_name FROM freesia.mail_attempt a
                       WHERE a.message_id=m.id ORDER BY a.id DESC LIMIT 1) l ON true
    LEFT JOIN freesia.mail_target t ON t.message_id=m.id
    ORDER BY m.created_at DESC,m.id DESC,t.id
"""


@dataclass(frozen=True)
class MessageQuery:
    expected: dict
    full: str
    baseline: str

    def statements(self):
        return {"full": self.full}


def scenarios(cid, messages, names):
    expected = mail_records.expectations(cid, messages, names, lookahead=True)
    cases = {}
    for name in names:
        page = expected[name]
        offset = (page["page"] - 1) * 20
        predicate = "TRUE"
        if name == "mailSender":
            sender = mail_records.sender_id(cid)
            predicate = f"EXISTS(SELECT 1 FROM freesia.mail_attempt a WHERE a.message_id=m.id AND a.account_id='{sender}')"
        elif name == "mailEmpty":
            predicate = "m.purpose='ACCOUNT_TEST'"
        original = FIRST.format(offset=offset)
        join = original
        if page["previous"]:
            # Resolve the boundary outside the timed statement.
            key = UUID(expected[page["previous"]]["records"][-1]["id"])
            at = datetime.fromisoformat(read(cid, f"""
                SELECT to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS.US')
                FROM freesia.mail_message WHERE id='{key}'
            """)).isoformat(timespec="microseconds")
            join = (f"LEFT JOIN (SELECT * FROM filtered WHERE (created_at,id)<('{at}+00','{key}')"
                    + ORDER + " LIMIT 21) m ON true")
        elif page["page"] > 2:
            join = JUMP.format(offset=offset)
        cases[name] = MessageQuery(page, FULL.format(predicate=predicate, messages=join),
                                   FULL.format(predicate=predicate, messages=original) if join != original else "")
    return cases


def verify(cid, case):
    """Compare every joined row in wire order, including the lookahead's targets."""
    page = case.expected
    for sql, limit in ((case.full, 21), (case.baseline, 20)):
        if not sql:
            continue
        rows = read(cid, f"""
            SELECT json_build_array(total,id,purpose,result,account_id,account_name,attempt_count,
                                    display_code,role,masked_address,target_result) FROM ({sql}) p
        """).splitlines()
        expected = [[page["total"], row["id"], row["purpose"], row["result"], row["accountId"],
                     row["accountName"], row["attemptCount"], t["code"], t["role"], t["address"], t["result"]]
                    for row in page["records"][:limit] for t in row["targets"]]
        if not expected:
            expected = [[page["total"]] + [None] * 10]
        if [json.loads(row) for row in rows] != expected:
            raise RuntimeError("Message page or recipient mismatch")
    return page["total"], min(20, len(page["records"]))
