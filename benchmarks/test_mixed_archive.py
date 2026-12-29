"""Synthetic maintenance windows and independent archive integrity checks."""

import hashlib
import io
import json
import unittest
import zipfile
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
