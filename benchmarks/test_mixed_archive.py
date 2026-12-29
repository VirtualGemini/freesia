"""Synthetic maintenance windows and independent archive integrity checks."""

import hashlib
import io
import json
import unittest
import zipfile
from unittest.mock import patch
from uuid import uuid4

import mixed_archive as archive
from benchmark import dataset, parameters
from database import cluster, execute
from http_cases import expectations
from mixed_reads import STREAMS
from queries import read
from reports_io import ROUNDS


class ArchiveTest(unittest.TestCase):
    def test_older_fixture_does_not_change_the_query_oracle(self):
        with cluster() as (_, pg):
            execute(pg, dataset("en", parameters("10k")) + archive.fixture())
            self.assertEqual(int(read(pg, "SELECT count(*) FROM freesia.sys_api_log")),
                             10_000 + ROUNDS * archive.ROWS)
            cases = expectations(pg, 10_000, STREAMS)
            self.assertEqual(cases["latest"]["total"], 10_000)
            self.assertEqual(cases["hot"]["total"], 2_000)
            self.assertEqual(cases["rare"]["total"], 10)
            hashes = {archive.snapshot(pg, index) for index in range(1, ROUNDS + 1)}
            self.assertEqual(len(hashes), ROUNDS)
            execute(pg, "DELETE FROM freesia.sys_api_log WHERE created_at='2025-08-01'")
            with self.assertRaisesRegex(RuntimeError, "row count"):
                archive.snapshot(pg, 1)
        for index in (0, ROUNDS + 1):
            with self.assertRaises(ValueError):
                archive.period(index)

    def test_zip_and_manifest_cannot_substitute_for_ordered_row_checks(self):
        job = uuid4()
        rows = [dict(id=str(uuid4()), httpStatus=200) for _ in range(2)]

        def pack(events, **changes):
            logs = b"".join(json.dumps(row).encode() + b"\n" for row in events)
            manifest = dict(version=1, archiveId=str(job), kind="api", part=1, records=len(rows),
                            startInclusive="2025-08-01T00:00:00Z", endExclusive="2025-08-02T00:00:00Z",
                            logsSha256=hashlib.sha256(logs).hexdigest())
            output = io.BytesIO()
            with zipfile.ZipFile(output, "w") as z:
                z.writestr("logs.jsonl", logs)
                z.writestr("manifest.json", json.dumps(dict(manifest, **changes)))
            return output.getvalue()

        def verify(data):
            archive.verify_zip(data, hashlib.sha256(data).hexdigest(), job, 1, 1, rows)

        verify(pack(rows))
        for bad in (pack(rows[::-1]), pack(rows[:1]), pack(rows[:1] * 2), pack(rows, logsSha256="0"*64),
                    pack(rows, part=2), pack(rows, archiveId=str(uuid4())), pack(rows, records=1),
                    pack(rows, endExclusive="2025-08-03T00:00:00Z"), pack([rows[0], dict(rows[1], httpStatus=500)])):
            with self.assertRaises(RuntimeError):
                verify(bad)
        with self.assertRaisesRegex(RuntimeError, "checksum"):
            archive.verify_zip(pack(rows), "0"*64, job, 1, 1, rows)

    def test_receipt_rejection_and_bounded_drain(self):
        key = "01900000-0000-7000-8000-000000000001"
        trace = "a" * 32
        for line in ("", f"wrong {key} {trace}", f"archive {uuid4()} {trace}", f"archive {key} {trace}'"):
            with self.assertRaises(ValueError):
                archive.reconcile("pg", 1, {}, line)
        with patch("mixed_archive.read", return_value="RUNNING"), \
                patch("mixed_archive.time.monotonic", side_effect=[0, 31]):
            with self.assertRaisesRegex(RuntimeError, "drain deadline"):
                archive.reconcile("pg", 1, {}, f"archive {key} {trace}")

    def test_only_the_matching_round_and_running_interval_count(self):
        with cluster() as (_, pg):
            execute(pg, dataset("en", parameters("10k")))
            archive.totals(pg, 0)
            job = execute(pg, f"""
                INSERT INTO freesia.sys_account(username,password_hash)
                VALUES ('fixture-archiver','$argon2id$disabled');
                INSERT INTO freesia.sys_log_archive(kind,start_at,end_at,config_id,config_name,actor_id,
                  username,creator_id,creator_name,state,expected,processed,created_at,started_at,finished_at)
                SELECT 'api','2025-08-01','2025-08-02',f.id,f.name,u.id,u.username,u.id,u.username,
                  'DONE',{archive.ROWS},{archive.ROWS},'2026-01-01','2026-01-02','2026-01-03'
                FROM freesia.sys_account u CROSS JOIN freesia.sys_file_config f
                WHERE u.username='fixture-archiver' AND f.storage=1 RETURNING id
            """)
            trace = uuid4().hex
            execute(pg, f"""
                INSERT INTO freesia.sys_operation_log(actor_id,username,creator_id,creator_name,action,
                    target_type,target_id,result,outcome_code,trace_id,correlation_id,occurred_at,
                    user_agent,operation_context)
                SELECT CASE WHEN manual THEN actor_id END, CASE WHEN manual THEN username END,
                       CASE WHEN manual THEN actor_id END, CASE WHEN manual THEN username ELSE 'System' END,
                       'system:log:api:archive' || CASE WHEN manual THEN '' ELSE '-complete' END,
                       'LOG_ARCHIVE',id::text,1,'OK',CASE WHEN manual THEN '{trace}' END,uuidv7(),now(),
                       CASE WHEN manual THEN 'Archive/1' END,
                       jsonb_build_object('logKind','API','mode','MANUAL','startAt','2025-08-01T00:00:00Z',
                           'endAt','2025-08-02T00:00:00Z','storageName',config_name,'expectedRecords',expected,
                           'processedRecords',CASE WHEN manual THEN 0 ELSE processed END)
                FROM freesia.sys_log_archive CROSS JOIN (VALUES (true),(false)) AS flags(manual);
                INSERT INTO freesia.sys_operation_log(username,action,result,outcome_code,occurred_at,
                                                       user_agent,created_at)
                VALUES ('fixture-reader','system:log:api:query',1,'OK',now(),'Trial/9','2026-01-02'),
                       ('fixture-writer','system:mail-group:create',1,'OK',now(),'Trial/16','2026-01-01'),
                       ('fixture-writer','system:mail-group:create',1,'OK',now(),'Trial/8','2026-01-02'),
                       ('fixture-writer','system:mail-group:create',1,'OK',now(),'Trial/16','2026-01-03')
            """)

            def check():
                return archive.verify_job(pg, job, trace, 1, dict(latest=9, createGroup=16))

            with self.assertRaisesRegex(RuntimeError, "part count"):
                check()
            with patch("mixed_archive.verify_volumes", return_value=31):
                with self.assertRaisesRegex(RuntimeError, "overlap"):
                    archive.require_overlap(check())
                execute(pg, """UPDATE freesia.sys_operation_log SET user_agent='Trial/16'
                               WHERE user_agent='Trial/8'""")
                actual = check()
                archive.require_overlap(actual)
                self.assertEqual((actual["overlapping_reads"], actual["overlapping_writes"]), (1, 1))
                execute(pg, """UPDATE freesia.sys_operation_log SET operation_context=NULL
                               WHERE action='system:log:api:archive-complete'""")
                with self.assertRaisesRegex(RuntimeError, "audit"):
                    check()
                execute(pg, "UPDATE freesia.sys_log_archive SET processed=expected-1")
                with self.assertRaisesRegex(RuntimeError, "incomplete"):
                    check()
