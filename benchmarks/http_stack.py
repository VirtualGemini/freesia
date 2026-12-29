"""Single-use application stack. No host ports, application volumes or external targets."""

import hashlib
import json
import secrets
import time
from contextlib import ExitStack, contextmanager

from benchmark import HERE, MIGRATIONS, check_space, fixture_sql, variables
from database import DATABASE, IMAGE, docker, execute, free_bytes, wait_ready

VALKEY = "valkey/valkey:8.1.6-alpine"
K6 = "grafana/k6:1.6.1"
JAVA = "java --enable-native-access=ALL-UNNAMED -jar /app/freesia-admin.jar"
APP = ("-e", "SPRING_PROFILES_ACTIVE=test", "-e", "FREESIA_FILE_ROOT=/var/lib/freesia/files",
       "-e", "FREESIA_MAIL_OWNERDIRECTORY=/var/lib/freesia/mail-owner",
       "-e", f"FREESIA_DB_URL=jdbc:postgresql://postgres:5432/{DATABASE}",
       "-e", f"FREESIA_DB_USERNAME={DATABASE}", "-e", "FREESIA_REDIS_HOST=valkey")
# Feed ephemeral credentials through stdin, never Docker arguments, metadata or host files.
CONNECT = """
read -r FREESIA_DB_PASSWORD
read -r FREESIA_REDIS_PASSWORD
export FREESIA_DB_PASSWORD FREESIA_REDIS_PASSWORD
"""
BOOTSTRAP = CONNECT + """
umask 077
cat > /tmp/initial
trap 'rm -f /tmp/initial' EXIT
""" + JAVA + " bootstrap-admin --username=fixture-owner --password-file=/tmp/initial"


def service(stack, network, name, image, cpus, memory, command, *flags):
    cid = docker("create", "--network", network, "--network-alias", name,
                 "--name", network + "-" + name, "--label", "org.freesia.http=" + network,
                 "--cpus", str(cpus), "--memory", memory, "--tmpfs", "/tmp",
                 "--entrypoint", "sh", *flags, image, "-ec", command)
    stack.callback(docker, "rm", "-fv", cid)
    docker("start", cid)
    return cid


def release(cid, secret):
    docker("exec", "-i", cid, "sh", "-ec", "umask 077; cat >/tmp/input; mv /tmp/input /tmp/secret",
           sql=secret)


def provision(cid, params, language, build, *, extra_fixture=""):
    check_space(params["rows"], free_bytes(cid))
    script = variables(params) + (HERE / "datasets/http_guard.sql").read_text() + fixture_sql(build) + extra_fixture
    result = json.loads(execute(cid, script))
    if not result["checks"] or not all(result["checks"].values()):
        raise RuntimeError("HTTP dataset verification failed")
    schema = MIGRATIONS / language / "V1__create_product_schema.sql"
    return dict(result, parameters=params, language=language, index_build=build,
                dataset_sha256=hashlib.sha256(schema.read_bytes() + script.encode()).hexdigest())


def wait_app(cid):
    for _ in range(90):
        if docker("exec", cid, "sh", "-c", "wget -q -T 2 -O /dev/null "
                  "http://127.0.0.1:8080/actuator/health/readiness 2>/dev/null && echo ready || true") == "ready":
            return
        time.sleep(1)
    raise RuntimeError("Application readiness timeout")


@contextmanager
def application(run, params, language, build, *, observe=False, extra_fixture="", track_commits=False):
    image = docker("build", "-q", str(HERE.parent / "freesia-admin")).splitlines()[-1]
    network = "freesia-http-" + run
    with ExitStack() as stack:
        nid = docker("network", "create", "--internal", "--label", "org.freesia.http=" + network, network)
        stack.callback(docker, "network", "rm", nid)
        # The initial password is only needed on the first boot.
        instrumentation = " -c shared_preload_libraries=pg_stat_statements" if observe else ""
        if track_commits:
            instrumentation += " -c track_commit_timestamp=on"
        pg = service(stack, network, "postgres", IMAGE, 2, "768m", f"""
            if [ ! -f "$PGDATA/PG_VERSION" ]; then
                until test -s /tmp/secret; do sleep .1; done
                export POSTGRES_PASSWORD="$(cat /tmp/secret)"
                rm /tmp/secret
            fi
            exec docker-entrypoint.sh postgres -c timezone=UTC -c freesia.fixture=http{instrumentation}
        """, "-e", f"POSTGRES_USER={DATABASE}")
        db_secret = secrets.token_hex(32)
        release(pg, db_secret)
        wait_ready(pg)
        cache_secret = secrets.token_hex(32)
        cache = service(stack, network, "valkey", VALKEY, 1, "128m",
                        "until test -s /tmp/secret; do sleep .1; done; exec valkey-server /tmp/secret",
                        "--user", "valkey")
        release(cache, f"requirepass {cache_secret}\nappendonly yes\n")
        owner = secrets.token_hex(24)
        connect = db_secret + "\n" + cache_secret + "\n"
        flags = (*APP, "-e", "FREESIA_DB_LANGUAGE=" + language)
        if observe:
            flags += ("-e", "MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,info,metrics")
        app = service(stack, network, "admin", image, 2, "768m",
                      "until test -s /tmp/secret; do sleep .2; done; exec </tmp/secret; rm /tmp/secret; "
                      + CONNECT + "exec " + JAVA, *flags)
        docker("exec", "-i", app, "sh", "-ec", BOOTSTRAP, sql=connect + owner)
        # Keep the existing socket-only safeguard on deferred index builds.
        if build == "after":
            execute(pg, "ALTER SYSTEM SET listen_addresses='';")
            docker("restart", pg)
            wait_ready(pg)
        dataset = provision(pg, params, language, build, extra_fixture=extra_fixture)
        if build == "after":
            execute(pg, "ALTER SYSTEM RESET listen_addresses;")
            docker("restart", pg)
            wait_ready(pg)
        if observe:
            execute(pg, "CREATE EXTENSION pg_stat_statements")
        release(app, connect)
        wait_app(app)
        load = service(stack, network, "k6", K6, 1, "256m", "exec sleep infinity")
        yield dict(postgres=pg, valkey=cache, admin=app, k6=load), dataset, owner
