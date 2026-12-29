"""Reconcile private k6 receipts against committed state outside the timed window."""

import re
import time
from uuid import UUID

from queries import read


def receipts(lines, expected):
    """Four VUs can finish out of order. Require a bijection, not just a count."""
    result = {}
    ids, traces = set(), set()
    for line in lines:
        index, key, trace = line.split()
        entity = UUID(key)
        if (entity.version != 7 or str(entity) != key or not re.fullmatch("[0-9a-f]{32}", trace)
                or key in ids or trace in traces or int(index) in result):
            raise ValueError("Invalid or duplicate write receipt")
        ids.add(key)
        traces.add(trace)
        result[int(index)] = (key, trace)
    if set(result) != set(range(expected)):
        raise ValueError("Incomplete write receipts")
    return result


def reconcile(pg, number, lines, expected, cumulative):
    return verify(pg, number, receipts(lines, expected), cumulative)


def verify(pg, number, entries, cumulative):
    # In a continuous series, indices span all windows in this round.
    expected = len(entries)
    marker = f"Trial/{int(number)}"
    # Compare untrusted response values in memory, never interpolate them in SQL.
    writer = "(SELECT id FROM freesia.sys_account WHERE username='fixture-writer' AND NOT deleted)"
    groups = read(pg, f"""
        SELECT id, name, sort FROM freesia.mail_group
        WHERE creator_id={writer} AND creator_name='fixture-writer' AND NOT enabled AND NOT deleted
          AND name LIKE 'Mixed-{marker}-%'
    """)
    total = read(pg, "SELECT count(*) FROM freesia.mail_group WHERE name LIKE 'Mixed-%' OR creator_id IS NOT NULL")
    wanted = [f"{key}|Mixed-{marker}-{index}|{index}" for index, (key, _) in entries.items()]
    if int(total) != cumulative or sorted(groups.splitlines()) != sorted(wanted):
        raise RuntimeError("Committed group mismatch")

    operations = read(pg, f"""
        SELECT target_id, trace_id, (actor_id={writer} AND username='fixture-writer'
               AND action='system:mail-group:create' AND target_type='MAIL_GROUP'
               AND result=1 AND outcome_code='OK' AND correlation_id IS NOT NULL)
        FROM freesia.sys_operation_log
        WHERE occurred_at >= '2026-01-01' AND user_agent='{marker}'
    """)
    if sorted(operations.splitlines()) != sorted(f"{key}|{trace}|t" for key, trace in entries.values()):
        raise RuntimeError("Write operation audit mismatch")

    # Only access logs are asynchronous. Never retry the business command.
    deadline = time.monotonic() + 10
    wanted = sorted(f"{trace}|t" for _, trace in entries.values())
    while True:
        access = read(pg, f"""
            SELECT trace_id, (account_id={writer} AND username='fixture-writer'
                   AND request_uri='/api/mail-group/create' AND request_method='POST'
                   AND http_status=200 AND business_code=200 AND result=1)
            FROM freesia.sys_api_log
            WHERE api_time >= '2026-01-01' AND user_agent='{marker}'
        """).splitlines()
        if sorted(access) == wanted:
            return dict(committed=expected, audited=expected, access_audited=expected)
        if len(access) >= expected or time.monotonic() >= deadline:
            raise RuntimeError("Write access audit mismatch")
        time.sleep(.1)
