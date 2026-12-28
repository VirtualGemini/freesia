"""Reject failed runs and incomplete transaction logs, even with a TPS line."""

import subprocess
import unittest

from database import cluster, docker
from pgbench import measure, parse


class PgbenchTest(unittest.TestCase):
    def test_nearest_rank_and_tail_sample_floors(self):
        for n in (1, 99, 100, 1000):
            with self.subTest(n=n):
                report = self.parse_times(n)
                self.assertEqual(report["samples"], n)
                self.assertEqual(report["cgroup"], {"usage_usec": 110, "lifetime_memory_peak_bytes": 9876})
                self.assertEqual(report["p50_ms"], ((n + 1) // 2) / 1000)
                self.assertEqual(report["p95_ms"], n * 0.95 / 1000 if n >= 100 else None)
                self.assertEqual(report["p99_ms"], 0.990 if n == 1000 else None)
                self.assertEqual(report["tps"], 42.5)

    @staticmethod
    def parse_times(n, failed=0, rows=None):
        if rows is None:
            rows = [f"0 {i} {i} 0 123 456" for i in range(n, 0, -1)]
        summary = (f"number of transactions actually processed: {n}/{n}\n"
                   f"number of failed transactions: {failed} (0.000%)\n"
                   "tps = 42.500000 (without initial connection time)\n")
        raw = "usage_usec 40\n---\n" + summary + "---\nusage_usec 150\nmemory.peak 9876\n---\n"
        return parse(raw + "\n".join(rows), 1, n)

    def test_missing_duplicate_failed_and_out_of_range_transactions(self):
        with self.assertRaises(ValueError):
            self.parse_times(2, failed=1)
        first = "0 1 1 0 123 456"
        for last in ("", first, "1 2 3 0 123 456", "0 2 failed 0 123 456", "0 2 -1 0 123 456"):
            with self.subTest(last=last), self.assertRaises(ValueError):
                self.parse_times(2, rows=[first, last])

    def test_socket_only_read_only_clients_and_cleanup(self):
        with cluster() as (_, cid):
            result = measure(cid, "SELECT 1", 8, 15)
            self.assertEqual(result["samples"], 120)
            self.assertGreater(result["tps"], 0)
            self.assertIsNotNone(result["p95_ms"])
            with self.assertRaises(subprocess.CalledProcessError) as error:
                measure(cid, "CREATE TABLE forbidden(i int)", 1, 1)
            self.assertIn("read-only", error.exception.stderr)
            self.assertFalse(docker("exec", cid, "find", "/tmp", "-name", "pgbench_log.*"))
