"""Independent checks for the optional, historical API log maintenance fixture."""

import hashlib
import io
import json
import re
import time
import zipfile
from datetime import date, timedelta
from uuid import UUID

from benchmark import HERE, variables
from queries import read
from reports_io import ROUNDS

# Exercise tied timestamps across full volumes and a one-record final part.
ROWS = 30_001
PART = 1_000


def fixture():
    return ("\n" + variables(dict(archive_days=ROUNDS, archive_rows=ROWS))
            + (HERE / "datasets/archive.sql").read_text())


def period(index):
    if not 1 <= index <= ROUNDS:
        raise ValueError("No archive during warmup or outside the measured rounds")
    day = date(2025, 8, index)
    return {"kind": "api", "deviceTimeZone": "UTC", "from": f"{day}T00:00:00", "to": f"{day}T23:59:59"}


def bounds(index):
    start = period(index)["from"]
    return start + "Z", str(date.fromisoformat(start[:10]) + timedelta(days=1)) + "T00:00:00Z"


def snapshot(pg, index):
    start, end = bounds(index)
    count, digest = read(pg, f"""
        SELECT count(*), encode(sha256(convert_to(string_agg(l::text, E'\\n' ORDER BY created_at,id),
                                                  'UTF8')), 'hex')
        FROM freesia.sys_api_log l
        WHERE created_at >= '{start}' AND created_at < '{end}' AND api_time < '2025-09-03'
    """).split("|")
    if int(count) != ROWS:
        raise RuntimeError("Unexpected maintenance row count")
    return digest


def verify_zip(data, digest, job, index, part, rows):
    if hashlib.sha256(data).hexdigest() != digest:
        raise RuntimeError("Archive object checksum mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        if (archive.namelist() != ["logs.jsonl", "manifest.json"]
                or sum(item.file_size for item in archive.infolist()) > 4 * 1024 * 1024):
            raise RuntimeError("Unexpected archive entries")
        logs = archive.read("logs.jsonl")
        manifest = json.loads(archive.read("manifest.json"))
    start, end = bounds(index)
    if manifest != dict(version=1, archiveId=str(job), kind="api", part=part, startInclusive=start,
                        endExclusive=end, records=len(rows), logsSha256=hashlib.sha256(logs).hexdigest()):
        raise RuntimeError("Archive manifest mismatch")
    lines = logs.splitlines()
    if not logs.endswith(b"\n") or len(lines) != len(rows):
        raise RuntimeError("Archive length mismatch")
    for line, row in zip(lines, rows):
        actual = json.loads(line)
        if any(actual.get(k) != v for k, v in row.items()):
            raise RuntimeError("Archive event mismatch")


def verify_volumes(pg, job, index, size):
    start, end = bounds(index)
    volumes = read(pg, f"""
        SELECT v.part,v.records,v.size_bytes,v.sha256,v.object_id,
               v.valid AND o.state='READY' AND o.purpose='ARCHIVE' AND o.size_bytes=v.size_bytes
                 AND r.config_id=a.config_id AND o.creator_id=a.actor_id AND v.creator_id=a.actor_id
        FROM freesia.sys_log_volume v JOIN freesia.sys_log_archive a ON a.id=v.archive_id
        LEFT JOIN freesia.sys_file_object o ON o.id=v.object_id
        LEFT JOIN freesia.sys_file_config_revision r ON r.id=o.revision_id
        WHERE v.archive_id='{job}' ORDER BY v.part
    """).splitlines()
    if len(volumes) != (ROWS + PART - 1) // PART:
        raise RuntimeError("Unexpected archive part count")
    # Match each coverage assignment to the original ordering, independently
    # of the JSONL and the job counters. A swapped ID is not a valid archive.
    events = read(pg, f"""
        SELECT c.object_id, json_build_object('id',l.id,'traceId',l.trace_id,
            'createTime',to_char(l.created_at,'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
            'apiTime',to_char(l.api_time,'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"'),
            'requestUri',l.request_uri,'requestMethod',l.request_method,'clientIp',host(l.client_ip),
            'httpStatus',l.http_status,'businessCode',l.business_code,'result',l.result,'costTimeMs',l.cost_time_ms)
        FROM freesia.sys_api_log l LEFT JOIN freesia.sys_log_coverage c ON c.kind='api' AND c.log_id=l.id
        WHERE l.created_at >= '{start}' AND l.created_at < '{end}' ORDER BY l.created_at,l.id
    """).splitlines()
    if len(events) != ROWS:
        raise RuntimeError("Missing or extra online records")
    total = 0
    for part, volume in enumerate(volumes, 1):
        number, count, length, digest, key, valid = volume.split("|")
        batch = events[(part-1)*PART:part*PART]
        if (valid != "t" or int(number) != part or int(count) != len(batch)
                or not all(line.startswith(key + "|") for line in batch)):
            raise RuntimeError("Invalid archive volume or coverage")
        content = read(pg, f"""
            SELECT encode(string_agg(content, ''::bytea ORDER BY chunk_no),'hex')
            FROM freesia.sys_file_content WHERE object_id='{UUID(key)}'
            HAVING min(chunk_no)=0 AND max(chunk_no)=count(*)-1
        """)
        data = bytes.fromhex(content)
        if len(data) != int(length):
            raise RuntimeError("Archive object size mismatch")
        verify_zip(data, digest, job, index, part, [json.loads(line.split("|", 1)[1]) for line in batch])
        total += len(data)
    if total != size:
        raise RuntimeError("Archive job size mismatch")
    return len(volumes)


