"""Paired reads on a disposable API log fixture. Never used by the application."""

import json

from benchmark import HERE
from database import execute
from filter_queries import uri_tail_cases
from pgbench import measure
from queries import TABLE, read, verify
from reports_io import ROUNDS

RATE = 20


def snapshot(cid):
    return json.loads(read(cid, f"""
        SELECT json_build_object(
            'blocks', i.heap_blks_hit + i.heap_blks_read + i.idx_blks_hit + i.idx_blks_read,
            'maintenance', ARRAY[t.vacuum_count,t.analyze_count,t.autovacuum_count,t.autoanalyze_count],
            'busy', EXISTS(SELECT FROM pg_stat_progress_analyze WHERE relid=i.relid)
                 OR EXISTS(SELECT FROM pg_stat_progress_vacuum WHERE relid=i.relid),
            'temp', (SELECT temp_bytes FROM pg_stat_database WHERE datname=current_database()))
        FROM pg_stat_user_tables t JOIN pg_statio_user_tables i USING (relid)
        WHERE t.relid='{TABLE}'::regclass
    """))


def compare(current, probe):
    """Retain raw rounds but suppress deltas for pairs with incompatible measurements."""
    arms = (current, probe)
    snapshots = [arm[key] for arm in arms for key in ("start", "end")]
    blocks = [(arm["end"]["blocks"] - arm["start"]["blocks"]) / arm["samples"] for arm in arms]
    invalid = []
    if any(s["busy"] or s["maintenance"] != snapshots[0]["maintenance"] for s in snapshots):
        invalid.append("maintenance")
    if any(s["temp"] != snapshots[0]["temp"] for s in snapshots):
        invalid.append("temp_bytes")
    if any(arm["cgroup"].get("throttled_usec") != 0 for arm in arms):
        invalid.append("cpu_throttling_or_missing_counter")
    if any(arm["zero_us"] for arm in arms) or min(blocks) <= 0:
        invalid.append("invalid_sample")
    if not .98 <= probe["tps"] / current["tps"] <= 1.02:
        invalid.append("throughput")
    result = dict(invalid=invalid, block_change_pct=None, p95_change_pct=None)
    if not invalid:
        result["block_change_pct"] = 100 * (blocks[1] / blocks[0] - 1)
        if current["p95_ms"] and probe["p95_ms"]:
            result["p95_change_pct"] = 100 * (probe["p95_ms"] / current["p95_ms"] - 1)
    return result


def prepare(cid, trial):
    size = trial["dataset"]["api"]["rows"]
    expected_totals = dict(old21=21, old22=22, miss=0, old20=20, split=2, all=size,
                           brand=size // 20 - 3, capped=41, beyond=22)
    execute(cid, trial["fixture_sql"])
    cases = {}
    for name, (current, probe) in uri_tail_cases().items():
        total, _ = verify(cid, current)
        if total != expected_totals[name]:
            raise RuntimeError(f"Unexpected URI fixture: {name}")
        pair = {}
        expected = None
        for variant, sql in (("current", current.full), ("probe", probe)):
            rows = read(cid, f"SELECT row_to_json(p) FROM ({sql}) p")
            if not rows or (expected is not None and rows != expected):
                raise RuntimeError(f"Result mismatch: {name}.{variant}")
            expected = rows
            plan = json.loads(read(cid, "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) " + sql))[0]
            pair[variant] = dict(case=name, variant=variant, sql=sql, total=total, explain=plan, rounds=[])
        trial["results"].extend(pair.values())
        cases[name] = pair
    return cases


def collect(cid, args, trial, save_progress):
    trial.update(rate=RATE, seed=42, pairs={}, fixture_sql=(HERE / "datasets/uri_tail.sql").read_text())
    cases = prepare(cid, trial)
    save_progress()

    for name, pair in cases.items():
        for item in pair.values():
            measure(cid, item["sql"], args.clients, 1)
        pairs = trial["pairs"].setdefault(name, [])
        for idx in range(ROUNDS):
            order = ("probe", "current") if idx % 2 else ("current", "probe")
            for variant in order:
                item = pair[variant]
                start = snapshot(cid)
                result = measure(cid, item["sql"], args.clients, args.transactions, rate=RATE)
                result.update(start=start, end=snapshot(cid))
                item["rounds"].append(result)
                save_progress()
            delta = compare(pair["current"]["rounds"][idx], pair["probe"]["rounds"][idx])
            pairs.append(dict(first=order[0], **delta))
            save_progress()
            print(f"{name} #{idx + 1}: {delta}", flush=True)
