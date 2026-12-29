"""Run real HTTP requests against a fresh, disposable Freesia server."""

import argparse
import secrets
import shutil
import signal
import subprocess
import sys
from contextlib import nullcontext

import hot_reads
import mail_records
from benchmark import HERE, SCALES, check_space, index_build, interrupt, parameters, provenance
from database import docker
from http_budget import compare
from http_cases import expectations, pages
from http_metrics import observe
from http_stack import application
from k6_runner import InvalidTrial, access_audit, audit, install, invoke
from queries import read
from reports_io import REPORTS, ROUNDS, save


def environment(services):
    result = {}
    for name, cid in services.items():
        image, cpus, memory = docker(
            "inspect", "--format", "{{.Image}} {{.HostConfig.NanoCpus}} {{.HostConfig.Memory}}", cid).split()
        result[name] = dict(image=image, cpus=int(cpus) / 1e9, memory_bytes=int(memory))
    arch, cores, ram = docker("info", "--format", "{{.Architecture}} {{.NCPU}} {{.MemTotal}}").split()
    result["engine"] = dict(architecture=arch, cpus=int(cores), memory_bytes=int(ram))
    result["version"] = docker("exec", services["k6"], "k6", "version")
    return result


def counters(services):
    result = {}
    for name, cid in services.items():
        values = docker("exec", cid, "sh", "-c", """
            cd /sys/fs/cgroup || exit 0
            if test -r cpu.stat; then cat cpu.stat; fi
            if test -r memory.peak; then echo peak $(cat memory.peak); fi
        """)
        result[name] = {key: int(value) for key, value in (line.split() for line in values.splitlines())}
    return result


def resources(before, after):
    result = {}
    for name, end in after.items():
        start = before[name]
        result[name] = {key: end[key] - start[key] for key in ("usage_usec", "throttled_usec")
                        if key in end and key in start}
        if "peak" in end:
            result[name]["lifetime_memory_peak_bytes"] = end["peak"]
    return result


def collect(services, owner, report, path):
    pg, load = services["postgres"], services["k6"]
    rows = report["dataset"]["api"]["rows"]
    hot = report["suite"] == "hot"
    mail = report["suite"] == "mail"
    if mail:
        cases = mail_records.expectations(pg, report["dataset"]["parameters"]["controls"], report["cases"])
    elif hot:
        cases = hot_reads.expectations(report["language"], report["cases"])
    else:
        cases = expectations(pg, rows, report["cases"])
    report["checks"] = {k: dict(total=v.get("total"), rows=len(v["records"])) for k, v in cases.items()}
    save(path, report)
    install(load)
    config = dict(language=report["dataset"]["language"], clients=report["clients"],
                  organization=read(pg, "SELECT id FROM freesia.sys_organization WHERE code='BENCH_2'"),
                  password=secrets.token_hex(20), cases=cases)
    if hot:
        config["products"] = hot_reads.PRODUCTS
    if mail:
        config["mail"] = True
    invoke(load, dict(config, owner=owner), preflight=True)
    report["preflight"] = True
    if hot:
        report["serial"] = hot_reads.probe(pg, load, config)
    for name in report["cases"]:
        config["name"] = name
        invoke(load, dict(config, marker="Warmup/1", transactions=1))
        for number in range(1, ROUNDS + 1):
            sequence = len(report["results"]) + 1
            trial = dict(case=name, round=number)
            report["results"].append(trial)
            save(path, report)
            before = counters(services)
            with observe(services, trial, hot=hot) if report["observe"] else nullcontext():
                result = invoke(load, dict(config, marker=f"Trial/{sequence}",
                                           transactions=report["transactions_per_client"]))
            trial.update(result, cgroup=resources(before, counters(services)))
            if mail:
                trial["audited"] = access_audit(pg, mail_records.PATH, sequence, result["samples"])
            elif hot:
                trial["audited"] = hot_reads.audit(pg, name, sequence, result["samples"])
            else:
                trial["audited"] = audit(pg, sequence, result["samples"])
            save(path, report)
            print(f"{name} #{number} n={result['samples']} p50={result['p50_ms']:.2f} ms", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument("--suite", choices=("logs", "hot", "mail"), default="logs")
    parser.add_argument("--observe", action="store_true", help="Sample pool acquisition and PostgreSQL activity")
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    parser.add_argument("--scale", choices=SCALES, default="10k")
    parser.add_argument("--index-build", choices=("during", "after"))
    parser.add_argument("--confirm-large", choices=("1m", "10m", "100m"))
    parser.add_argument("--clients", type=int, choices=(1, 8, 32), default=1)
    parser.add_argument("--transactions", type=int, default=1)
    parser.add_argument("--case", action="append")
    args = parser.parse_args(argv)
    params = parameters(args.scale)
    if params["rows"] >= 1_000_000 and args.confirm_large != args.scale:
        parser.error("Large datasets require --confirm-large matching --scale")
    if not 1 <= args.transactions <= 1000:
        parser.error("Expected 1..1000 transactions per client")
    hot = args.suite == "hot"
    if hot and args.scale != "10k":
        parser.error("Hot reads use the 10k fixture only")
    available = hot_reads.PATHS if hot else pages(params["rows"])
    if args.suite == "mail":
        available = mail_records.CASES
    if set(args.case or []) - set(available):
        parser.error("Expected a scenario available at this scale: " + ", ".join(available))
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    build = index_build(args.scale, args.index_build)
    run = secrets.token_hex(6)
    REPORTS.mkdir(exist_ok=True)
    path = REPORTS / f"{run}-http.json"
    print(f"HTTP report: {path}", flush=True)
    revision = provenance()
    if subprocess.check_output(["git", "status", "--porcelain", "--", "freesia-admin"], cwd=HERE.parent):
        revision["inputs_dirty"] = True
    report = dict(suite=args.suite, observe=hot or args.observe, complete=False, run=run, runner=revision,
                  clients=args.clients, rounds=ROUNDS,
                  scale=args.scale, language=args.language, index_build=build, warmup_per_client=1,
                  transactions_per_client=args.transactions, cases=list(dict.fromkeys(args.case or available)),
                  results=[], preflight=False)
    save(path, report)
    try:
        with application(run, params, args.language, build, observe=report["observe"]) as (services, dataset, owner):
            report.update(dataset=dataset, environment=environment(services))
            collect(services, owner, report, path)
        if args.suite != "mail":  # No frozen HTTP budget for message queries.
            report["latency_budget"] = compare(report)
    except (Exception, KeyboardInterrupt) as exc:
        report["failure"] = dict(kind=type(exc).__name__, exit_code=getattr(exc, "returncode", None))
        if isinstance(exc, InvalidTrial):
            report["failure"]["counts"] = exc.counts
        save(path, report)
        raise
    report["complete"] = True
    save(path, report)
    return path


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"HTTP benchmark subprocess failed (exit {error.returncode})")
    except (OSError, RuntimeError, ValueError, KeyError) as error:
        sys.exit(f"HTTP benchmark failed: {error}")
