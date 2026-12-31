"""Observe real pgJDBC plan reuse on disposable API log fixtures, not HTTP latency."""

import argparse
import base64
import hashlib
import json
import re
import secrets
import shutil
import signal
import subprocess
import sys
import tempfile
from contextlib import contextmanager
from pathlib import Path

from benchmark import HERE, check_space, interrupt, load_fixture, parameters, provenance
from database import cluster, docker, execute, wait_ready
from http_cases import WINDOW
from log_plans import statements
from queries import ORDER, TABLE, read
from reports_io import REPORTS, save
from sql_runner import preflight

JRE = "eclipse-temurin:25-jre-alpine"
DRIVER = Path.home() / ".m2/repository/org/postgresql/postgresql/42.7.15/postgresql-42.7.15.jar"
HISTORIES = dict(steady=["failure"] * 16, switch=["success"] * 9 + ["failure"] * 7,
                 alternating=["failure", "recent"] * 8)


def inputs(case, *, shape="triple"):
    success = case == "success"
    code = 200 if success else 500
    filters = dict(result=int(success), businessCode=code, httpStatus=code)
    if case == "recent":
        filters["apiTimeStart"] = "2025-12-31T00:00:00Z"
    if shape == "dual":
        del filters["businessCode"]
    elif shape == "unfiltered":
        filters = {}
    parts, binds = statements(filters, 0, 0, historical=shape == "triple")
    return bind_query(parts["full"], binds)


def bind_query(query, binds):
    names = []

    def bind(match):
        names.append(match[1])
        return "?"

    sql = re.sub(r"(?<!:):([A-Za-z]+)", bind, query)
    return " ".join(sql.split()), " ".join(str(binds[name][1]) for name in names)


def stage(cid, profile, rows):
    if profile not in ("original", "linked", "independent") or rows not in (10_000, 100_000):
        raise ValueError("Unexpected distribution or scale")
    if profile != "original":
        # Shuffle each consecutive 1,000 into every three-digit combination exactly
        # once. Code 000 stays at the original failure position in every group.
        # Equal 10% marginals, but either identical or independent flags.
        flags = ("n%10=0", "n/10%10=0", "n/100=0")
        result, http, business = flags if profile == "independent" else (flags[0],) * 3
        execute(cid, f"""
            DO $$
            BEGIN
                IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
                   OR inet_server_addr() IS NOT NULL OR current_setting('listen_addresses') <> '127.0.0.1'
                   OR (SELECT count(*) FROM {TABLE}) <> {rows} THEN
                    RAISE EXCEPTION 'Expected an isolated JDBC fixture';
                END IF;
            END $$;
            CREATE TEMP TABLE events AS
                SELECT l.*, ((i%1000 + 1000 - (i/1000*17+42)%1000)*137)%1000 AS n
                FROM (SELECT id, row_number() OVER (ORDER BY api_time,id)-1 AS i FROM {TABLE}) rank
                JOIN {TABLE} l USING(id);
            UPDATE events SET result=(NOT ({result}))::int,
                              http_status=CASE WHEN {http} THEN 500 ELSE 200 END,
                              business_code=CASE WHEN {business} THEN 500 ELSE 200 END;
            ALTER TABLE events DROP COLUMN n;
            TRUNCATE {TABLE};
            INSERT INTO {TABLE} SELECT * FROM events ORDER BY api_time,id;
            VACUUM (ANALYZE) {TABLE};
        """)
    histogram = json.loads(read(cid, f"""
        SELECT json_object_agg(code, n) FROM (
            SELECT concat_ws('/',result,http_status,business_code) code, count(*) n
            FROM {TABLE} GROUP BY 1
        ) counts
    """))
    if profile == "independent":
        expected = {f"{r}/{h}/{b}": rows * (9 if r else 1) * (9 if h == 200 else 1)
                    * (9 if b == 200 else 1) // 1000
                    for r in (0, 1) for h in (200, 500) for b in (200, 500)}
    else:
        failures = rows // (1000 if profile == "original" else 10)
        expected = {"0/500/500": failures, "1/200/200": rows - failures}
    if histogram != expected:
        raise RuntimeError("Unexpected outcome distribution")
    keys = read(cid, f"""
        SELECT encode(sha256(convert_to(string_agg(id::text, ',' ORDER BY api_time,id),'UTF8')),'hex')
        FROM {TABLE} WHERE result=0 AND http_status=500 AND business_code=500
    """)
    return histogram, keys


