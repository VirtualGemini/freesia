"""Publish whole local snapshots, including partial runs."""

import json

from benchmark import HERE

REPORTS = HERE / "reports"
ROUNDS = 3


def save(path, report):
    temp = path.with_suffix(".tmp")
    temp.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n")
    temp.replace(path)
