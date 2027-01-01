"""Check the offline ceiling, not an HTTP implementation or latency prediction."""

import unittest
from dataclasses import replace
from functools import lru_cache
from itertools import combinations, product

from log_coalescing import CASES, CLIENTS, GAPS, WAITS, batches, pair_orders, query, render, wave


def minimum(ready, wait):
    """Independent set partition oracle: try every legal subset containing the first call."""
    @lru_cache(None)
    def search(pending):
        if not pending:
            return 0
        first, *rest = sorted(pending)
        best = len(pending)
        for size in range(len(rest) + 1):
            for subset in combinations(rest, size):
                members = [ready[i] for i in (first, *subset)]
                times, keys = zip(*members)
                if len(set(keys)) == 1 and max(times) - min(times) <= wait:
                    best = min(best, 1 + search(pending.difference([first], subset)))
        return best
    return search(frozenset(range(len(ready))))


class CoalescingTest(unittest.TestCase):
    def test_wait_is_not_sliding_and_in_flight_reads_cannot_admit_late_arrivals(self):
        key = query("latest")
        # Even if the first SQL runs until t=500, a commit at t=6 could change the result.
        ready = [(at, key) for at in (0, 5, 7, 10, 12, 13)]
        self.assertEqual(batches(ready, 5), [[0, 1], [2, 3, 4], [5]])
        self.assertEqual(batches(ready, 0), [[i] for i in range(6)])
        self.assertEqual(batches([(0, key)] * 8, 0), [list(range(8))])

    def test_equal_query_does_not_override_caller_or_projection_boundaries(self):
        key = query("latest")
        for field in ("actor", "session", "instance", "scope", "locale"):
            with self.subTest(field=field):
                other = replace(key, **{field: "different"})
                self.assertEqual(batches([(0, key), (1, other), (2, key)], 5), [[0, 2], [1]])

    def test_same_total_does_not_merge_pages_cursors_or_filters(self):
        keys = [query(case) for case in CASES]
        params = dict(query("cursor").params)
        for change in ({"cursor": "other"}, {"size": "10"}, {"result": "0"}, {"apiTimeEnd": "other"}):
            keys.append(replace(query("cursor"), params=frozenset({**params, **change}.items())))
        self.assertEqual(len(batches([(0, key) for key in keys], 10)), len(keys))
        with self.assertRaises(ValueError):
            query("detail")

    def test_invalid_input_never_produces_a_bound(self):
        for ready, wait in (([], -1), ([], True), ([(0, None)], 1),
                            (wave("AA", -1), 1), ([(2, query("last")), (1, query("last"))], 1)):
            with self.assertRaises(ValueError):
                batches(ready, wait)

    def test_partition_minimum_and_exactly_one_membership_per_caller(self):
        orders = list(pair_orders())
        self.assertEqual(len(orders), 105)
        self.assertEqual(len(set(orders)), 105)
        for order in orders:
            self.assertEqual(sorted(order), list("AABBCCDD"))
            self.assertEqual(list(dict.fromkeys(order)), list("ABCD"))
        cases = list(product(("AAAAAAAA", "ABABABAB", "ABCDABCD", "AABBCCDD", "ABCDEFGH"), GAPS, WAITS))
        cases.extend(product(orders, (1,), WAITS))
        for order, gap, wait in cases:
            ready = wave(order, gap)
            groups = batches(ready, wait)
            self.assertEqual(len(groups), minimum(ready, wait), (order, gap, wait))
            self.assertEqual(sorted(i for group in groups for i in group), list(range(CLIENTS)))
            for group in groups:
                self.assertEqual(len({ready[i][1] for i in group}), 1)
                self.assertLessEqual(ready[max(group)][0] - ready[min(group)][0], wait)

    def test_output_separates_identical_counts_from_different_arrival_orders(self):
        table = render()
        self.assertIn("| ABCDABCD | 1 | 1000 | 1000 | 500 | 500 |", table)
        self.assertIn("| AABBCCDD | 1 | 1000 | 500 | 500 | 500 |", table)
        self.assertIn("| 1 ms | 0.0% | 50.0% | 12.50% | 7/105 |", table)
        self.assertIn("750 statements per 1000 reads", table)
