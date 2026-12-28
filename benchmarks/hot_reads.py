"""Brand and built-in template probes for the disposable HTTP fixture."""

import hashlib
import time
from uuid import UUID

from benchmark import MIGRATIONS
from http_metrics import brand, delta
from k6_runner import invoke
from queries import read
from reports_io import ROUNDS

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
    cases = {}
    for name in names:
        path = PATHS[name]
        if name in ("builtin", "localized"):
            path += "&language=" + language
        cases[name] = dict(path=path, records=records[name])
        if name in ("catalog", "localized", "custom"):
            cases[name]["total"] = len(records[name])
    return cases


def audit(pg, name, number, expected, *, serial=False):
    # Access logs are asynchronous, unlike the synchronous operation audits on log queries.
    actor = "account_id IS NULL" if name == "brand" else "account_id IS NOT NULL AND username='fixture-reader'"
    sql = f"""
        SELECT count(*), count(DISTINCT trace_id),
               count(*) FILTER (WHERE request_method='GET' AND request_uri='/api{PATHS[name].split('?')[0]}'
                    AND http_status=200 AND business_code=200 AND result=1 AND {actor})
        FROM freesia.sys_api_log
        WHERE api_time >= '2026-01-01' AND user_agent='{"Probe" if serial else "Trial"}/{int(number)}'
    """
    deadline = time.monotonic() + 10
    while True:
        counts = list(map(int, read(pg, sql).split("|")))
        if counts == [expected] * 3:
            return expected
        if counts[0] >= expected or time.monotonic() >= deadline:
            raise RuntimeError(f"Access audit mismatch: expected {expected}, found {counts}")
        time.sleep(.1)


def probe(pg, load, config):
    # Each protected trial includes one login. Verify the same login in isolation
    # before attributing singleton reads to a single serial request.
    initial = brand(pg)
    invoke(load, dict(config, name="loginControl"), preflight=True)
    if delta(initial, brand(pg))["calls"]:
        raise RuntimeError("Session setup also reads the brand")
    result = {}
    for index, name in enumerate(config["cases"]):
        calls = []
        for number in range(ROUNDS):
            sequence = index * ROUNDS + number + 1
            before = brand(pg)
            invoke(load, dict(config, name=name, clients=1, transactions=1, marker=f"Probe/{sequence}"))
            calls.append(delta(before, brand(pg))["calls"])
            audit(pg, name, sequence, 1, serial=True)
        duplicates = sum(max(n - 1, 0) for n in calls)
        result[name] = dict(global_calls=calls, duplicate_calls=duplicates,
                            duplicate_fraction=duplicates / sum(calls) if sum(calls) else None)
    return result
