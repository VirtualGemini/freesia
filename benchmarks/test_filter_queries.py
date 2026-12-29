"""Check experimental SQL against V1 without relying on a particular planner choice."""

import unittest

from benchmark import dataset, parameters
from database import cluster, execute
from filter_queries import comparisons
from queries import TABLE, read


class FilterQueryTest(unittest.TestCase):
    def test_filter_projections_include_nulls_ties_and_empty_page(self):
        with cluster() as (_, cid):
            execute(cid, dataset("zh", parameters("10k"), "after"))
            # Model responses without a business code, including an ambiguous status.
            execute(cid, f"""
                UPDATE {TABLE} SET business_code=NULL
                WHERE id=(SELECT id FROM {TABLE} WHERE result=0 ORDER BY api_time,id LIMIT 1);
            """)
            expected = dict(rare=9, recentFailure=2, common=9990, noMatch=0,
                            miss=0, all=10000, anonymous=500, short=3167, long=6333)
            for group in ("codes", "uri"):
                for name, pair in comparisons(group).items():
                    with self.subTest(case=name):
                        original, alternate = (read(cid, sql) for sql in pair.values())
                        self.assertEqual(original, alternate)
                        self.assertEqual(int(original.split("|")[0]), expected[name])
                        self.assertEqual(len(original.splitlines()), max(1, min(21, expected[name])))
