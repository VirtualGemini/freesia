"""Open-loop diagnostics, separate from fixed-concurrency HTTP budget comparisons."""

import json
import math

from http_metrics import window
from k6_runner import audit, run_k6
from reports_io import ROUNDS, save

# Per-second starts and initial phase in milliseconds. A new stream gets its
# own VUs; a slow request must not take a slot away from a different stream.
STREAMS = dict(latest=(5, 0), detail=(4, 30), cursor=(3, 90), hot=(2, 145),
               recent=(2, 235), rare=(2, 340), none=(2, 470))
COUNTS = ("iterations", "http_reqs", "dropped_iterations", "timeouts", "failures", "wrong", "valid")


def profile(seconds):
    return dict(version=1, diagnostic_only=True, warmup_seconds=5, seconds=seconds, vus_per_stream=4,
                streams={k: dict(rate=rate, offset_ms=offset) for k, (rate, offset) in STREAMS.items()})


def number(value):
    if type(value) not in (int, float) or not math.isfinite(value) or value < 0:
        raise ValueError("Invalid mixed timing")
    return value


def measurements(raw, seconds):
    """Use a common clock, including drain time; never average scenario percentiles."""
    if set(raw) != set(STREAMS):
        raise ValueError("Missing or unexpected stream")
    elapsed = max(seconds * 1000, *(number(row["finish"]["max"]) for row in raw.values()))
    results = {}
    for name, (rate, _) in STREAMS.items():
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
    if not {"usage_usec", "throttled_usec", "lifetime_memory_peak_bytes"} <= usage.keys():
        raise RuntimeError("Missing k6 resource counters")
    if (usage["throttled_usec"] != 0 or not 0 < usage["usage_usec"] < .9 * limits["cpus"] * trial["elapsed_ms"] * 1000
            or not 0 < usage["lifetime_memory_peak_bytes"] < .9 * limits["memory_bytes"]
            or any(row["max_start_lag_ms"] >= 100 for row in trial["cases"].values())):
        raise RuntimeError("Potential load generator saturation")


def collect(services, config, report, path):
    plan = report["profile"]
    for index in range(ROUNDS + 1):
        seconds = plan["seconds"] if index else plan["warmup_seconds"]
        markers = {name: index * len(STREAMS) + i for i, name in enumerate(STREAMS, 1)}
        streams = {name: dict(rate=rate, offset=offset, marker=f"Trial/{markers[name]}")
                   for name, (rate, offset) in STREAMS.items()}
        trial = dict(round=index, seconds=seconds)
        if index:
            report["results"].append(trial)
        else:
            report["warmup"] = trial
        save(path, report)
        with window(services, trial, observe_db=True):
            raw = run_k6(services["k6"], dict(config, streams=streams, seconds=seconds,
                                              vus=plan["vus_per_stream"]), "mixed")
        trial.update(measurements(json.loads(raw), seconds))
        for name, row in trial["cases"].items():
            if row["accounted"]:
                row["audited"] = audit(services["postgres"], markers[name], row["valid"])
        if not all(row["accounted"] for row in trial["cases"].values()):
            raise RuntimeError("Invalid, missing or dropped mixed requests")
        check_generator(trial, report["environment"]["k6"])
        save(path, report)
        print(f"Mixed {'round ' + str(index) if index else 'warmup'}: "
              f"{sum(r['valid'] for r in trial['cases'].values())} validated and audited", flush=True)
