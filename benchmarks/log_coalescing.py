"""Offline upper bound on identical API log list statements saved before dispatch."""

from dataclasses import dataclass

from http_cases import WINDOW, pages

CLIENTS = 8
WAVES = 125
WAITS = (0, 1, 5, 10)
GAPS = (0, 1, 5, 25, 200)
CASES = ("latest", "cursor", "half", "p90", "last", "offset800k")


@dataclass(frozen=True)
class Query:
    """Synthetic labels only. One independently authorized API list read per caller."""
    params: frozenset
    actor: str
    session: str
    instance: str = "local"
    scope: str = "global"
    locale: str = "en"


def query(case, user="A"):
    if case not in CASES:
        raise ValueError("Expected a full-window API log list")
    params = dict(WINDOW, size="20", current=str(pages(10_000_000)[case]))
    if case == "cursor":
        params["cursor"] = "synthetic-boundary"
    return Query(frozenset(params.items()), user, user)


def batches(ready, wait):
    """Group indices in one wave, after all individual checks, before statement start.

    Equal timestamps are ready before dispatch. Cover the earliest remaining caller
    by its deadline. No later call can join that group, and adding every compatible
    caller already ready cannot increase the number of remaining statements.
    """
    if type(wait) is not int or wait < 0:
        raise ValueError("Expected a nonnegative millisecond window")
    pending = {}
    groups = []
    previous = -1
    for i, (at, key) in enumerate(ready):
        if type(at) is not int or at < 0 or at < previous or not isinstance(key, Query):
            raise ValueError("Expected ordered, authorized synthetic reads")
        previous = at
        if key not in pending or at > pending[key][0]:
            group = []
            groups.append(group)
            pending[key] = at + wait, group
        pending[key][1].append(i)
    return groups


def wave(order, gap):
    return [(i * gap, query("latest", user)) for i, user in enumerate(order)]


def pair_orders(labels="ABCD"):
    """Enumerate unlabeled pairings once, naming actors in order of first appearance."""
    if not labels:
        yield ""
        return
    first = labels[0]
    for rest in pair_orders(labels[1:]):
        for i in range(len(rest) + 1):
            yield first + rest[:i] + first + rest[i:]


def render():
    lines = [
        "| Ready order | Gap (ms) | " + " | ".join(f"{wait} ms" for wait in WAITS) + " |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
    ]
    for order in ("AAAAAAAA", "ABABABAB", "ABCDABCD", "AABBCCDD", "ABCDEFGH"):
        for gap in GAPS:
            ready = wave(order, gap)
            counts = [len(batches(ready, wait)) * WAVES for wait in WAITS]
            lines.append(f"| {order} | {gap} | " + " | ".join(map(str, counts)) + " |")

    lines.extend(["", "| Pair order sensitivity (1 ms gap) | Min saved | Max saved | Mean saved | At least 30% |",
                  "| --- | ---: | ---: | ---: | ---: |"])
    for wait in WAITS:
        saved = [CLIENTS - len(batches(wave(order, 1), wait)) for order in pair_orders()]
        eligible = sum(s * 10 >= 3 * CLIENTS for s in saved)
        lines.append(f"| {wait} ms | {min(saved)/CLIENTS:.1%} | {max(saved)/CLIENTS:.1%} | "
                     f"{sum(saved)/(CLIENTS*len(saved)):.2%} | {eligible}/{len(saved)} |")

    mixed = [(0, query(case)) for case in (*CASES, "latest", "cursor")]
    lines.append(f"\nSix list queries, two repeats, one actor, all ready: {len(batches(mixed, 0)) * WAVES} "
                 f"statements per {CLIENTS * WAVES} reads.")
    return "\n".join(lines)


if __name__ == "__main__":
    print(render())
