"""Review a complete fixed-concurrency HTTP suite offline, without publishing raw reports."""

import argparse
import json
import math
import re
from pathlib import Path

from benchmark import parameters
from hot_reads import PATHS
from http_budget import compare
from http_cases import pages
from reports_io import ROUNDS

# SHA-256 of English V1 and the HTTP fixture script at bcf22ce, not of the database files.
FIXTURES = {
    "10k": "a19c52dd4154432748182d998331832f5decfadeaae1cf25a2c7a8ed505d1abd",
    "10m": "9f9efd5b2c9ae3a528682fdc5f3869309b867073aa0a52740dfe5c46538421f0",
    "100m": "842afd684731f59dbd032c8514770b31f01aa0d202ac23922e7afabcfda7cdfe",
}
CHECKS = set("row_count window hot_account anonymous rare_failures timestamp_tie seek_page accounts "
             "organizations login operation files messages recipients retries delivery".split())
LIMITS = {"postgres": (2, 768), "admin": (2, 768), "valkey": (1, 128), "k6": (1, 256)}


def check(condition, message):
    if not condition:
        raise ValueError(message)


def review(report, revision, scale):
    """Check coverage independently of the runner's per-case budget annotations."""
    check(report["complete"] is True and report["preflight"] is True and "failure" not in report,
          "Incomplete HTTP run")
    check(re.fullmatch("[0-9a-f]{40}", revision) and report["runner"]["commit"] == revision
          and report["runner"]["inputs_dirty"] is False, "Expected the pinned clean revision")
    suite = report["suite"]
    check(suite == "logs" or (suite == "hot" and scale == "10k"), "Unsupported baseline suite or scale")
    dataset = report["dataset"]
    params = parameters(scale)
    check(report["scale"] == scale and dataset["parameters"] == params and dataset["api"]["rows"] == params["rows"]
          and report["language"] == dataset["language"] == "en"
          and report["index_build"] == dataset["index_build"] == "after"
          and dataset["dataset_sha256"] == FIXTURES[scale] and CHECKS <= dataset["checks"].keys()
          and all(value is True for value in dataset["checks"].values()),
          "Unexpected fixture or failed dataset checks")
    check(report["observe"] is True and report["warmup_per_client"] == 1
          and report["clients"] == 8 and report["transactions_per_client"] == 125 and report["rounds"] == ROUNDS,
          "Expected observed baseline: 8 clients, 125 iterations each, three rounds")
    for name, (cpus, mib) in LIMITS.items():
        service = report["environment"][name]
        check(service["cpus"] == cpus and service["memory_bytes"] == mib * 2**20,
              f"Unexpected {name} resource limits")
    cases = list(PATHS if suite == "hot" else pages(params["rows"]))
    expected = [(name, n) for name in cases for n in range(1, ROUNDS + 1)]
    trials = report["results"]
    check(report["cases"] == cases and [(t["case"], t["round"]) for t in trials] == expected,
          "Expected every case and round in runner order")
    for t in trials:
        check(t["samples"] == t["audited"] == 1000 and t["errors"] == t["dropped"] == 0,
              "Incomplete requests or audit mismatch")
        check(0 < t["p50_ms"] <= t["p95_ms"] <= t["p99_ms"] <= t["max_ms"] < math.inf
              and 0 < t["elapsed_ms"] < math.inf
              and math.isclose(t["requests_per_second"], 1000 * t["samples"] / t["elapsed_ms"]),
              "Invalid timings or throughput")
    budget = compare(report)
    check(report["latency_budget"] == budget, "Stored budget differs from recomputed v1 comparisons")
    return budget["cases"]


def markdown(report, revision, scale):
    cases = review(report, revision, scale)
    trials = report["results"]
    exceeded = sum(case["comparisons"].count("exceeded") for case in cases.values())
    lines = [
        f'### {report["suite"]} · {scale} · `{revision}`',
        "",
        f'{len(cases)} cases, {len(trials)} rounds, {sum(t["samples"] for t in trials):,} audited requests. '
        f'Rounds over v1 limits: {exceeded}. No capacity verdict.',
        "",
        "| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    for t in trials:
        name, number = t["case"], t["round"]
        case = cases[name]
        fields = ("p50_ms", "p95_ms", "p99_ms", "max_ms", "requests_per_second")
        values = " | ".join(f"{t[key]:.2f}" for key in fields)
        lines.append(f'| {name} | {number} | {values} | {case["p95_ms"]}/{case["p99_ms"]} '
                     f'| {case["comparisons"][number - 1]} |')
    return "\n".join(lines)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    parser.add_argument("--suite", choices=("logs", "hot"), required=True)
    parser.add_argument("--revision", required=True, help="Expected full Git commit ID")
    parser.add_argument("--scale", choices=FIXTURES, required=True)
    args = parser.parse_args()
    try:
        report = json.loads(args.report.read_text())
        check(report["suite"] == args.suite, "Unexpected HTTP suite")
        print(markdown(report, args.revision, args.scale))
    except (OSError, ValueError, KeyError, TypeError, OverflowError, AttributeError) as error:
        parser.error(f"Invalid HTTP baseline: {error}")
