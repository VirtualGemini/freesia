"""Review a complete HTTP suite or separately diagnose a stopped trial offline."""

import argparse
import json
import math
import re
from pathlib import Path

from benchmark import parameters
from hot_reads import PATHS
from http_budget import LIMITS_MS, compare
from http_cases import pages
from k6_runner import duration_limit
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


def expected_rounds(report, revision, scale):
    """Validate the frozen inputs independently of how far the runner got."""
    check(report["preflight"] is True, "Expected successful HTTP preflight")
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
    check(report["cases"] == cases, "Expected all cases in runner order")
    return [(name, n) for name in cases for n in range(1, ROUNDS + 1)]


def check_trials(trials, expected):
    check([(t["case"], t["round"]) for t in trials] == expected, "Unexpected HTTP round sequence")
    for t in trials:
        check(not {"timeout", "skipped", "drained"}.intersection(t), "Expected a measured round")
        check(t["samples"] == t["audited"] == 1000 and t["errors"] == t["dropped"] == 0,
              "Incomplete requests or audit mismatch")
        check(0 < t["p50_ms"] <= t["p95_ms"] <= t["p99_ms"] <= t["max_ms"] < math.inf
              and 0 < t["elapsed_ms"] < math.inf
              and math.isclose(t["requests_per_second"], 1000 * t["samples"] / t["elapsed_ms"]),
              "Invalid timings or throughput")


def review(report, revision, scale):
    """Check coverage independently of the runner's per-case budget annotations."""
    check(report["complete"] is True and "failure" not in report,
          "Incomplete HTTP run")
    check_trials(report["results"], expected_rounds(report, revision, scale))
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
    ]
    return "\n".join(lines + table(trials))


def table(trials):
    lines = [
        "| Case | Round | P50 ms | P95 ms | P99 ms | Max ms | Req/s | P95/P99 limits (ms) | v1 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    for t in trials:
        p95, p99 = LIMITS_MS[t["case"]]
        status = "exceeded" if t["p95_ms"] > p95 or t["p99_ms"] > p99 else "within"
        fields = ("p50_ms", "p95_ms", "p99_ms", "max_ms", "requests_per_second")
        values = " | ".join(f"{t[key]:.2f}" for key in fields)
        lines.append(f'| {t["case"]} | {t["round"]} | {values} | {p95}/{p99} | {status} |')
    return lines


def diagnose_timeouts(report, revision, scale):
    """Validate every planned slot, including skipped suffixes of timed-out cases."""
    check(report["complete"] is False and "latency_budget" not in report
          and report["suite"] == "logs" and report.get("continue_on_timeout") is True,
          "Expected an incomplete log timeout run")
    expected = expected_rounds(report, revision, scale)
    results = report["results"]
    check(len(results) == len(expected), "Missing or extra rounds")
    trials, limits = [], []
    skip = None
    for row, (name, number) in zip(results, expected):
        if skip == name:
            check(row == dict(case=name, round=number, skipped=True) and row["skipped"] is True,
                  "Expected the remaining rounds of the timed-out case to be skipped")
        elif "timeout" in row:
            counts = row["timeout"]
            check(duration_limit(counts, 1000, 8)
                  and row == dict(case=name, round=number, timeout=counts, drained=counts["started"]),
                  "Unverified timeout or missing server audits")
            skip = name
            done, started = counts["iterations"], counts["started"]
            limits.append(f'- `{name}` round {number}: {done}/1,000 completed, {counts["dropped"]} dropped, '
                          f'{started - done} interrupted; {started} server audits. Skipped {ROUNDS - number}.')
        else:
            check_trials([row], [(name, number)])
            trials.append(row)
    check(limits, "Expected at least one timed-out round")
    skipped = len(expected) - len(trials) - len(limits)
    lines = [
        f'### INCOMPLETE · logs · {scale} · `{revision}`',
        "",
        f'{len(trials)}/{len(expected)} audited rounds ({len(trials) * 1000:,} requests). '
        f'{len(limits)} timed out, {skipped} skipped. **Not a valid baseline.**',
        "",
        *limits,
        "",
        "Diagnostic comparisons for complete rounds only:",
        "",
    ]
    return "\n".join(lines + table(trials))


def diagnose(report, revision, scale):
    """Do not reinterpret an unrelated fatal failure as a duration limit."""
    if report.get("failure", {}).get("kind") == "IncompleteSuite":
        return diagnose_timeouts(report, revision, scale)
    check(report["complete"] is False and "latency_budget" not in report
          and report["failure"]["kind"] == "InvalidTrial", "Expected a rejected k6 trial")
    expected = expected_rounds(report, revision, scale)
    results = report["results"]
    check(0 < len(results) <= len(expected), "Missing or extra rounds")
    trials = results[:-1]
    check_trials(trials, expected[:len(trials)])
    name, number = expected[len(trials)]
    check(results[-1] == dict(case=name, round=number), "Expected a final unfinished round")
    counts = report["failure"]["counts"]
    done, errors, dropped = (counts[k] for k in ("iterations", "errors", "dropped"))
    check(counts["expected"] == 1000 and all(type(n) is int and n >= 0 for n in (done, errors, dropped))
          and errors <= done and done + dropped <= 1000 and (done < 1000 or errors),
          "Inconsistent rejected trial counts")
    lines = [
        f'### INCOMPLETE · {report["suite"]} · {scale} · `{revision}`',
        "",
        f'{len(trials)}/{len(expected)} audited rounds ({len(trials) * 1000:,} requests). '
        f'{len(expected) - len(results)} rounds not started. **Not a valid baseline.**',
        "",
        f'Stopped at `{name}` round {number}: {done}/1,000 iterations, {errors} errors, {dropped} dropped, '
        f'{1000 - done - dropped} unaccounted for. No latency or audit result for this round.',
        "",
        "Earlier rounds only (diagnostic comparisons):",
        "",
    ]
    return "\n".join(lines + table(trials))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    parser.add_argument("--suite", choices=("logs", "hot"), required=True)
    parser.add_argument("--revision", required=True, help="Expected full Git commit ID")
    parser.add_argument("--scale", choices=FIXTURES, required=True)
    parser.add_argument("--diagnose-interruption", action="store_true",
                        help="Print diagnostic evidence for a rejected trial and exit 1, never certify a subset")
    args = parser.parse_args()
    try:
        report = json.loads(args.report.read_text())
        check(report["suite"] == args.suite, "Unexpected HTTP suite")
        if args.diagnose_interruption:
            print(diagnose(report, args.revision, args.scale))
            raise SystemExit(1)
        print(markdown(report, args.revision, args.scale))
    except (OSError, ValueError, KeyError, TypeError, OverflowError, AttributeError) as error:
        parser.error(f"Invalid HTTP baseline: {error}")
