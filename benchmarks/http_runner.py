"""Run real HTTP requests against a fresh, disposable Freesia server."""

import argparse
import secrets
import shutil
import signal
import subprocess
import sys

import hot_reads
import mail_records
import mixed_archive
import mixed_cleanup
import mixed_reads
import mixed_recovery
from benchmark import HERE, SCALES, check_space, index_build, interrupt, parameters, provenance
from database import docker
from http_budget import compare
from http_cases import expectations, pages
from http_metrics import window
from http_stack import application
from k6_runner import InvalidTrial, access_audit, audit, duration_limit, install, invoke
from queries import read
from reports_io import REPORTS, ROUNDS, save


class IncompleteSuite(RuntimeError):
    """Finished traversing the cases but at least one round timed out."""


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
    config = dict(language=report["dataset"]["language"], clients=report.get("clients"),
                  organization=read(pg, "SELECT id FROM freesia.sys_organization WHERE code='BENCH_2'"),
                  password=secrets.token_hex(20), cases=cases)
    if hot:
        config["products"] = hot_reads.PRODUCTS
    if mail:
        config["mail"] = True
    if "createGroup" in report.get("profile", {}).get("streams", {}):
        config["writerPassword"] = secrets.token_hex(20)
    if report.get("archive"):
        config["archivePassword"] = secrets.token_hex(20)
        config["archiveConfig"] = read(pg, """
            SELECT id FROM freesia.sys_file_config WHERE storage=1 AND enabled AND NOT deleted
        """)
    invoke(load, dict(config, owner=owner), preflight=True)
    report["preflight"] = True
    if report["suite"] == "mixed":
        suite = mixed_recovery if "steps" in report["profile"] else mixed_reads
        suite.collect(services, config, report, path)
        return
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
            observations = {}
            transactions = report["transactions_per_client"]
            with window(services, observations, observe_db=report["observe"], hot=hot):
                try:
                    result = invoke(load, dict(config, marker=f"Trial/{sequence}", transactions=transactions))
                except InvalidTrial as exc:
                    if not (report.get("continue_on_timeout") and exc.timeout
                            and duration_limit(exc.timeout, config["clients"] * transactions, config["clients"])):
                        raise
                    trial["timeout"] = exc.timeout
            if "timeout" in trial:
                save(path, report)
                trial["drained"] = audit(pg, sequence, trial["timeout"]["started"], drain=True)
                report["results"].extend(dict(case=name, round=n, skipped=True)
                                         for n in range(number + 1, ROUNDS + 1))
                save(path, report)
                print(f"{name} #{number} timed out; skipping {ROUNDS - number} rounds", flush=True)
                break
            trial.update(observations, **result)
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
    parser.add_argument("--suite", choices=("logs", "hot", "mail", "mixed"), default="logs")
    parser.add_argument("--continue-on-timeout", action="store_true",
                        help="Logs only: skip remaining rounds of a timed-out case, then fail the suite")
    parser.add_argument("--observe", action="store_true", help="Sample pool acquisition and PostgreSQL activity")
    parser.add_argument("--language", choices=("en", "zh"), default="en")
    parser.add_argument("--scale", choices=SCALES, default="10k")
    parser.add_argument("--index-build", choices=("during", "after"))
    parser.add_argument("--confirm-large", choices=("1m", "10m", "100m"))
    parser.add_argument("--clients", type=int, choices=(1, 8, 32))
    parser.add_argument("--transactions", type=int)
    parser.add_argument("--seconds", type=int, help="Seconds per mixed round or recovery step (default 10)")
    parser.add_argument("--writes", action="store_true", help="Add two mail group creations/s to --suite mixed")
    experiment = parser.add_mutually_exclusive_group()
    experiment.add_argument("--recovery", action="store_true",
                            help="Run continuous mixed write steps at 1x, 2x, 3x and back (10..90 s per step)")
    experiment.add_argument("--cleanup", choices=("control", "run"),
                            help="Compare scheduled cleanup during mixed writes (20..600 seconds)")
    experiment.add_argument("--archive", choices=("control", "run"),
                            help="Add matched historical data and optionally archive it during mixed writes")
    parser.add_argument("--case", action="append")
    args = parser.parse_args(argv)
    if args.continue_on_timeout and args.suite != "logs":
        parser.error("--continue-on-timeout requires --suite logs")
    params = parameters(args.scale)
    if params["rows"] >= 1_000_000 and args.confirm_large != args.scale:
        parser.error("Large datasets require --confirm-large matching --scale")
    mixed = args.suite == "mixed"
    if (args.archive or args.cleanup or args.recovery) and not (mixed and args.writes):
        parser.error("Mixed experiments require --suite mixed --writes")
    if args.cleanup and args.seconds is None:
        args.seconds = 20
    if args.cleanup and args.seconds < 20:
        parser.error("Cleanup requires at least 20 seconds")
    if mixed:
        if args.case or args.transactions is not None or args.clients is not None:
            parser.error("Mixed loads use fixed scenarios, rates and VU counts")
        # Leave room in the 1200 s process limit for setup and final drain.
        maximum = 90 if args.recovery else 600
        if args.seconds is not None and not 10 <= args.seconds <= maximum:
            parser.error(f"Expected 10..{maximum} seconds")
    elif args.seconds is not None or args.writes:
        parser.error("--seconds and --writes require --suite mixed")
    if args.transactions is not None and not 1 <= args.transactions <= 1000:
        parser.error("Expected 1..1000 transactions per client")
    hot = args.suite == "hot"
    if hot and args.scale != "10k":
        parser.error("Hot reads use the 10k fixture only")
    available = hot_reads.PATHS if hot else pages(params["rows"])
    if args.suite == "mail":
        available = mail_records.CASES
    if mixed:
        available = mixed_reads.STREAMS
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
    report = dict(suite=args.suite, observe=mixed or hot or args.observe, complete=False, run=run, runner=revision,
                  rounds=ROUNDS, scale=args.scale, language=args.language, index_build=build,
                  cases=list(dict.fromkeys(args.case or available)),
                  results=[], preflight=False)
    if args.continue_on_timeout:
        report["continue_on_timeout"] = True
    if args.recovery:
        report["profile"] = mixed_recovery.profile(args.seconds or 10)
    elif mixed:
        report["profile"] = mixed_reads.profile(args.seconds or 10, writes=args.writes)
    else:
        report.update(clients=args.clients or 1, transactions_per_client=args.transactions or 1, warmup_per_client=1)
    extra = ""
    if args.cleanup:
        extra = mixed_cleanup.fixture()
        report["cleanup"] = dict(mode=args.cleanup, rows_per_round=mixed_cleanup.ROWS,
                                 retention_days=180, track_commit_timestamp=True)
    if args.archive:
        extra = mixed_archive.fixture()
        report["archive"] = dict(mode=args.archive, rows_per_round=mixed_archive.ROWS, storage="postgres")
    save(path, report)
    try:
        with application(run, params, args.language, build, observe=report["observe"],
                         extra_fixture=extra, track_commits=bool(args.cleanup)) as (services, dataset, owner):
            report.update(dataset=dataset, environment=environment(services))
            collect(services, owner, report, path)
        if args.continue_on_timeout and any("timeout" in t for t in report["results"]):
            raise IncompleteSuite("Log round timed out; diagnostic results only")
        if args.suite in ("logs", "hot"):
            report["latency_budget"] = compare(report)
        if args.recovery:
            for trial in report["results"]:
                trial["recovery"] = mixed_recovery.assess(trial, report["profile"], dirty=revision["inputs_dirty"])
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
