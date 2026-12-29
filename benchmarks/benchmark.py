"""Build and check an isolated, versioned Freesia dataset."""

import argparse
import hashlib
import json
import shutil
import signal
import subprocess
import sys
from pathlib import Path

from database import GIB, cluster, container, docker, execute, free_bytes

HERE = Path(__file__).resolve().parent
MIGRATIONS = HERE.parent / "freesia-admin/freesia-system/src/main/resources/db/migration"
SCALES = {"10k": 10_000, "100k": 100_000, "1m": 1_000_000, "10m": 10_000_000, "100m": 100_000_000}


def parameters(scale):
    rows = SCALES[scale]
    return dict(rows=rows, seed=42, accounts=min(rows // 10, 100_000),
                controls=min(rows // 10, 1_000_000), batch=5_000 if scale == "10k" else 50_000)


def check_space(rows, available):
    # Planning allowance, not a guarantee: indexes, controls, WAL and scratch.
    required = 2 * GIB + rows * 2048
    if available < required:
        raise RuntimeError(f"Need {required:,} free bytes; found {available:,}")


def index_build(scale, requested):
    return requested or ("after" if scale == "100m" else "during")


def variables(params):
    return "".join(f"\\set {key} {value}\n" for key, value in params.items())


def dataset(language, params, build="during"):
    schema = MIGRATIONS / language / "V1__create_product_schema.sql"
    files = HERE / "datasets"
    inputs = [files / "guard.sql", schema]
    return variables(params) + "\n".join(p.read_text(encoding="utf-8") for p in inputs) + "\n" + fixture_sql(build)


def fixture_sql(build):
    """Load only after a target-specific isolation check and the product migration."""
    files = HERE / "datasets"
    inputs = []
    if build == "after":
        inputs.append(files / "defer_indexes.sql")
    inputs.append(files / "generate.sql")
    if build == "after":
        inputs.append(files / "restore_indexes.sql")
    inputs.extend([files / "controls.sql", files / "verify.sql"])
    return "\n".join(p.read_text(encoding="utf-8") for p in inputs)


def provenance():
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=HERE, text=True).strip()
    dirty = subprocess.check_output(["git", "status", "--porcelain", "--", HERE, MIGRATIONS], cwd=HERE)
    return dict(commit=commit, inputs_dirty=bool(dirty))


def load_fixture(run, cid, params, language, build):
    """Initialize only a fresh offline cluster. The SQL guard runs before V1."""
    check_space(params["rows"], free_bytes(cid))
    sql = dataset(language, params, build)
    revision = provenance()
    result = json.loads(execute(cid, sql))
    failed = [name for name, ok in result["checks"].items() if ok is not True]
    if failed or not result["checks"]:
        raise RuntimeError(f"Invalid dataset: {failed or 'no checks'}")
    return dict(result, run=run, language=language, parameters=params, index_build=build,
                dataset_sha256=hashlib.sha256(sql.encode()).hexdigest(), **revision,
                image=docker("inspect", "--format", "{{.Image}}", cid))


def prepare(args):
    params = parameters(args.scale)
    build = index_build(args.scale, args.index_build)
    check_space(params["rows"], shutil.disk_usage(HERE).free)
    with cluster(keep=args.command == "prepare") as (run, cid):
        result = load_fixture(run, cid, params, args.language, build)
        report = HERE / "reports" / f"{run}.json"
        report.parent.mkdir(exist_ok=True)
        report.write_text(json.dumps(result, indent=2) + "\n")
        print(f"Verified {result['api']['rows']:,} API logs. Manifest: {report}")
        if args.command == "prepare":
            print(f"Remove with: make benchmark-clean RUN={run}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("smoke", "prepare"):
        command = commands.add_parser(name)
        command.add_argument("--language", choices=("en", "zh"), default="en")
        if name == "prepare":
            command.add_argument("--scale", choices=SCALES, required=True)
            command.add_argument("--index-build", choices=("during", "after"))
            command.add_argument("--confirm-large", choices=("1m", "10m", "100m"))
        else:
            command.set_defaults(scale="10k", index_build="during")
    commands.add_parser("clean").add_argument("run")
    args = parser.parse_args(argv)
    if args.command == "clean":
        docker("stop", container(args.run))
        return
    if SCALES[args.scale] >= 1_000_000 and args.confirm_large != args.scale:
        parser.error("Large datasets require --confirm-large matching --scale")
    prepare(args)


def interrupt(signum, frame):
    raise KeyboardInterrupt


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, interrupt)
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except subprocess.CalledProcessError as error:
        sys.exit(f"Benchmark failed: {error.stderr or error}")
    except (OSError, RuntimeError, ValueError) as error:
        sys.exit(f"Benchmark failed: {error}")
