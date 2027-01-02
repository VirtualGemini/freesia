"""Verify projections and transaction boundaries without asserting a planner choice."""

import io
import subprocess
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

from benchmark import load_fixture, parameters
from database import DATABASE, cluster, execute
from http_cases import WINDOW
from log_plans import prepare
from late_index import guard, install, listing, refresh
from queries import TABLE, fixture_keys, read
from late_trial import LATE, literal, main

START = WINDOW["apiTimeStart"]
CUT = "2025-12-31T23:00:00Z"
END = "2026-01-01T00:00:00Z"


class LateIndexTest(unittest.TestCase):
    def test_no_external_or_scale_flags(self):
        with patch("late_trial.cluster") as start, redirect_stderr(io.StringIO()):
            for arg in ("--scale=10m", "--dsn=external", "--run=0123456789ab"):
                with self.assertRaises(SystemExit):
                    main([arg])
            start.assert_not_called()

    def test_fail_closed(self):
        for filters, kwargs in [
            ({}, dict(scope="FALSE")), (WINDOW, dict(scope="organization_id=:org")),
            (dict(traceId="missing"), {}), (dict(accountId="unused"), {}),
            (dict(result=0), dict(cursor=("unused", "unused"))),
        ]:
            raw, model, _ = listing(filters, **kwargs)
            self.assertEqual(raw, model)
        with self.assertRaises(ValueError):
            listing({}, scope="custom SQL")
        with self.assertRaises(ValueError):
            refresh(CUT, END)
        with self.assertRaises(ValueError):
            guard(WINDOW["apiTimeEnd"])

    def test_read_and_refresh(self):
        with cluster() as (run, cid):
            load_fixture(run, cid, parameters("10k"), "zh", "after")
            _, org, at, key = fixture_keys(cid)
            install(cid, START, CUT)

            def check(filters, **kwargs):
                raw, model, binds = listing(filters, **kwargs)
                binds["org"] = ("uuid", str(org))

                def rows(sql):
                    statement, call = prepare(sql, binds)
                    return read(cid, f"{statement}; {call}")

                self.assertEqual(rows(raw), rows(model), (filters, kwargs))

            a, b, params = listing(WINDOW)
            self.assertEqual(read(cid, literal(a, params)), read(cid, literal(b, params)))
            check({}, scope="FALSE")
            check({}, scope="organization_id=:org")
            check(WINDOW, cursor=(at.isoformat() + "+00:00", str(key)))
            for offset in (80, 5000, 9980, 10000):
                check(WINDOW, offset=offset)
            for dates in [{}, WINDOW, dict(apiTimeStart="2025-10-01T01:01:00Z"),
                          dict(apiTimeEnd="2025-10-01T12:00:00Z"),
                          dict(apiTimeStart=CUT, apiTimeEnd=CUT)]:
                check(dates)
                check(dict(dates, result=0, httpStatus=500))
                check(dict(dates, requestUri="api"), offset=20)

            for sql in (guard(START), refresh(START, END)):
                with self.assertRaises(subprocess.CalledProcessError):
                    execute(cid, sql)
            execute(cid, f"BEGIN; {LATE}; ROLLBACK;")
            self.assertEqual(read(cid, "SELECT count(*) FROM freesia.invalid_days"), "0")
            # An older transaction writes after publication. It cannot see
            # the new summary, but its insert must use the current fence.
            state = "SELECT sum(n) FROM freesia.daily_counts"
            with subprocess.Popen(
                ["docker", "exec", "-i", cid, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                 "-U", DATABASE, "-d", DATABASE], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                stderr=subprocess.PIPE, text=True
            ) as session:
                try:
                    session.stdin.write(f"BEGIN ISOLATION LEVEL REPEATABLE READ; {state};\n")
                    session.stdin.flush()
                    self.assertLess(int(session.stdout.readline()), 10000)
                    session.stdin.write(f"SAVEPOINT before_read; SELECT count(*) FROM {TABLE};\n")
                    session.stdin.flush()
                    self.assertEqual(session.stdout.readline().strip(), "10000")
                    with self.assertRaises(subprocess.CalledProcessError) as busy:
                        execute(cid, guard(END))
                    self.assertIn("could not obtain lock", busy.exception.stderr)
                    session.stdin.write("ROLLBACK TO before_read; SELECT 1;\n")
                    session.stdin.flush()
                    self.assertEqual(session.stdout.readline().strip(), "1")
                    execute(cid, guard(END) + refresh(START, END))
                    self.assertEqual(read(cid, state), "10000")
                    _, error = session.communicate(LATE.replace("22:59:59.999999", "23:00:00") + "; COMMIT;", timeout=10)
                    self.assertEqual(session.returncode, 0, error)
                finally:
                    if session.poll() is None:
                        session.kill()
            self.assertEqual(read(cid, "SELECT count(*) FROM freesia.invalid_days"), "0")
            self.assertEqual(read(cid, f"SELECT count(*) FROM {TABLE} WHERE api_time<accepted_from"), "1")
            with self.assertRaises(subprocess.CalledProcessError) as stale:
                execute(cid, LATE.replace("(api_time,", "(accepted_from,api_time,")
                        .replace("VALUES (", "VALUES ('-infinity',"))
            self.assertIn("reject_stale_fence", stale.exception.stderr)
            check(WINDOW)
            # A partial rebuild does not absorb late rows, nor count tail deltas twice.
            execute(cid, refresh(START, CUT) + LATE)
            check(WINDOW)
            check(dict(WINDOW, requestUri="late"))
            check(dict(WINDOW, result=0, businessCode=500))
            check(WINDOW, offset=80)
            for change in [
                LATE,
                f"UPDATE {TABLE} SET api_time='2025-12-01' WHERE request_uri='/Api/Late'",
                f"DELETE FROM {TABLE} WHERE request_uri='/Api/Late'",
                f"UPDATE {TABLE} SET api_time='2025-12-30' WHERE id='{key}'",
                f"DELETE FROM {TABLE} WHERE api_time<'2025-09-10'",
                "DELETE FROM freesia.daily_counts WHERE starts<'2025-10-01'",
                "DELETE FROM freesia.daily_counts",
                f"TRUNCATE {TABLE}",
            ]:
                execute(cid, change)
                for rebuild in (False, True):
                    if rebuild:
                        execute(cid, refresh(START, END))
                    check({})
                    check(dict(requestUri="late"))
                    check(dict(WINDOW, result=0, businessCode=500))
                    check(WINDOW, offset=5000)
