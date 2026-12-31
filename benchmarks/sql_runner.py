"""Measure read-only API log or mail statements against a retained benchmark run."""

import argparse
import fcntl
import hashlib
import json
import re
import signal
import subprocess
import sys
from datetime import datetime, timezone

import http_cases
import log_plans
import mail_queries
import mail_records
from benchmark import HERE, SCALES, dataset, interrupt, parameters, provenance, variables
from database import container, docker, wait_ready
from pgbench import measure
from queries import read, scenarios, verify
from reports_io import REPORTS, ROUNDS, save


def preflight(cid, run, manifest, suite):
    profiles = (parameters(scale) for scale in SCALES)
    params = next((p for p in profiles if p == manifest["parameters"]), None)
    language, build = manifest["language"], manifest["index_build"]
    if (manifest["run"] != run or language not in ("en", "zh") or build not in ("during", "after")
            or not params or manifest["api"]["rows"] != params["rows"]):
        raise ValueError("Invalid benchmark manifest")
    source = dataset(language, params, build)
    if hashlib.sha256(source.encode()).hexdigest() != manifest["dataset_sha256"]:
        raise RuntimeError("Stale dataset fingerprint")
    image, network, cpus, memory = docker(
        "inspect", "--format", "{{.Image}} {{.HostConfig.NetworkMode}} "
        "{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}}", cid).split()
    if image != manifest["image"] or network != "none":
        raise RuntimeError("Expected the original offline benchmark image")

    # Recheck the live fixture, including ties, distribution, business codes and controls.
    setup = variables(params) + "SELECT pg_current_wal_insert_lsn() AS wal_start \\gset\n"
    live = json.loads(read(cid, "\n" + setup + (HERE / "datasets/verify.sql").read_text()))
    keys = ("postgres", "api", "checks", "page_sha256")
    if not all(live["checks"].values()) or any(live[k] != manifest[k] for k in keys):
        raise RuntimeError("Live dataset no longer matches its manifest")
    settings = read(cid, """
        SELECT json_object_agg(name, current_setting(name)) FROM pg_settings
        WHERE name IN ('shared_buffers','work_mem','max_parallel_workers_per_gather',
                       'effective_cache_size','random_page_cost','seq_page_cost','jit')
    """)
    tables = "'mail_message','mail_attempt','mail_target'" if suite == "mail" else "'sys_api_log'"
    indexes = read(cid, f"""
        SELECT json_object_agg(indexrelname,pg_relation_size(indexrelid))
        FROM pg_stat_user_indexes WHERE schemaname='freesia' AND relname IN ({tables})
    """)
    return dict(index_bytes=json.loads(indexes),
                pgbench=docker("exec", cid, "pgbench", "--version"), settings=json.loads(settings),
                cpus=int(cpus) / 1e9, memory_bytes=int(memory))


def run_suite(cid, args, manifest, path):
    environment = preflight(cid, args.run, manifest, args.suite)
    if args.suite == "log-plans":
        available = http_cases.pages(manifest["api"]["rows"])
        del available["detail"]
        cases = list(dict.fromkeys(args.case or available))
        if set(cases) - available.keys():
            raise ValueError("Unknown or unavailable HTTP list: " + ", ".join(available))
    elif args.suite == "mail":
        names = list(dict.fromkeys(args.case or mail_records.CASES))
        if set(names) - set(mail_records.CASES):
            raise ValueError("Unknown mail case")
        cases = mail_queries.scenarios(cid, manifest["parameters"]["controls"], names)
    else:
        cases = scenarios(cid, manifest["api"]["rows"])
        if args.case:
            if set(args.case) - cases.keys():
                raise ValueError("Unknown or unavailable case for this scale: " + ", ".join(cases))
            cases = {key: cases[key] for key in dict.fromkeys(args.case)}

    report = dict(suite=args.suite, complete=False, dataset=manifest, runner=provenance(),
                  environment=environment, checks={}, results=[])
    if args.suite == "log-plans":
        report.update(protocol="sql-prepare", cases=cases, clients=1)
    else:
        report.update(compare_baseline=args.compare_baseline, protocol="simple", clients=args.clients,
                      transactions_per_client=args.transactions, rounds=ROUNDS, cache=args.cache)
    save(path, report)
    try:
        if args.suite == "log-plans":
            log_plans.collect(cid, cases, report, path)
        else:
            collect(cid, args, path, cases, report)
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        save(path, report)
        raise
    report["complete"] = True
    save(path, report)


def collect(cid, args, path, cases, report):
    check = mail_queries.verify if args.suite == "mail" else verify
    for name, case in cases.items():
        total, size = check(cid, case)
        report["checks"][name] = dict(total=total, rows=size)
    save(path, report)

    for name, case in cases.items():
        statements = case.statements()
        if args.compare_baseline and case.baseline:
            statements["baseline"] = case.baseline
        for part, sql in statements.items():
            item = dict(case=name, statement=part, sql=sql, rounds=[])
            report["results"].append(item)
            save(path, report)
            plan = read(cid, "EXPLAIN (ANALYZE, BUFFERS, TIMING OFF, FORMAT JSON) " + sql)
            item["explain"] = json.loads(plan)[0]
            save(path, report)
            if args.cache == "warm":
                measure(cid, sql, args.clients, 1)
            for number in range(1, ROUNDS + 1):
                if args.cache == "restart":
                    docker("restart", cid)
                    wait_ready(cid)
                result = measure(cid, sql, args.clients, args.transactions)
                item["rounds"].append(result)
                save(path, report)
                print(f"{name}.{part} #{number} n={result['samples']} "
                      f"p50={result['p50_ms']} ms tps={result['tps']:.2f}", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run")
    parser.add_argument("--suite", choices=("logs", "mail", "log-plans"), default="logs")
    parser.add_argument("--clients", type=int, choices=(1, 8, 32), default=1)
    parser.add_argument("--transactions", type=int, default=1)
    parser.add_argument("--case", action="append")
    parser.add_argument("--compare-baseline", action="store_true",
                        help="Also measure the previous full statement for changed queries")
    parser.add_argument("--cache", choices=("warm", "restart"), default="warm")
    args = parser.parse_args(argv)
    if not re.fullmatch("[0-9a-f]{12}", args.run):
        parser.error("Expected a 12-character benchmark run ID")
    if not 1 <= args.transactions <= 1000 or (args.cache == "restart" and args.transactions != 1):
        parser.error("Use 1..1000 transactions per client, exactly 1 with --cache restart")
    if any(not name.isalnum() for name in args.case or []):
        parser.error("Expected a scenario name")
    if args.suite == "log-plans" and (args.compare_baseline or args.clients != 1
                                      or args.transactions != 1 or args.cache != "warm"):
        parser.error("Plan probes do not support pgbench or baseline options")
    cid = container(args.run)
    with (REPORTS / f"{args.run}.json").open() as file:
        fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
        manifest = json.load(file)
        stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
        path = REPORTS / f"{args.run}-sql-{stamp}.json"
        print(f"SQL report: {path}", flush=True)
        run_suite(cid, args, manifest, path)
        return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"SQL benchmark failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"SQL benchmark failed: {error}")