def reference(cid, case, *, shape="triple"):
    result, code = (1, 200) if case == "success" else (0, 500)
    start = "2025-12-31" if case == "recent" else WINDOW["apiTimeStart"]
    source = f"FROM {TABLE}"
    if shape != "unfiltered":
        source += f" WHERE result={result} AND http_status={code}"
    if shape == "triple":
        source += f""" AND business_code={code} AND api_time BETWEEN '{start}' AND '{WINDOW["apiTimeEnd"]}'"""
    # Do not infer business_code from status: the UI does not filter on it.
    page = f"SELECT id,result,coalesce(business_code::text,'null'),http_status {source}{ORDER}"
    total, *records = read(cid, f"SELECT count(*) {source}; {page}").splitlines()
    if not records or len(records) != min(int(total), 21):
        raise RuntimeError("Invalid reference page")
    return ",".join(total + ":" + record.replace("|", ":") for record in records)


def enable_observation(cid, password):
    # Limit instrumentation to this read-only role. Deliver JSON via JDBC notices,
    # without parsing shared server logs or issuing an extra EXECUTE per sample.
    execute(cid, f"""
        CREATE ROLE plan_reader LOGIN PASSWORD '{password}' CONNECTION LIMIT 1;
        GRANT USAGE ON SCHEMA freesia TO plan_reader;
        GRANT SELECT ON {TABLE} TO plan_reader;
        ALTER ROLE plan_reader SET statement_timeout='15s';
        ALTER ROLE plan_reader SET default_transaction_read_only=on;
        ALTER ROLE plan_reader SET session_preload_libraries='auto_explain';
        ALTER ROLE plan_reader SET auto_explain.log_min_duration=0;
        ALTER ROLE plan_reader SET auto_explain.log_analyze=on;
        ALTER ROLE plan_reader SET auto_explain.log_buffers=on;
        ALTER ROLE plan_reader SET auto_explain.log_timing=off;
        ALTER ROLE plan_reader SET auto_explain.log_format=json;
        ALTER ROLE plan_reader SET auto_explain.log_level=notice;
        ALTER SYSTEM SET listen_addresses='127.0.0.1';
    """)
    docker("restart", cid)
    wait_ready(cid)
    if execute(cid, "SHOW listen_addresses") != "127.0.0.1":
        raise RuntimeError("Expected loopback only")


@contextmanager
def observer(cid, classes):
    jvm = docker("run", "--rm", "-d", "--network", "container:" + cid, "--cpus", "1",
                 "--memory", "256m", "--entrypoint", "sleep", JRE, "600")
    try:
        docker("cp", str(classes) + "/.", jvm + ":/tmp/")
        yield jvm
    finally:
        docker("rm", "-f", jvm)


def decode(lines, cases, sql, expected):
    pid, threshold, driver, java = lines[0].split("\t")
    if threshold != "5" or driver != "42.7.15" or len(lines) != len(cases) + 1:
        raise RuntimeError("Unexpected pgJDBC configuration or incomplete history")
    name, custom, generic = "-", 0, 0
    samples = []
    slots = iter(range(1, sql.count("?") + 1))
    prepared = re.sub(r"\?", lambda _: f"${next(slots)}", sql)
    for i, (line, case) in enumerate(zip(lines[1:], cases), 1):
        current, c, g, page, encoded = line.split("\t")
        c, g = int(c), int(g)
        if i < int(threshold):
            if (current, c, g) != ("-", 0, 0):
                raise RuntimeError("Unexpected early prepare")
            mode = "unnamed"
        else:
            delta = (c - custom, g - generic)
            if current == "-" or name not in ("-", current) or delta not in ((1, 0), (0, 1)):
                raise RuntimeError("Cannot attribute prepared plan")
            mode = "custom" if c > custom else "generic"
        name, custom, generic = current, c, g
        explain = json.loads(base64.b64decode(encoded, validate=True))
        root = explain["Plan"]
        if (page != expected[case] or explain["Query Text"] != prepared or root["Actual Loops"] != 1
                or root["Actual Rows"] != len(page.split(","))):
            raise RuntimeError(f"Unexpected page or plan at {case} execution {i}")
        samples.append(dict(call=i, case=case, mode=mode, name=name, custom=c, generic=g,
                            visits=root["Shared Hit Blocks"] + root["Shared Read Blocks"], explain=explain))
    return dict(pid=int(pid), driver=driver, java=java, threshold=int(threshold), samples=samples)


