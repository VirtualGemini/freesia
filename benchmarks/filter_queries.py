"""Diagnostic SQL only. Compare complete first pages, including exact totals."""

from queries import FIELDS, SORT, TABLE, listing

OUTCOME = "result={} AND http_status={} AND business_code={}"
FAILURE = OUTCOME.format(0, 500, 500)
CODES = {
    "rare": FAILURE,
    "recentFailure": FAILURE + " AND api_time >= '2025-12-31 00:00Z'",
    "common": OUTCOME.format(1, 200, 200),
    "noMatch": OUTCOME.format(0, 500, 400),
}
TERMS = {"miss": "/absent", "all": "api", "anonymous": "brand", "short": "ro", "long": "account"}


def window(predicate, limit=21):
    # The anchor preserves the zero-total row. Only the first 21 IDs need a wide projection.
    return f"""SELECT coalesce(k.total,0) AS total, rows.*
        FROM (VALUES(1)) anchor(a)
        LEFT JOIN (SELECT count(*) OVER () AS total,id FROM {TABLE}
                   WHERE {predicate}{SORT}{limit}) k ON true
        LEFT JOIN (SELECT {FIELDS} FROM {TABLE}) rows ON rows.id=k.id
        ORDER BY rows.event_at DESC,rows.id DESC"""


def comparisons(group):
    """First statement in each pair is the current application query."""
    if group == "codes":
        return {name: dict(current=listing(predicate, reuse_page_count=True).full, window=window(predicate))
                for name, predicate in CODES.items()}
    if group != "uri":
        raise ValueError("Unknown filter group")
    # Fixed ASCII fixtures only. LIKE is not a drop-in replacement for arbitrary input.
    return {name: dict(current=listing(f"strpos(lower(request_uri),lower('{term}')) > 0",
                                       reuse_page_count=True).full,
                       pattern=listing(f"lower(request_uri) LIKE lower('%{term}%') ESCAPE '!'",
                                       reuse_page_count=True).full)
            for name, term in TERMS.items()}
