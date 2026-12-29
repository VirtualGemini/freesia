"""Exercise actual scenario accounting without an application or a reachable target."""

import json
import secrets
import unittest
from contextlib import ExitStack

from database import docker
from http_stack import K6, service
from k6_runner import install, run_k6


class MixedK6Test(unittest.TestCase):
    def test_isolate_scenario_metrics_and_do_not_export_setup(self):
        name = "freesia-http-" + secrets.token_hex(6)
        with ExitStack() as stack:
            network = docker("network", "create", "--internal", name)
            stack.callback(docker, "network", "rm", network)
            # Loop back to the k6 container itself, with no server on port 8080.
            cid = service(stack, name, "k6", K6, 1, "256m", "exec sleep infinity", "--network-alias", "admin")
            install(cid)
            docker("exec", "-i", cid, "sh", "-ec", "cat >/tmp/probe.ts", sql="""
                import { outcome } from './mixed.ts'
                export { options, default, handleSummary } from './mixed.ts'
                export function setup() {
                  const bad = {status: 200, body: '{"code":200,"msg":"ok","data":{}}'}
                  if (outcome(bad, 'latest') !== 'wrong' ||
                      outcome({status: 500}, 'latest') !== 'failures' ||
                      outcome({error_code: 1050}, 'latest') !== 'timeouts') {
                    throw new Error('Unexpected outcome classification')
                  }
                  return {token:'never-export', paths:{detail:'/a', latest:'/b'}}
                }
            """)
            streams = dict(detail=dict(rate=2, offset=0, marker="Trial/1"),
                           latest=dict(rate=1, offset=100, marker="Trial/2"))
            raw = run_k6(cid, dict(seconds=2, vus=2, streams=streams), "probe")
            self.assertNotIn("never-export", raw)
            results = json.loads(raw)
            self.assertEqual(set(results), set(streams))
            for case, spec in streams.items():
                result = results[case]
                n = 2 * spec["rate"]
                for key in ("iterations", "http_reqs", "failures"):
                    self.assertEqual(result[key], n)
                for key in ("latency", "lag", "finish"):
                    self.assertEqual(result[key]["count"], n)
                for key in ("dropped_iterations", "valid", "wrong", "timeouts"):
                    self.assertEqual(result[key], 0)
