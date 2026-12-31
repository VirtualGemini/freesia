"""Disposable PostgreSQL cluster for Freesia benchmarks. No external DSNs."""

import os
import secrets
import subprocess
import time
from contextlib import contextmanager

IMAGE = "postgres:18.4"
DATABASE = "freesia_benchmark"
LABEL = "org.freesia.benchmark=dataset"
GIB = 1024 ** 3


def docker(*args, sql=None, env=None):
    return subprocess.run(
        ["docker", *args], input=sql, env=env, text=True, check=True,
        stdout=subprocess.PIPE, stderr=subprocess.PIPE if sql is not None else None
    ).stdout.strip()


def container(run):
    if len(run) != 12 or any(c not in "0123456789abcdef" for c in run):
        raise ValueError("Expected a 12-character benchmark run ID")
    matches = docker("ps", "--no-trunc", "--filter", f"label={LABEL}",
                     "--filter", f"name=^/freesia-bench-{run}$", "--quiet")
    if not matches or len(matches.splitlines()) != 1:
        raise RuntimeError("No unique running benchmark with this ID")
    return matches


def execute(cid, sql):
    return docker("exec", "-i", cid, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                  "-h", "/var/run/postgresql", "-U", DATABASE, "-d", DATABASE, sql=sql)


def free_bytes(cid):
    # Inspect the actual data volume, not the filesystem hosting the checkout.
    result = docker("exec", cid, "df", "-Pk", "/var/lib/postgresql")
    return int(result.splitlines()[-1].split()[3]) * 1024


def wait_ready(cid):
    # The entrypoint also starts a temporary server during initdb.
    for _ in range(120):
        if docker("exec", cid, "cat", "/proc/1/comm") == "postgres":
            if docker("exec", cid, "sh", "-c",
                      'pg_isready -q -U "$POSTGRES_USER" && echo ready || true') == "ready":
                break
        time.sleep(0.5)
    else:
        raise RuntimeError("PostgreSQL did not start within 60 seconds")


@contextmanager
def cluster(keep=False, *, jdbc=False):
    if jdbc and keep:
        raise ValueError("JDBC probes require a disposable cluster")
    # JDBC loads under the same socket-only guard, then enables loopback via
    # ALTER SYSTEM and a restart. A command-line GUC would override that change.
    init = ("-e", "POSTGRES_INITDB_ARGS=--set=listen_addresses=") if jdbc else ()
    listen = () if jdbc else ("-c", "listen_addresses=")
    run = secrets.token_hex(6)
    # --rm also removes the image's anonymous data volume on exit.
    cid = docker("run", "-d", "--rm", "--name", f"freesia-bench-{run}", "--label", LABEL,
                 "--network", "none", "--cpus", "2", "--memory", "768m",
                 "-e", f"POSTGRES_USER={DATABASE}", "-e", f"POSTGRES_DB={DATABASE}",
                 "-e", "POSTGRES_PASSWORD", *init, IMAGE,
                 "postgres", *listen, "-c", "timezone=UTC",
                 env={**os.environ, "POSTGRES_PASSWORD": secrets.token_urlsafe(32)})
    ready = False
    try:
        print(f"Run: {run}", flush=True)
        wait_ready(cid)
        yield run, cid
        ready = True
    finally:
        if not (keep and ready):
            docker("stop", cid)
