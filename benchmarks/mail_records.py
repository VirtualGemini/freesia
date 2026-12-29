"""Message-level OFFSET oracle, independent of the server's joins and cursor."""

import json
from urllib.parse import urlencode
from uuid import UUID

from queries import read

PATH = "/mail-record/page"
CASES = ("mailFirst", "mailNext", "mailHalf", "mail90", "mailContinue", "mailLast", "mailSender", "mailEmpty")


def sender_id(pg):
    return UUID(read(pg, "SELECT DISTINCT account_id FROM freesia.mail_attempt WHERE account_name='sender-0'"))


def expectations(pg, messages, names, *, lookahead=False):
    deep = 1 + messages * 9 // 200
    pages = dict(mailFirst=1, mailNext=2, mailHalf=1 + messages // 40, mail90=deep,
                 mailContinue=deep + 1, mailLast=messages // 20, mailSender=2, mailEmpty=1)
    previous = {"mailNext": "mailFirst", "mailContinue": "mail90"}
    cases = {}
    for name in dict.fromkeys([previous[n] for n in names if n in previous] + list(names)):
        number = pages[name]
        params = dict(page=number, size=20)
        where = "TRUE"
        if name == "mailSender":
            sender = sender_id(pg)
            params["accountId"] = str(sender)
            where = f"m.id IN (SELECT message_id FROM freesia.mail_attempt WHERE account_id='{sender}')"
        elif name == "mailEmpty":
            params["purpose"] = "ACCOUNT_TEST"
            where = "m.purpose='ACCOUNT_TEST'"
        total = int(read(pg, f"SELECT count(*) FROM freesia.mail_message m WHERE {where}"))
        expected = {"mailSender": messages // 7, "mailEmpty": 0}.get(name, messages)
        if total != expected:
            raise RuntimeError("Unexpected message count")
        limit = 21 if lookahead and name in previous else 20
        rows = read(pg, f"""
            SELECT json_build_object('id',m.id, 'result',m.result, 'purpose',m.purpose,
                'accountId',(SELECT account_id FROM freesia.mail_attempt WHERE message_id=m.id ORDER BY id DESC LIMIT 1),
                'accountName',(SELECT account_name FROM freesia.mail_attempt WHERE message_id=m.id ORDER BY id DESC LIMIT 1),
                'attemptCount',(SELECT count(*) FROM freesia.mail_attempt WHERE message_id=m.id),
                'targets',(SELECT json_agg(json_build_object('code',display_code,'role',role,
                    'address',masked_address,'result',result) ORDER BY id) FROM freesia.mail_target WHERE message_id=m.id))
            FROM freesia.mail_message m WHERE {where}
            ORDER BY m.created_at DESC,m.id DESC LIMIT {limit} OFFSET {(number - 1) * 20}
        """)
        records = [json.loads(line) for line in rows.splitlines()]
        if len(records) != min(limit, max(0, total - (number - 1) * 20)):
            raise RuntimeError("Invalid message reference page")
        cases[name] = dict(path=PATH + "?" + urlencode(params), page=number, total=total,
                           previous=previous.get(name), records=records)
    return cases
