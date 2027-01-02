"""Check exact rows, rollback and invalidation against the same committed events."""

import io
import subprocess
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

from benchmark import load_fixture, parameters
from database import DATABASE, cluster, execute
from http_cases import WINDOW
from log_plans import prepare
from log_seal import ACTIVE, COLD, PARENT, install, listing, publish
from queries import TABLE, fixture_keys, read
from seal_trial import literal, main


class SealTest(unittest.TestCase):
    def test_no_external_targets_or_scale_switches(self):
        with patch("seal_trial.cluster") as start, redirect_stderr(io.StringIO()):
            for arg in ("--scale=10m", "--dsn=external", "--run=0123456789ab"):
                with self.assertRaises(SystemExit):
                    main([arg])
            start.assert_not_called()

    def test_no_cross_scope_or_ineligible_key_reuse(self):
        for kwargs in [dict(scope="FALSE"), dict(scope="organization_id=:org"),
                       dict(offset=20), dict(cursor=("2025-12-01", "unused"))]:
            original, candidate, _ = listing(dict(result=0), **kwargs)
            self.assertEqual(original.replace(TABLE, PARENT), candidate)
        with self.assertRaises(ValueError):
            listing({}, scope="user SQL")
        with self.assertRaises(ValueError):
            publish(ACTIVE)

    def test_concurrent_backfill_and_reseal(self):
        with cluster() as (run, cid):
            load_fixture(run, cid, parameters("10k"), "en", "after")
            install(cid)
            leaf = COLD[0]
            state = f"SELECT valid FROM freesia.seal_state WHERE leaf='{leaf}'::regclass"
            # The old reader must see both pre-delete data and its valid seal.
            # A stale writer that sees an invalid seal must not bypass a reseal.
            with subprocess.Popen(
                ["docker", "exec", "-i", cid, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                 "-U", DATABASE, "-d", DATABASE],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True
            ) as session:
                try:
                    session.stdin.write(f"BEGIN ISOLATION LEVEL REPEATABLE READ; {state};\n")
                    session.stdin.flush()
                    self.assertEqual(session.stdout.readline().strip(), "t")
                    execute(cid, f"DELETE FROM {leaf} WHERE id=(SELECT id FROM {leaf} ORDER BY id LIMIT 1)")
                    self.assertEqual(read(cid, state), "f")
                    session.stdin.write(f"{state}; COMMIT; BEGIN ISOLATION LEVEL REPEATABLE READ; {state};\n")
                    session.stdin.flush()
                    self.assertEqual(session.stdout.readline().strip(), "t")
                    self.assertEqual(session.stdout.readline().strip(), "f")
                    execute(cid, publish(leaf))
                    _, error = session.communicate(
                        f"\\set VERBOSITY verbose\nUPDATE {leaf} SET result=0 "
                        f"WHERE id=(SELECT id FROM {leaf} ORDER BY id LIMIT 1); COMMIT;\n", timeout=10)
                    self.assertNotEqual(session.returncode, 0)
                    self.assertIn("40001", error)
                finally:
                    if session.poll() is None:
                        session.kill()
            self.assertEqual(read(cid, state), "t")
            self.assertEqual(read(cid, "SELECT sum(n) FROM freesia.seal_groups"),
                             read(cid, f"SELECT count(*) FROM {PARENT} WHERE tableoid <> '{ACTIVE}'::regclass"))

    def test_seal_lifecycle(self):
        with cluster() as (run, cid):
            load_fixture(run, cid, parameters("10k"), "en", "after")
            _, org, at, key = fixture_keys(cid)
            install(cid)

            def check(filters, **kwargs):
                raw, trial, binds = listing(filters, **kwargs)
                binds["org"] = ("uuid", str(org))

                def rows(sql):
                    statement, call = prepare(sql, binds)
                    return read(cid, f"{statement}; {call}")

                # Raw reference follows the same mutations but never consults metadata.
                self.assertEqual(rows(raw.replace(TABLE, PARENT)), rows(trial))

            for filters in (WINDOW, dict(WINDOW, requestUri="api"), dict(WINDOW, result=0)):
                a, b, binds = listing(filters)
                self.assertEqual(read(cid, literal(a, binds)), read(cid, literal(b, binds)))
            check({}, scope="FALSE")
            check({}, scope="organization_id=:org")
            check(WINDOW, cursor=(at.isoformat() + "+00:00", str(key)))
            for offset in (5000, 9980, 10000):
                check(WINDOW, offset=offset)
            for dates in [{}, WINDOW, dict(apiTimeStart="2025-10-01T01:01:00Z"),
                          dict(apiTimeEnd="2025-10-01T12:00:00Z"),
                          dict(apiTimeStart="2025-12-31T01:00:00Z", apiTimeEnd="2025-12-31T12:00:00Z")]:
                check(dates)
                check(dict(dates, requestUri="api"))
                check(dict(dates, result=0, httpStatus=500))
            leaf = COLD[0]
            state = "SELECT count(*) FROM freesia.seal_state WHERE valid"
            execute(cid, f"""
                BEGIN;
                DELETE FROM {PARENT} WHERE id=(SELECT id FROM {leaf} ORDER BY id LIMIT 1);
                DO $$ BEGIN IF ({state}) <> 3 THEN RAISE EXCEPTION 'Still sealed'; END IF; END $$;
                ROLLBACK;
                INSERT INTO {PARENT} (client_ip,api_time,request_method,request_uri,http_status,result,cost_time_ms)
                VALUES ('192.0.2.1','2025-09-04','GET','/late',500,0,1);
            """)
            self.assertEqual(read(cid, state), "4")
            check(dict(WINDOW, requestUri="late"))
            # Backfill an old UUID with a much newer event, then edit it, then
            # delete a retained top key, republishing after each mutation.
            for change in [
                f"""INSERT INTO {PARENT}
                    (id,client_ip,api_time,request_method,request_uri,http_status,result,cost_time_ms)
                    VALUES ('00000000-0000-7000-8000-000000000001','192.0.2.1',
                            '2025-12-31 23:59:59.999999Z','GET','/late',500,0,1)""",
                f"UPDATE {leaf} SET request_uri='/edited' WHERE request_uri='/late'",
                f"DELETE FROM {PARENT} WHERE request_uri='/edited'",
                f"TRUNCATE {leaf}",
            ]:
                execute(cid, change)
                self.assertEqual(read(cid, state), "3")
                for sealed in (False, True):
                    if sealed:
                        execute(cid, publish(leaf))
                        self.assertEqual(read(cid, state), "4")
                    check(WINDOW)
                    check(dict(WINDOW, result=0))
                    check(dict(requestUri="late"))
            execute(cid, "DELETE FROM freesia.seal_state WHERE leaf='freesia.seal_0'::regclass")
            check({})
