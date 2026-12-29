"""Open-loop diagnostics, separate from fixed-concurrency HTTP budget comparisons."""

import json
import math
from contextlib import nullcontext

import mixed_archive
import mixed_cleanup
from http_metrics import window
from k6_runner import audit, run_k6
from mixed_writes import reconcile
from reports_io import ROUNDS, save

# Per-second starts and initial phase in milliseconds. A new stream gets its
# own VUs; a slow request must not take a slot away from a different stream.
STREAMS = dict(latest=(5, 0), detail=(4, 30), cursor=(3, 90), hot=(2, 145),
               recent=(2, 235), rare=(2, 340), none=(2, 470))
COUNTS = ("iterations", "http_reqs", "dropped_iterations", "timeouts", "failures", "wrong", "valid")


def profile(seconds, *, writes=False):
    streams = dict(STREAMS)
    if writes:
        streams["createGroup"] = (2, 185)
    return dict(version=1, diagnostic_only=True, warmup_seconds=5, seconds=seconds, vus_per_stream=4,
                streams={k: dict(rate=rate, offset_ms=offset) for k, (rate, offset) in streams.items()})


def number(value):
    if type(value) not in (int, float) or not math.isfinite(value) or value < 0:
        raise ValueError("Invalid mixed timing")
    return value


def measurements(raw, seconds, rates=None):
    """Use a common clock, including drain time; never average scenario percentiles."""
    if rates is None:
        rates = {name: rate for name, (rate, _) in STREAMS.items()}
    if set(raw) != set(rates):
        raise ValueError("Missing or unexpected stream")
    elapsed = max(seconds * 1000, *(number(row["finish"]["max"]) for row in raw.values()))
    results = {}
    for name, rate in rates.items():
        row = raw[name]
        counts = {k: row[k] for k in COUNTS}
        if any(type(n) is not int or n < 0 for n in counts.values()):
            raise ValueError("Invalid mixed counters")
        n = counts["iterations"]
        times = row["latency"]
        median, p95, p99, maximum = (number(times[k]) for k in ("p(50)", "p(95)", "p(99)", "max"))
        if not median <= p95 <= p99 <= maximum:
            raise ValueError("Invalid mixed latency distribution")
        complete = (n == rate * seconds == counts["http_reqs"] == counts["valid"]
                    and not any(counts[k] for k in ("timeouts", "wrong", "failures", "dropped_iterations"))
                    and all(row[k]["count"] == n for k in ("latency", "finish", "lag"))
                    and median > 0 and row["finish"]["max"] > 0)
        results[name] = dict(**counts, expected=rate * seconds, planned_per_second=rate,
                             iterations_per_second=n * 1000 / elapsed,
                             requests_per_second=counts["http_reqs"] * 1000 / elapsed,
                             successful_per_second=counts["valid"] * 1000 / elapsed,
                             max_start_lag_ms=number(row["lag"]["max"]), accounted=complete,
                             p50_ms=median if complete else None, max_ms=maximum if complete else None,
                             p95_ms=p95 if complete and n >= 100 else None,
                             p99_ms=p99 if complete and n >= 1000 else None)
    return dict(elapsed_ms=elapsed, cases=results)


def check_generator(trial, limits):
    """Conservative invalidation signals, not proof of spare capacity."""
    usage = trial["cgroup"]["k6"]
    rows = (row for w in trial.get("windows", [trial]) for row in w["cases"].values())
    if not {"usage_usec", "throttled_usec", "lifetime_memory_peak_bytes"} <= usage.keys():
        raise RuntimeError("Missing k6 resource counters")
    if (usage["throttled_usec"] != 0 or not 0 < usage["usage_usec"] < .9 * limits["cpus"] * trial["elapsed_ms"] * 1000
            or not 0 < usage["lifetime_memory_peak_bytes"] < .9 * limits["memory_bytes"]
            or any(row["max_start_lag_ms"] >= 100 for row in rows)):
        raise RuntimeError("Potential load generator saturation")


def collect(services, config, report, path):
    plan = report["profile"]
    rates = {name: spec["rate"] for name, spec in plan["streams"].items()}
    pg = services["postgres"]
    cleanup = report.get("cleanup", {}).get("mode")
    if cleanup:
        day = mixed_cleanup.schedule(pg)
        report["cleanup"]["scheduled_date_utc"] = day.isoformat()
        original = mixed_cleanup.snapshot(pg, report["dataset"]["parameters"], 0)
    archive = report.get("archive", {}).get("mode")
    if archive:
        sources = {i: mixed_archive.snapshot(pg, i) for i in range(1, ROUNDS + 1)}
    cumulative = 0
    for index in range(ROUNDS + 1):
        seconds = plan["seconds"] if index else plan["warmup_seconds"]
        markers = {name: index * len(rates) + i for i, name in enumerate(rates, 1)}
        streams = {name: dict(rate=spec["rate"], offset=spec["offset_ms"], marker=f"Trial/{markers[name]}")
                   for name, spec in plan["streams"].items()}
        trial = dict(round=index, seconds=seconds)
        if index:
            report["results"].append(trial)
        else:
            report["warmup"] = trial
        args = dict(config, streams=streams, seconds=seconds, vus=plan["vus_per_stream"])
        if archive == "run" and index:
            args["archive"] = dict(period=mixed_archive.period(index), marker=f"Archive/{index}")
        save(path, report)
        trigger = (mixed_cleanup.during(pg, day, index, markers["createGroup"], cleanup == "run")
                   if cleanup and index else nullcontext())
        with window(services, trial, observe_db=True), trigger:
            raw = run_k6(services["k6"], args, "mixed")
        metrics, *lines = raw.splitlines()
        trial.update(measurements(json.loads(metrics), seconds, rates))
        if "archive" in args:
            receipts = [line for line in lines if line.startswith("archive ")]
            if len(receipts) != 1:
                raise RuntimeError("Expected one archive receipt")
            lines.remove(receipts[0])
        if lines and "createGroup" not in rates:
            raise ValueError("Unexpected write receipts")
        for name, row in trial["cases"].items():
            if not row["accounted"]:
                continue
            if name == "createGroup":
                cumulative += row["valid"]
                row.update(reconcile(pg, markers[name], lines, row["valid"], cumulative))
            else:
                row["audited"] = audit(pg, markers[name], row["valid"])
        if not all(row["accounted"] for row in trial["cases"].values()):
            raise RuntimeError("Invalid, missing or dropped mixed requests")
        check_generator(trial, report["environment"]["k6"])
        if cleanup:
            mixed_cleanup.reconcile(pg, report, day, original, trial, markers)
        if archive:
            if "archive" in args:
                trial["archive"] = mixed_archive.reconcile(pg, index, markers, receipts[0])
            mixed_archive.totals(pg, index if archive == "run" else 0)
            if index:
                if mixed_archive.snapshot(pg, index) != sources[index]:
                    raise RuntimeError("Online archive source changed")
                trial["unchanged_rows"] = mixed_archive.ROWS
                if "archive" in trial:
                    mixed_archive.require_overlap(trial["archive"])
        save(path, report)
        print(f"Mixed {'round ' + str(index) if index else 'warmup'}: "
              f"{sum(r['valid'] for r in trial['cases'].values())} validated and audited", flush=True)
    if archive and any(mixed_archive.snapshot(pg, i) != digest for i, digest in sources.items()):
        raise RuntimeError("Historical rows changed across rounds")
