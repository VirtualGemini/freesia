"""Exercise the real scheduled worker, never delete logs from the load generator."""

import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import date, timedelta
from threading import Event

from benchmark import HERE, variables
from database import execute
from queries import read
from reports_io import ROUNDS

# Two polls of 16 full batches and one partial batch on the third poll.
ROWS = 32_001
FIRST = date(2025, 8, 1)
SCHEDULE = "(now() AT TIME ZONE 'UTC' - interval '3 hours')::date"


def fixture():
    return ("\n" + variables(dict(cleanup_days=ROUNDS, cleanup_rows=ROWS))
            + (HERE / "datasets/cleanup.sql").read_text())


def snapshot(pg, params, removed):
    """Check the primary populations separately from the ordered August cohorts."""
    counts = read(pg, """
        SELECT (SELECT count(*) FROM freesia.sys_api_log
                WHERE api_time >= '2025-09-03' AND api_time < '2026-01-01'),
               (SELECT count(*) FROM freesia.sys_login_log WHERE event_time < '2026-01-01'),
               (SELECT count(*) FROM freesia.sys_operation_log WHERE occurred_at < '2026-01-01')
    """)
    if list(map(int, counts.split("|"))) != [params["rows"], params["controls"], params["controls"]]:
        raise RuntimeError("Primary log populations changed")
    rows = read(pg, r"""
        SELECT (created_at - interval '3 hours')::date AS cohort, count(*),
               encode(sha256(convert_to(string_agg(l::text, E'\n' ORDER BY created_at,id), 'UTF8')), 'hex')
        FROM freesia.sys_api_log l WHERE api_time < '2025-09-03' GROUP BY cohort ORDER BY cohort
    """)
    groups = [line.split("|") for line in rows.splitlines()]
    expected = [(FIRST + timedelta(days=i), ROWS if i < ROUNDS else 2) for i in range(removed, ROUNDS + 1)]
    if [(date.fromisoformat(day), int(n)) for day, n, _ in groups] != expected:
        raise RuntimeError("Unexpected cleanup survivors")
    return [digest for _, _, digest in groups]


def schedule(pg):
    return date.fromisoformat(read(pg, f"SELECT {SCHEDULE}"))


def age(day, index):
    if not 1 <= index <= ROUNDS:
        raise ValueError("No cleanup outside measured rounds")
    days = (day - FIRST).days - index
    if not 180 < days < 365000:
        raise ValueError("Unsafe cleanup threshold")
    return days


def arm(pg, day, index, marker, enabled):
    """Simulate one missed poll only after a measured write has committed."""
    previous = age(day, index - 1) if index > 1 else 365000
    days = age(day, index)
    sql = f"""
        SET statement_timeout='5s';
        DO $$
        BEGIN
            IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
               OR inet_server_addr() IS NOT NULL
               OR current_setting('freesia.fixture', true) IS DISTINCT FROM 'http'
               OR current_setting('track_commit_timestamp') <> 'on'
               OR {SCHEDULE} <> date '{day.isoformat()}'
               OR NOT EXISTS (SELECT FROM freesia.sys_bootstrap b JOIN freesia.sys_account u ON u.id=b.account_id
                              WHERE b.completed_at IS NOT NULL AND u.enabled AND u.username='fixture-owner')
               OR NOT EXISTS (SELECT FROM freesia.sys_api_log WHERE created_at='2025-08-04 03:00Z'
                              AND trace_id=md5('cleanup:{ROUNDS * ROWS}'))
               OR NOT EXISTS (SELECT FROM freesia.sys_operation_log WHERE occurred_at >= '2026-01-01'
                              AND user_agent='Trial/{int(marker)}'
                              AND action='system:mail-group:create' AND username='fixture-writer' AND result=1)
            THEN RAISE EXCEPTION 'Expected an active HTTP cleanup fixture'; END IF;

            UPDATE freesia.sys_log_policy
            SET cleanup_enabled={bool(enabled)}, cleanup_days={days}, last_run=NULL
            WHERE scope_key='global' AND retention_days=180 AND NOT auto_archive AND config_id IS NULL
              AND cleanup_days={previous} AND cleanup_enabled={index == 1 or bool(enabled)}
              AND last_run=date '{day.isoformat()}';
            IF NOT FOUND THEN RAISE EXCEPTION 'Unexpected cleanup policy'; END IF;
        END $$;
    """
    execute(pg, sql)


def activate(pg, day, index, marker, enabled, stop):
    deadline = time.monotonic() + 60
    while not stop.is_set() and time.monotonic() < deadline:
        if read(pg, f"""SELECT 1 FROM freesia.sys_operation_log WHERE occurred_at >= '2026-01-01'
                        AND user_agent='Trial/{int(marker)}' LIMIT 1""") and not stop.is_set():
            arm(pg, day, index, marker, enabled)
            return
        stop.wait(.2)
    raise RuntimeError("No measured write before cleanup deadline")


