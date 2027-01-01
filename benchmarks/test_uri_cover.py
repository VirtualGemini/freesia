"""Assert correctness and decision boundaries, never portable optimizer choices."""

import unittest

import uri_cover
from log_plans import predicate, prepare, statements


class UriCoverTest(unittest.TestCase):
    def test_delayed_details_preserve_filter_and_bind_order(self):
        filters = dict(requestUri="/absent")
        where, binds = predicate(filters)
        original = statements(filters, 0, 0)[0]["full"]
        sql, call = prepare(uri_cover.delayed(where), binds)
        self.assertEqual(call, prepare(original, binds)[1])
        self.assertEqual(sql.count("strpos(lower(request_uri),lower("), 2)
        self.assertIn("ORDER BY api_time DESC,id DESC LIMIT", sql)
        self.assertNotIn("user_agent", sql.split("SELECT totals.total")[0])
        self.assertIn("LEFT JOIN page_rows", sql)

    def test_fixed_targets_controls_and_spills(self):
        groups = uri_cover.stages(100_000)
        self.assertEqual(sum(map(len, groups.values())), 27)
        for group in groups.values():
            self.assertTrue({"miss", "all", "latest"} <= group.keys())
            for case in group:
                limit = 70 if case in ("miss", "all") else 105
                candidate = dict(visits=limit, temp_reads=0, temp_writes=0)
                self.assertTrue(uri_cover.passes(case, dict(visits=100), candidate))
                for change in (dict(visits=limit+1), dict(temp_reads=1), dict(temp_writes=1)):
                    self.assertFalse(uri_cover.passes(case, dict(visits=100), {**candidate, **change}))
