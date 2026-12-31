"""Compare automatic first-page plans with and without a failure-only time index."""

import signal

from benchmark import interrupt
from database import execute
from failure_reuse import HISTORIES, observe, reference, run, stage
from filter_runner import build_index
from reports_io import save

DEFINITION = "(api_time DESC,id DESC) WHERE result=0"
SHAPES = {
    "dual": {name: HISTORIES[name] for name in ("steady", "switch")},
    "triple": HISTORIES,
    "unfiltered": {"steady": ["all"] * 16},
}


def nodes(plan):
    yield plan
    for child in plan.get("Plans", []):
        yield from nodes(child)


def visits(plan):
    return plan["Shared Hit Blocks"] + plan["Shared Read Blocks"]


def attribute(sample, total):
    root = sample["explain"]["Plan"]
    if root["Temp Read Blocks"] or root["Temp Written Blocks"]:
        raise RuntimeError("Unexpected temporary blocks")
    used = any(n.get("Index Name") == "filter_trial" and n["Actual Loops"] for n in nodes(root))
    sample["used_index"] = used
    if sample["case"] == "all":
        return
    # Count the inclusive branch roots, not scans plus their parent aggregates.
    page, = (n for n in nodes(root) if n.get("Subplan Name") == "CTE page_rows")
    count, = (n for n in nodes(root) if n.get("Subplan Name", "").startswith("InitPlan "))
    if (page["Actual Rows"] != min(total, 21) or count["Actual Loops"] != int(total >= 21)):
        raise RuntimeError("Unexpected page size or count execution")
    sample.update(page_visits=visits(page), count_visits=visits(count))


def compare(before, after):
    pairs = []
    if not before or len(before) != len(after):
        raise RuntimeError("Incomplete pair history")
    for a, b in zip(before, after):
        if (a["call"], a["case"]) != (b["call"], b["case"]) or a["visits"] <= 0:
            raise RuntimeError("Unmatched or empty observation")
        control = a["case"] in ("all", "success")
        pairs.append(dict(call=a["call"], case=a["case"], control=control,
                          change_pct=100 * (b["visits"] - a["visits"]) / a["visits"],
                          passed=100 * b["visits"] <= (105 if control else 70) * a["visits"]))
    return pairs


def collect(cid, jvm, password, report, path):
    rows = report["dataset"]["api"]["rows"]
    for profile in ("original", "linked", "independent"):
        histogram, keys = stage(cid, profile, rows)
        if profile == "independent" and keys != report["profiles"]["original"]["failure_keys_sha256"]:
            raise RuntimeError("Changed failure keys")
        trials = {}
        report["profiles"][profile] = dict(histogram=histogram, failure_keys_sha256=keys, trials=trials)
        for shape, histories in SHAPES.items():
            cases = sorted({case for history in histories.values() for case in history})
            expected = {case: reference(cid, case, shape=shape) for case in cases}
            for name in histories:
                trials[f"{shape}.{name}"] = dict(expected=expected)

        # Keep the exact heap, statistics and oracle across both arms. Each
        # history opens a fresh physical connection, never invalidating a live plan.
        for arm in ("v1", "candidate"):
            if arm == "candidate":
                report["profiles"][profile]["build"] = build_index(cid, "time", DEFINITION)
            for shape, histories in SHAPES.items():
                for name, cases in histories.items():
                    key = f"{shape}.{name}"
                    trial = trials[key]
                    report["pending"] = dict(profile=profile, arm=arm, trial=key)
                    save(path, report)
                    session = observe(jvm, password, cases, trial["expected"], shape=shape)
                    for sample in session["samples"]:
                        total = int(trial["expected"][sample["case"]].split(":", 1)[0])
                        attribute(sample, total)
                        if arm == "v1" and sample["used_index"]:
                            raise RuntimeError("Contaminated baseline")
                    trial[arm] = session
                    if arm == "candidate":
                        trial["pairs"] = compare(trial["v1"]["samples"], session["samples"])
                    del report["pending"]
                    print(profile, arm, key, "".join(s["mode"][0] for s in session["samples"]), flush=True)
            save(path, report)
        execute(cid, "DROP INDEX freesia.filter_trial")


def main(argv=None):
    return run(argv, __doc__, "failure-index", collect)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    main()
