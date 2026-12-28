"""Per-round latency comparisons, never a capacity verdict."""

LIMITS_MS = {
    "brand": (100, 200),
    **dict.fromkeys(("detail", "builtin", "catalog", "localized", "custom"), (150, 300)),
    **dict.fromkeys(("latest", "cursor"), (300, 600)),
    "hot": (400, 800),
    **dict.fromkeys(("recent", "crossMonth"), (500, 1000)),
    **dict.fromkeys(("rare", "none", "textMiss", "textMatch"), (600, 1200)),
    **dict.fromkeys(("half", "p90", "last", "offset800k"), (1500, 3000)),
}


def compare(report):
    """Only called after successful preflight, k6 validation, audit and teardown."""
    budget = dict(version=1, clients=8, rounds=3, min_samples_per_round=1000,
                  page_size=20, exact_totals=True, cases={})
    comparable = (report["clients"] == budget["clients"] and report["rounds"] == budget["rounds"]
                  and not report["runner"]["inputs_dirty"])
    for name in report["cases"]:
        p95, p99 = LIMITS_MS[name]
        trials = [t for t in report["results"] if t["case"] == name]
        if [t["round"] for t in trials] != [1, 2, 3]:
            raise ValueError("Missing or out-of-order HTTP rounds")
        comparisons = []
        for trial in trials:
            if not comparable or trial["samples"] < budget["min_samples_per_round"]:
                comparisons.append("insufficient")
            elif trial["p95_ms"] > p95 or trial["p99_ms"] > p99:
                comparisons.append("exceeded")
            else:
                comparisons.append("within")
        budget["cases"][name] = dict(p95_ms=p95, p99_ms=p99, comparisons=comparisons)
    return budget