def observe(jvm, password, cases, expected, *, shape="triple"):
    statements = [inputs(case, shape=shape) for case in cases]
    return observe_bound(jvm, password, cases, expected, statements)


def observe_bound(jvm, password, cases, expected, statements, *, full=False):
    sql = statements[0][0]
    if any(query != sql for query, _ in statements):
        raise RuntimeError("Cases must share a statement")
    payload = "\n".join([password, sql, *(values for _, values in statements)])
    lines = docker("exec", "-i", jvm, "java", "-cp", "/tmp:/tmp/pg.jar", "FailureProbe",
                   *(["full"] if full else []), sql=payload).splitlines()
    return decode(lines, cases, sql, expected)


def collect(cid, jvm, password, report, path):
    for profile in ("original", "linked", "independent"):
        histogram, keys = stage(cid, profile, report["dataset"]["api"]["rows"])
        expected = {case: reference(cid, case) for case in ("failure", "success", "recent")}
        if profile == "independent" and keys != report["profiles"]["original"]["failure_keys_sha256"]:
            raise RuntimeError("Changed failure keys")
        sessions = {}
        report["profiles"][profile] = dict(histogram=histogram, failure_keys_sha256=keys,
                                           expected=expected, sessions=sessions)
        for history, cases in HISTORIES.items():
            report["pending"] = dict(profile=profile, history=history)
            save(path, report)
            session = observe(jvm, password, cases, expected)
            sessions[history] = session
            del report["pending"]
            save(path, report)
            print(profile, history, " ".join(s["mode"][0] for s in session["samples"]), flush=True)


def run(argv, description, suffix, study):
    parser = argparse.ArgumentParser(description=description, allow_abbrev=False)
    parser.add_argument("--scale", choices=("10k", "100k"), default="10k")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{secrets.token_hex(6)}-{suffix}.json"
    print(f"Failure plan report: {path}", flush=True)
    report = dict(complete=False, runner=provenance(), profiles={})
    save(path, report)
    try:
        with tempfile.TemporaryDirectory() as classes:
            jar = Path(classes) / "pg.jar"
            shutil.copyfile(DRIVER, jar)
            report["driver_sha256"] = hashlib.sha256(jar.read_bytes()).hexdigest()
            subprocess.run(["javac", "--release", "25", "-proc:none", "-cp", jar, "-d", classes,
                            HERE / "FailureProbe.java"], check=True)
            with cluster(jdbc=True) as (run, cid):
                manifest = load_fixture(run, cid, params, "en", "after")
                report["dataset"] = manifest
                report["environment"] = preflight(cid, run, manifest, "logs")
                password = secrets.token_hex(24)
                enable_observation(cid, password)
                with observer(cid, classes) as jvm:
                    report["jre_image"] = docker("inspect", "--format", "{{.Image}}", jvm)
                    study(cid, jvm, password, report, path)
                if provenance() != report["runner"]:
                    raise RuntimeError("Benchmark inputs changed")
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        save(path, report)
        raise
    report["complete"] = True
    save(path, report)
    return path


def main(argv=None):
    return run(argv, __doc__, "failure-reuse", collect)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"Failure plan probe failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError, IndexError) as error:
        sys.exit(f"Failure plan probe failed: {error}")