def totals(pg, rounds):
    counts = read(pg, """
        SELECT (SELECT count(*) FROM freesia.sys_log_archive),
               (SELECT count(*) FROM freesia.sys_log_coverage),
               (SELECT count(*) FROM freesia.sys_log_volume),
               (SELECT count(*) FROM freesia.sys_file_object WHERE purpose='ARCHIVE'),
               (SELECT count(*) FROM freesia.sys_operation_log
                WHERE target_type='LOG_ARCHIVE' AND result=1)
    """)
    parts = rounds * ((ROWS + PART - 1) // PART)
    if list(map(int, counts.split("|"))) != [rounds, rounds * ROWS, parts, parts, rounds * 2]:
        raise RuntimeError("Unexpected archive side effects")


def verify_job(pg, job, trace, index, markers):
    """Compare database timestamps, not client time or time spent in the queue."""
    start, end = bounds(index)
    info = read(pg, f"""
        SELECT a.size_bytes, extract(epoch FROM a.started_at-a.created_at)*1000,
               extract(epoch FROM a.finished_at-a.started_at)*1000
        FROM freesia.sys_log_archive a JOIN freesia.sys_account u ON u.id=a.actor_id
        JOIN freesia.sys_file_config f ON f.id=a.config_id
        WHERE a.id='{job}' AND a.state='DONE' AND a.failure IS NULL AND a.retry_count=0
          AND a.kind='api' AND a.start_at='{start}' AND a.end_at='{end}'
          AND a.expected={ROWS} AND a.processed={ROWS} AND f.storage=1 AND f.enabled
          AND a.created_at<=a.started_at AND a.started_at<a.finished_at
          AND u.username='fixture-archiver' AND a.username=u.username AND a.creator_id=u.id
    """)
    if not info:
        raise RuntimeError("Archive failed, incomplete or inconsistent")
    size, wait, elapsed = info.split("|")
    audits = read(pg, f"""
        SELECT l.action, l.trace_id,
               l.result=1 AND l.outcome_code='OK' AND l.correlation_id IS NOT NULL
               AND l.operation_context=jsonb_build_object(
                   'logKind','API','mode','MANUAL','startAt','{start}','endAt','{end}',
                   'storageName',a.config_name,'expectedRecords',a.expected,
                   'processedRecords',CASE WHEN l.actor_id IS NULL THEN a.processed ELSE 0 END)
               AND CASE WHEN l.actor_id IS NULL THEN l.creator_id IS NULL AND l.creator_name='System'
                        AND l.username IS NULL AND l.action='system:log:api:archive-complete'
                   ELSE l.actor_id=a.actor_id AND l.username=a.username AND l.creator_id=a.actor_id
                        AND l.action='system:log:api:archive' AND l.user_agent='Archive/{index}' END
        FROM freesia.sys_operation_log l JOIN freesia.sys_log_archive a ON a.id::text=l.target_id
        WHERE a.id='{job}' AND l.target_type='LOG_ARCHIVE' ORDER BY l.action
    """)
    if audits.splitlines() != [f"system:log:api:archive|{trace}|t", "system:log:api:archive-complete||t"]:
        raise RuntimeError("Archive audit mismatch")
    # Exact per-stream counts and identities are checked separately by the mixed runner.
    tags = ",".join(f"'Trial/{int(value)}'" for value in markers.values())
    overlap = read(pg, f"""
        SELECT count(*) FILTER (WHERE l.action='system:log:api:query' AND l.username='fixture-reader'),
               count(*) FILTER (WHERE l.action='system:mail-group:create' AND l.username='fixture-writer')
        FROM freesia.sys_log_archive a JOIN freesia.sys_operation_log l
          ON l.created_at>=a.started_at AND l.created_at<a.finished_at
        WHERE a.id='{job}' AND l.user_agent IN ({tags}) AND l.result=1
    """)
    reads, writes = map(int, overlap.split("|"))
    parts = verify_volumes(pg, job, index, int(size))
    return dict(processed=ROWS, verified_parts=parts, bytes=int(size), queue_ms=float(wait),
                running_ms=float(elapsed), overlapping_reads=reads, overlapping_writes=writes, audited=2)


def require_overlap(evidence):
    if not evidence["overlapping_reads"] or not evidence["overlapping_writes"]:
        raise RuntimeError("No verified read/write overlap with the running archive")


def reconcile(pg, index, markers, line):
    label, key, trace = line.split()
    job = UUID(key)
    if (label != "archive" or job.version != 7 or str(job) != key
            or not re.fullmatch("[0-9a-f]{32}", trace)):
        raise ValueError("Invalid archive receipt")
    deadline = time.monotonic() + 30
    while read(pg, f"SELECT state FROM freesia.sys_log_archive WHERE id='{job}'") in ("QUEUED", "RUNNING"):
        if time.monotonic() >= deadline:
            raise RuntimeError("Archive did not finish within the drain deadline")
        time.sleep(.25)
    return verify_job(pg, job, trace, index, markers)