@contextmanager
def during(pg, day, index, marker, enabled):
    stop = Event()
    with ThreadPoolExecutor(max_workers=1) as workers:
        task = workers.submit(activate, pg, day, index, marker, enabled, stop)
        try:
            yield
        finally:
            stop.set()
        task.result()


def completion(pg, day, index, enabled):
    days = age(day, index) if index else 365000
    deadline = time.monotonic() + 30
    while True:
        status = read(pg, f"""
            SELECT CASE WHEN last_run IS NULL THEN 'pending'
                        WHEN last_run=date '{day.isoformat()}' THEN
                            (extract(epoch FROM pg_xact_commit_timestamp(xmin))*1000000)::bigint::text END
            FROM freesia.sys_log_policy WHERE scope_key='global' AND retention_days=180
              AND NOT auto_archive AND config_id IS NULL AND cleanup_days={days}
              AND cleanup_enabled={not index or enabled} AND {SCHEDULE}=date '{day.isoformat()}'
        """)
        if status != "pending":
            if not status:
                raise RuntimeError("Cleanup policy, watermark or UTC schedule changed")
            return int(status)
        if time.monotonic() >= deadline:
            raise RuntimeError("Cleanup watermark did not advance")
        time.sleep(.25)


def transactions(pg, rounds, completed):
    """One system receipt in each deletion transaction, including partial tails."""
    audits = read(pg, """
        SELECT target_id, (extract(epoch FROM created_at)*1000000)::bigint,
               (extract(epoch FROM pg_xact_commit_timestamp(xmin))*1000000)::bigint,
               action='system:log:api:cleanup' AND target_type='API_LOG'
               AND actor_id IS NULL AND username IS NULL AND creator_id IS NULL AND creator_name='System'
               AND result=1 AND outcome_code='OK' AND correlation_id IS NOT NULL
        FROM freesia.sys_operation_log WHERE action LIKE '%:cleanup' ORDER BY created_at,id
    """)
    sizes = [1000] * (ROWS // 1000) + [ROWS % 1000]
    events = [row.split("|") for row in audits.splitlines()]
    if [(count, valid) for count, _, _, valid in events] != [(str(n), "t") for n in sizes] * rounds:
        raise RuntimeError("Cleanup audit or batch size mismatch")
    spans = []
    for _, start, end, _ in events:
        if not end or not int(start) < int(end) <= completed or (spans and int(start) < spans[-1][1]):
            raise RuntimeError("Inconsistent cleanup transaction times")
        spans.append((int(start), int(end)))
    return spans[-len(sizes):]


def overlap(pg, markers, spans):
    # Compare timestamps from one clock. The job spans multiple worker polls;
    # waiting for the next poll must not count as time in a delete transaction.
    tags = ",".join(f"'Trial/{int(value)}'" for value in markers.values())
    starts = read(pg, f"""
        SELECT (extract(epoch FROM created_at)*1000000)::bigint, username='fixture-writer'
        FROM freesia.sys_operation_log WHERE result=1 AND user_agent IN ({tags})
          AND occurred_at >= '2026-01-01'
          AND ((action='system:log:api:query' AND username='fixture-reader')
            OR (action='system:mail-group:create' AND username='fixture-writer'))
    """)
    first, last = spans[0][0], spans[-1][1]
    result = dict(cycle_ms=(last-first)/1000, batch_ms=sum(b-a for a, b in spans)/1000,
                  cycle_reads=0, cycle_writes=0, batch_reads=0, batch_writes=0)
    for line in starts.splitlines():
        stamp, writer = line.split("|")
        at = int(stamp)
        kind = "writes" if writer == "t" else "reads"
        if first <= at < last:
            result["cycle_" + kind] += 1
            if any(a <= at < b for a, b in spans):
                result["batch_" + kind] += 1
    return result


def reconcile(pg, report, day, original, trial, markers):
    index = trial["round"]
    enabled = report["cleanup"]["mode"] == "run"
    removed = index if enabled else 0
    completed = completion(pg, day, index, enabled)
    spans = transactions(pg, removed, completed)
    if read(pg, "SELECT EXISTS (SELECT FROM freesia.sys_log_archive)") != "f":
        raise RuntimeError("Unexpected archive during cleanup")
    if snapshot(pg, report["dataset"]["parameters"], removed) != original[removed:]:
        raise RuntimeError("Cleanup changed retained logs")
    evidence = trial["cleanup"] = dict(deleted=ROWS if spans else 0, audited=len(spans),
                                       remaining=(ROUNDS - removed) * ROWS + 2,
                                       cleanup_days=age(day, index) if index else 365000)
    if spans:
        evidence.update(overlap(pg, markers, spans))
        if (not evidence["cycle_reads"] or not evidence["cycle_writes"]
                or not (evidence["batch_reads"] or evidence["batch_writes"])):
            raise RuntimeError("Insufficient foreground overlap with cleanup")
