"""Static correctness and edge coverage, independent of JDBC and planner choices."""

import json
import unittest

from benchmark import load_fixture, parameters
from database import cluster, execute
from failure_reuse import bind_query, inputs
from http_cases import WINDOW
from log_plans import prepare
from queries import TABLE, read
from slice_queries import END, LAST, SUMMARY, build, fingerprint, oracle, queries

UI = dict(result=0, httpStatus=500)
TRIPLE = dict(UI, businessCode=500, **WINDOW)


class SliceQueriesTest(unittest.TestCase):
    def test_bindings_and_fallback(self):
        for shape, filters in (("dual", UI), ("triple", TRIPLE)):
            raw, trial, binds = queries(filters, END)
            self.assertEqual(bind_query(raw, binds), inputs("failure", shape=shape))
            self.assertIn(SUMMARY, trial)
        for filters in ({}, dict(UI, requestUri="api"), dict(UI, accountId="unused"),
                        dict(UI, apiTimeStart=LAST), dict(TRIPLE, apiTimeEnd=WINDOW["apiTimeStart"])):
            raw, trial, _ = queries(filters, LAST)
            self.assertEqual(raw, trial)
        self.assertEqual(queries(UI, None)[1], queries(UI, END)[0])

    def test_fingerprint_preserves_nulls_order_and_microseconds(self):
        first = fingerprint(dict(a=None, b="", event_at="2025-09-03T00:00:00Z"))
        self.assertEqual(first, fingerprint(dict(a=None, b="", event_at="2025-09-03T08:00:00+08:00")))
        for row in (dict(a="", b=None), dict(b="", a=None), dict(a=None, b="")):
            self.assertNotEqual(first, fingerprint(dict(row, event_at="2025-09-03T00:00:00.000001Z")))
        self.assertNotEqual(fingerprint(dict(a=None)), fingerprint(dict(a="")))
        self.assertNotEqual(fingerprint(dict(a=1, b=2)), fingerprint(dict(b=2, a=1)))

    def test_exact_lookahead_ties_empty_days_and_partial_edges(self):
        with cluster() as (run, cid):
            load_fixture(run, cid, parameters("10k"), "en", "after")
            # Reverse event and insertion order, with 22 identical timestamps
            # in one group and NULLs on both sides of coverage.
            execute(cid, f"""
                CREATE ROLE plan_reader;
                UPDATE freesia.sys_api_log SET result=1 WHERE result=0;
                WITH ranked AS (SELECT id,row_number() OVER (ORDER BY id) n FROM {TABLE})
                UPDATE {TABLE} l SET result=0,http_status=500,
                    business_code=CASE WHEN n<=20 THEN 20 WHEN n<=41 THEN 21 WHEN n<=63 THEN 22 END,
                    api_time=CASE WHEN n<=63 THEN timestamptz '2025-10-05'
                                  WHEN n=64 THEN timestamptz '2026-01-01'
                                  WHEN n=65 THEN timestamptz '2025-09-02'
                                  WHEN n=66 THEN timestamptz '2025-10-06 12:00'
                                  WHEN n=67 THEN timestamptz '2025-10-03 12:00'
                                  ELSE timestamptz '2025-10-04' END
                FROM ranked WHERE l.id=ranked.id AND n<=68;
            """)
            self.assertEqual(oracle(cid, {})[0], 10_000)
            build(cid, END)
            for size in (0, 20, 21, 22):
                self.assertEqual(self.verify(cid, dict(TRIPLE, businessCode=size)), size)
            self.assertEqual(self.verify(cid, UI) - self.verify(cid, dict(UI, **WINDOW)), 2)
            bounds = dict(apiTimeStart="2025-10-03T12:00:00Z", apiTimeEnd="2025-10-06T12:00:00Z")
            self.assertEqual(self.verify(cid, dict(UI, **bounds)), 66)
            self.verify(cid, dict(UI, apiTimeStart=bounds["apiTimeStart"]))
            self.verify(cid, dict(UI, apiTimeEnd=bounds["apiTimeEnd"]))

    def verify(self, cid, filters):
        total, expected = oracle(cid, filters)
        raw, trial, binds = queries(filters, END)
        self.assertNotEqual(raw, trial)
        for sql in (raw, trial):
            statement, call = prepare(f"SELECT row_to_json(r) FROM ({sql}) r", binds)
            lines = read(cid, f"{statement}; {call}").splitlines()
            self.assertEqual(",".join(fingerprint(json.loads(line)) for line in lines), expected)
        return total
