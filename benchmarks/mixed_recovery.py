"""Bounded, open-loop load steps with no idle gap before recovery."""

import json

import mixed_reads
from http_budget import LIMITS_MS
from http_metrics import window
from k6_runner import STEP_PROCS, audit, run_k6
from mixed_writes import receipts, verify
from reports_io import ROUNDS, save

STEPS = (("baseline", 1), ("step", 2), ("peak", 3), ("hold", 3),
         ("recovery1", 1), ("recovery2", 1), ("recovery3", 1))


def profile(seconds):
    base = mixed_reads.profile(seconds, writes=True)
    return dict(version=1, diagnostic_only=True, seconds=seconds, warmup_seconds=base["warmup_seconds"],
                vus_per_stream=base["vus_per_stream"], gomaxprocs=STEP_PROCS,
                streams={name: dict(rate=s["rate"]) for name, s in base["streams"].items()},
                steps=[dict(phase=phase, factor=factor) for phase, factor in STEPS],
                read_p95_reference_ms={name: LIMITS_MS[name][0] for name in mixed_reads.STREAMS})


def measure(trial, raw, streams, steps, seconds):
    totals = raw["totals"]
    if set(totals) != set(streams) or len(raw["windows"]) != len(steps):
        raise ValueError("Incomplete load steps")
    counts = trial["totals"] = {}
    for name, row in totals.items():
        counts[name] = {k: row[k] for k in mixed_reads.COUNTS}
        if any(type(n) is not int or n < 0 for n in counts[name].values()):
            raise ValueError("Invalid step counters")
    # Dropped arrivals have no VU tags and do not advance iterationInTest.
    # Preserve stream totals but never assign subsequent arrivals to windows.
    if any(row["dropped_iterations"] for row in counts.values()):
        raise RuntimeError("Dropped stepped arrivals")

    windows = trial["windows"] = []
    for i, (step, metrics) in enumerate(zip(steps, raw["windows"])):
        rates = {k: s["rate"] * step["factor"] for k, s in streams.items()}
        result = mixed_reads.measurements(metrics, seconds, rates)
        windows.append(dict(**step, start_ms=i * seconds * 1000, **result))
    trial["elapsed_ms"] = max(w["start_ms"] + w["elapsed_ms"] for w in windows)
    for name, row in counts.items():
        rows = [w["cases"][name] for w in windows]
        if (not all(r["accounted"] for r in rows)
                or any(sum(r[k] for r in rows) != value for k, value in row.items())):
            raise RuntimeError("Invalid stepped requests or inconsistent totals")


def reconcile(pg, trial, markers, lines, cumulative):
    writes = trial["totals"]["createGroup"]["valid"]
    entries = receipts(lines, writes)
    cumulative += writes
    start = 0
    if len(trial["windows"]) != len(markers):
        raise ValueError("Missing step markers")
    for w, tags in zip(trial["windows"], markers):
        for name, row in w["cases"].items():
            if name == "createGroup":
                end = start + row["valid"]
                batch = {i: entries[i] for i in range(start, end)}
                row.update(verify(pg, tags[name], batch, cumulative))
                start = end
            else:
                row["audited"] = audit(pg, tags[name], row["valid"])
    return cumulative


def assess(trial, plan, *, dirty):
    """Read P95 diagnostic only. Call after validation and audit, never on warmup."""
    windows = trial["windows"]
    if [(w["phase"], w["factor"]) for w in windows] != list(STEPS):
        raise ValueError("Missing or out-of-order load steps")
    result = dict(status="insufficient", first_exceedance=None, confirmed_after_ms=None)
    limits = plan["read_p95_reference_ms"]
    if dirty or any(w["cases"][k]["p95_ms"] is None for w in windows for k in limits):
        return result

    for w in windows:
        above = [k for k, limit in limits.items() if w["cases"][k]["p95_ms"] > limit]
        w["above_read_p95"] = above
        if above and result["first_exceedance"] is None:
            rate = sum(c["planned_per_second"] for c in w["cases"].values())
            result["first_exceedance"] = dict(phase=w["phase"], start_ms=w["start_ms"],
                                              cases=above, planned_per_second=rate)
    # Recovery requires a healthy baseline and an exceedance still present
    # just before the reduction. One transient good window is not enough.
    hold = next(i for i, w in enumerate(windows) if w["phase"] == "hold")
    after = windows[hold + 1:]
    if windows[0]["above_read_p95"]:
        result["status"] = "baseline_exceeded"
    elif not result["first_exceedance"]:
        result["status"] = "no_exceedance"
    elif not windows[hold]["above_read_p95"]:
        result["status"] = "hold_within_reference"
    elif any(w["above_read_p95"] for w in after[-2:]):
        result["status"] = "not_confirmed"
    else:
        # Require two consecutive clear windows that remain clear to the end.
        # Include any earlier arrivals still draining at the confirmation boundary.
        end = len(windows) if after[0]["above_read_p95"] else len(windows) - 1
        finish = max(w["start_ms"] + w["elapsed_ms"] for w in windows[:end])
        result.update(status="confirmed", confirmed_after_ms=finish - after[0]["start_ms"])
    return result


def collect(services, config, report, path):
    plan = report["profile"]
    streams = plan["streams"]
    cumulative = 0
    for index in range(ROUNDS + 1):
        seconds = plan["seconds"] if index else plan["warmup_seconds"]
        steps = plan["steps"] if index else [dict(phase="warmup", factor=1)]
        trial = dict(round=index, seconds_per_step=seconds)
        if index:
            report["results"].append(trial)
        else:
            report["warmup"] = trial
        save(path, report)
        first = 1 + (index - 1) * len(steps) if index else 0
        markers = [{name: (first + i) * len(streams) + j for j, name in enumerate(streams, 1)}
                   for i in range(len(steps))]
        scenarios = {k: dict(s, markers=[f"Trial/{tags[k]}" for tags in markers]) for k, s in streams.items()}
        args = dict(config, streams=scenarios, seconds=seconds, vus=plan["vus_per_stream"],
                    steps=[s["factor"] for s in steps])
        with window(services, trial, observe_db=True):
            raw = run_k6(services["k6"], args, "mixed")
        metrics, *lines = raw.splitlines()
        measure(trial, json.loads(metrics), streams, steps, seconds)
        mixed_reads.check_generator(trial, report["environment"]["k6"])
        cumulative = reconcile(services["postgres"], trial, markers, lines, cumulative)
        save(path, report)
        count = sum(row["valid"] for row in trial["totals"].values())
        print(f"Stepped {'round ' + str(index) if index else 'warmup'}: {count} validated and audited", flush=True)
