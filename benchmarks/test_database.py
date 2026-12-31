"""Integration checks against disposable PostgreSQL, never the application stack."""

import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch

from database import cluster, container, docker, execute, wait_ready

GUARD = (Path(__file__).parent / "datasets/guard.sql").read_text()


class IsolationTest(unittest.TestCase):
    def test_invalid_run_is_rejected_before_docker(self):
        with patch("database.docker") as call:
            for name in ("", "freesia-test", ".*", "0123456789ab0", "1234567890az"):
                with self.assertRaises(ValueError):
                    container(name)
            call.assert_not_called()

    def test_jdbc_load_is_socket_only_before_isolated_loopback(self):
        with self.assertRaises(ValueError), cluster(keep=True, jdbc=True):
            self.fail("Must not retain a JDBC fixture")
        with cluster(jdbc=True) as (run, cid):
            execute(cid, GUARD)
            execute(cid, "ALTER SYSTEM SET listen_addresses='127.0.0.1'")
            docker("restart", cid)
            wait_ready(cid)
            self.assertEqual(execute(cid, "SHOW listen_addresses"), "127.0.0.1")
            self.assertEqual(docker("inspect", "--format", "{{.HostConfig.NetworkMode}}", cid), "none")
            self.assertFalse(docker("port", cid))
            with self.assertRaises(subprocess.CalledProcessError):
                execute(cid, GUARD)
        with self.assertRaises(RuntimeError):
            container(run)

    def test_refuse_populated_and_foreign_databases_and_release_volume(self):
        with self.assertRaises(subprocess.CalledProcessError) as populated:
            with cluster(keep=True) as (run, cid):
                self.assertEqual(container(run), cid)
                volume = docker("inspect", "--format", "{{(index .Mounts 0).Name}}", cid)
                self.assertTrue(volume)
                self.assertEqual(docker("inspect", "--format", "{{.HostConfig.NetworkMode}}", cid), "none")
                execute(cid, GUARD)
                with self.assertRaises(subprocess.CalledProcessError) as foreign:
                    execute(cid, "\\connect postgres\n" + GUARD)
                self.assertIn("socket-only", foreign.exception.stderr)
                execute(cid, "CREATE SCHEMA freesia;")
                execute(cid, GUARD)
        self.assertIn("socket-only", populated.exception.stderr)
        with self.assertRaises(RuntimeError):
            container(run)
        self.assertNotIn(volume, docker("volume", "ls", "-q").splitlines())
