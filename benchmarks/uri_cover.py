"""Read-side screen for delayed URI details with and without an extra time index."""

from log_plans import execute_plan, predicate, statements
from plan_visits import count_visits, nodes, visits
from queries import FIELDS, SORT, TABLE
from uri_scan import cases

COVER = "uri_cover_trial"
DDL = f"CREATE INDEX {COVER} ON {TABLE} (api_time DESC,id DESC) INCLUDE (request_uri)"


def delayed(where):
    # Keep the exact count and both copies of the filter in the same snapshot.
    # Do not fetch the wide projection for candidates discarded by the URI filter.
    source = f"FROM {TABLE} WHERE {where}"
    return f"""WITH page_rows AS MATERIALIZED (SELECT id {source}{SORT}:limit)
        SELECT totals.total, rows.* FROM (
            SELECT CASE WHEN count(*) < :limit THEN count(*)
                        ELSE (SELECT count(*) {source}) END AS total FROM page_rows
        ) totals LEFT JOIN page_rows keys ON true
        LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id=keys.id
        ORDER BY rows.event_at DESC, rows.id DESC"""


def stages(size):
    inputs = cases(size)
    inputs["original"]["short"] = ("ro", size // 3 - size // 60, {})
    for stage in ("appended", "deleted", "vacuumed", "long"):
        rows = size + size // 5 if stage == "appended" else size
        inputs[stage] = dict(miss=("/absent", 0, {}), all=("api", rows, {}))
    for group in inputs.values():
        group["latest"] = (None, group["all"][1], {})
    return inputs


def metrics(root, total, reuse):
    rows = min(21, total)
    if root["Actual Rows"] != max(1, rows) or root["Actual Loops"] != 1:
        raise RuntimeError("Invalid result size")
    count = count_visits(root, reuse=reuse, rows=rows)
    page = next((n for n in nodes(root) if n.get("Subplan Name") == "CTE page_rows"), None)
    scans = [n for n in nodes(root) if n.get("Index Name") == COVER and n["Actual Loops"] > 0]
    return dict(visits=visits(root), count=count, page=visits(page) if page else None,
                cover_scans=[n["Node Type"] for n in scans],
                heap_fetches=sum(n["Heap Fetches"] for n in scans if n["Node Type"] == "Index Only Scan"),
                temp_reads=root["Temp Read Blocks"], temp_writes=root["Temp Written Blocks"])


def compare(cid, mode, term, total, bounds, expected):
    filters = dict(bounds)
    if term is not None:
        filters["requestUri"] = term
    original, binds = statements(filters, 0, total)
    variants = {"current": original["full"]}
    if term is not None:
        variants["delayed"] = delayed(predicate(filters)[0])
    plans = {}
    for name, sql in variants.items():
        data, prepared, explain = execute_plan(cid, mode, sql, binds)
        if data != expected:
            raise RuntimeError(f"Invalid {name} projection, order or total")
        plans[name] = dict(prepared=prepared, explain=explain,
                           **metrics(explain["Plan"], total, term is not None))
    return plans


def passes(case, baseline, candidate):
    if candidate["temp_reads"] or candidate["temp_writes"]:
        return False
    limit = 70 if case in ("miss", "all") else 105
    return candidate["visits"] * 100 <= baseline["visits"] * limit
