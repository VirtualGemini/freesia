"""Shared block visits in PostgreSQL JSON plans, including repeated hits."""


def nodes(plan):
    yield plan
    for child in plan.get("Plans", []):
        yield from nodes(child)


def visits(plan):
    return plan["Shared Hit Blocks"] + plan["Shared Read Blocks"]


def count_node(root, *, reuse, rows):
    """Identify the full count, not a worker aggregate or the count of page_rows."""
    aggregates = [n for n in nodes(root) if n["Node Type"] == "Aggregate"
                  and n["Partial Mode"] in ("Simple", "Finalize")]
    pages = [n for n in nodes(root) if n.get("Subplan Name") == "CTE page_rows"]
    if len(pages) != int(reuse) or len(aggregates) != 1 + int(reuse):
        raise ValueError("Unsupported full plan shape")
    if reuse:
        page, = pages
        if page["Actual Loops"] != 1 or page["Actual Rows"] != rows:
            raise ValueError("Unexpected materialized page")
        count, = (n for n in aggregates if n.get("Parent Relationship") == "InitPlan")
    else:
        count, = aggregates
    expected = 0 if reuse and rows < 21 else 1
    if count["Actual Loops"] != expected or count["Actual Rows"] != expected:
        raise ValueError("Unexpected count execution")
    if bool(visits(count)) != bool(expected):
        raise ValueError("Inconsistent count visits")
    return count


def count_visits(root, *, reuse, rows):
    return visits(count_node(root, reuse=reuse, rows=rows))
