"""Review saved log-plans JSON offline. No SQL, timing or plan selection."""

import argparse
import json
from itertools import product
from pathlib import Path

from http_cases import pages
from plan_visits import count_visits, visits

MODES = ("custom", "generic")


def review(report):
    if (report["suite"] != "log-plans" or report["complete"] is not True
            or "failure" in report or "pending" in report):
        raise ValueError("Expected a complete log-plans report")
    cases = report["cases"]
    size = report["dataset"]["api"]["rows"]
    current = pages(size)
    if (not cases or len(set(cases)) != len(cases) or set(cases) != set(report["checks"])
            or not set(cases) <= current.keys() - {"detail"}):
        raise ValueError("Invalid list cases")
    pending = set(product(cases, ("page", "count", "full"), MODES))
    result = {}
    for item in report["results"]:
        key = item["case"], item["statement"], item["mode"]
        if key not in pending:
            raise ValueError("Duplicate or unexpected probe")
        pending.remove(key)
        name, part, mode = key
        if part != "full":
            continue
        check = report["checks"][name]
        rows = min(21, max(0, check["total"] - (current[name] - 1) * 20))
        root = item["explain"]["Plan"]
        if (not 0 <= check["total"] <= size or check["current"] != current[name] or check["rows"] != rows
                or root["Actual Loops"] != 1 or root["Actual Rows"] != max(1, rows)):
            raise ValueError("Inconsistent result size")
        total = visits(root)
        reuse = "WITH page_rows AS MATERIALIZED" in item["prepared"]
        count = count_visits(root, reuse=reuse, rows=rows)
        if total <= 0 or not 0 <= count <= total:
            raise ValueError("Inconsistent full statement counters")
        result[name, mode] = total, count
    if pending:
        raise ValueError("Missing probes")
    return result


def render(report):
    result = review(report)
    lines = ["| List | Mode | Root | Full count | Outside count | Outside % |",
             "| --- | --- | ---: | ---: | ---: | ---: |"]
    for name, mode in product(report["cases"], MODES):
        root, count = result[name, mode]
        other = root - count
        lines.append(f"| {name} | {mode} | {root:,} | {count:,} | {other:,} | {100 * other / root:.4f}% |")
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    args = parser.parse_args()
    try:
        print(render(json.loads(args.report.read_text())))
    except (OSError, KeyError, TypeError, ValueError) as error:
        parser.error(f"Cannot attribute shared visits: {error}")
