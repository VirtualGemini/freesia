"""Brand and built-in template probes for the disposable HTTP fixture."""

import hashlib
import time
from uuid import UUID

from benchmark import MIGRATIONS
from queries import read

PRODUCTS = {"productEn": "Benchmark", "productZh": "基准品牌"}
PATHS = {
    "brand": "/brand",
    "builtin": "/mail-template/builtin?sendType=LOGIN_CODE",
    "catalog": "/mail-template/page?templateType=SYSTEM",
    "localized": "/mail-template/page?templateType=SYSTEM",
    "custom": "/mail-template/page?templateType=CUSTOM",
}


def catalog():
    """Resolve stable keys from the shipped catalogs, not from an HTTP response."""
    entries = []
    for language in ("en", "zh"):
        path = MIGRATIONS.parents[1] / "notification/templates" / (language + ".properties")
        for line in path.read_text(encoding="utf-8").splitlines():
            key, _, name = line.partition("=")
            if not key.endswith(".name"):
                continue
            purpose = key.removesuffix(".name")
            raw = f"freesia:notification:template:{purpose}:{language}".encode()
            # Same stable UUID format as UUID.nameUUIDFromBytes (not a security hash).
            identity = UUID(bytes=hashlib.md5(raw, usedforsecurity=False).digest(), version=3)
            entries.append(dict(id=str(identity), language=language, sendType=purpose, name=name,
                                subject=PRODUCTS["product" + language.title()] + " — " + name))
    keys = {(row["sendType"], row["language"]) for row in entries}
    if not 0 < len(entries) == len(keys) <= 20 or any((p, lang) not in keys for p, _ in keys for lang in ("en", "zh")):
        raise ValueError("Expected a single page of paired built-in templates")
    return sorted(entries, key=lambda row: (row["sendType"], row["language"]))


def expectations(language, names):
    entries = catalog()
    local = [row for row in entries if row["language"] == language]
    login, = [row for row in local if row["sendType"] == "LOGIN_CODE"]
    records = dict(brand=[], builtin=[login], catalog=entries, localized=local, custom=[])
    return {name: dict(path=PATHS[name] + ("&language=" + language if name in ("builtin", "localized") else ""),
                       records=records[name]) for name in names}


def audit(pg, name, number, expected):
    # Access logs are asynchronous, unlike the synchronous operation audits on log queries.
    actor = "account_id IS NULL" if name == "brand" else "account_id IS NOT NULL AND username='fixture-reader'"
    sql = f"""
        SELECT count(*), count(DISTINCT trace_id),
               count(*) FILTER (WHERE request_method='GET' AND request_uri='/api{PATHS[name].split('?')[0]}'
                    AND http_status=200 AND business_code=200 AND result=1 AND {actor})
        FROM freesia.sys_api_log
        WHERE api_time >= '2026-01-01' AND user_agent='Trial/{int(number)}'
    """
    deadline = time.monotonic() + 10
    while True:
        counts = list(map(int, read(pg, sql).split("|")))
        if counts == [expected] * 3:
            return expected
        if counts[0] >= expected or time.monotonic() >= deadline:
            raise RuntimeError(f"Access audit mismatch: expected {expected}, found {counts}")
        time.sleep(.1)
