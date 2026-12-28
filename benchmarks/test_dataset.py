"""Exercise both product migrations, scale limits and reproducibility."""

import io
import json
import subprocess
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

from benchmark import GIB, HERE, check_space, dataset, index_build, main, parameters
from database import cluster, execute


class DatasetTest(unittest.TestCase):
    def test_smoke_cannot_be_promoted_to_a_large_load(self):
        cases = (
            ["smoke", "--scale", "100m"],
            ["prepare", "--scale", "1m"],
            ["prepare", "--scale", "100m", "--index-build", "after"],
            ["prepare", "--scale", "10k", "--index-build", "skip"],
            ["prepare", "--scale", "100m", "--confirm-large", "10m"],
            ["prepare", "--scale", "100000000"],
        )
        with patch("benchmark.prepare") as prepare, redirect_stderr(io.StringIO()):
            for args in cases:
                with self.subTest(args=args), self.assertRaises(SystemExit) as error:
                    main(args)
                self.assertEqual(error.exception.code, 2)
            prepare.assert_not_called()

    def test_large_profile_requires_disk_headroom_without_loading_rows(self):
        params = parameters("100m")
        self.assertEqual(params["rows"], 100_000_000)
        self.assertEqual(params["controls"], 1_000_000)
        with self.assertRaises(RuntimeError):
            check_space(params["rows"], 150 * GIB)
        check_space(params["rows"], 200 * GIB)

    def test_only_the_largest_profile_defers_indexes_by_default(self):
        for scale in ("10k", "100k", "1m", "10m"):
            self.assertEqual(index_build(scale, None), "during")
        self.assertEqual(index_build("100m", None), "after")
        self.assertEqual(index_build("100m", "during"), "during")
        self.assertEqual(index_build("10m", "after"), "after")

    def test_reject_deferral_on_populated_table(self):
        with cluster() as (_, cid):
            execute(cid, dataset("en", parameters("10k")))
            with self.assertRaises(subprocess.CalledProcessError) as error:
                execute(cid, (HERE / "datasets/defer_indexes.sql").read_text())
            self.assertIn("empty, socket-only", error.exception.stderr)

    def test_smoke_matches_across_languages_batches_and_index_builds(self):
        fingerprints = []
        definitions = {}
        for language, batch, build in (("en", 5000, "during"), ("zh", 3001, "during"),
                                       ("en", 3001, "after"), ("zh", 5000, "after")):
            with self.subTest(language=language, build=build), cluster() as (_, cid):
                params = dict(parameters("10k"), batch=batch)
                result = json.loads(execute(cid, dataset(language, params, build)))
                indexes = execute(cid, """
                    SELECT pg_get_indexdef(indexrelid), obj_description(indexrelid, 'pg_class'),
                           indisvalid, indisready, indislive
                    FROM pg_index WHERE indrelid = 'freesia.sys_api_log'::regclass ORDER BY 1
                """)
                self.assertIn("ix_api_log_time", indexes)
                self.assertEqual(definitions.setdefault(language, indexes), indexes)
                self.assertTrue(result["checks"])
                for name, passed in result["checks"].items():
                    self.assertIs(passed, True, name)
                self.assertEqual(result["api"]["rows"], 10_000)
                self.assertGreater(result["api_index_bytes"], 0)
                self.assertGreater(result["wal_generated_bytes"], 0)
                # Hash the whole synthetic table only for the small CI profile.
                rows = execute(cid, """
                    SELECT encode(sha256(convert_to(string_agg(row_to_json(l)::text, E'\\n' ORDER BY id),
                                                    'UTF8')), 'hex')
                    FROM freesia.sys_api_log l
                """)
                self.assertEqual(len(rows), 64)
                fingerprints.append((rows, result["page_sha256"]))
        self.assertEqual(len(fingerprints), 4)
        self.assertEqual(len(set(fingerprints)), 1)
