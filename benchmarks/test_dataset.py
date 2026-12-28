"""Exercise both product migrations, scale limits and reproducibility."""

import io
import json
import unittest
from contextlib import redirect_stderr
from unittest.mock import patch

from benchmark import GIB, check_space, dataset, main, parameters
from database import cluster, execute


class DatasetTest(unittest.TestCase):
    def test_smoke_cannot_be_promoted_to_a_large_load(self):
        cases = (
            ["smoke", "--scale", "100m"],
            ["prepare", "--scale", "1m"],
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

    def test_smoke_matches_across_languages_and_batches(self):
        fingerprints = []
        for language, batch in (("en", 5000), ("zh", 3001)):
            with self.subTest(language=language), cluster() as (_, cid):
                params = dict(parameters("10k"), batch=batch)
                result = json.loads(execute(cid, dataset(language, params)))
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
        self.assertEqual(fingerprints[0], fingerprints[1])
