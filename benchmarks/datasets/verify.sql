SET search_path = freesia, public;
SET timezone = 'UTC';

-- One full pass for counts. Check the 20-row seek boundary separately:
-- the twentieth and twenty-first events have identical timestamps.
WITH stats AS (
    SELECT count(*) AS rows,
           count(*) FILTER (WHERE account_id IS NULL) AS anonymous,
           count(*) FILTER (WHERE username = 'bench_1') AS hot,
           count(*) FILTER (WHERE result = 0) AS failed,
           bool_and(result = (http_status = 200)::int
                    AND business_code IS NOT DISTINCT FROM http_status) AS consistent,
           count(*) FILTER (WHERE api_time >= '2025-12-31') AS recent,
           min(api_time) AS earliest, max(api_time) AS latest,
           round(avg(pg_column_size(l))) AS row_bytes
    FROM sys_api_log l
), boundary AS (
    SELECT api_time, id FROM sys_api_log ORDER BY api_time DESC, id DESC OFFSET 19 LIMIT 1
), seek_page AS (
    SELECT id, api_time FROM sys_api_log
    WHERE (api_time, id) < (SELECT api_time, id FROM boundary)
    ORDER BY api_time DESC, id DESC LIMIT 20
), offset_page AS (
    SELECT id, api_time FROM sys_api_log ORDER BY api_time DESC, id DESC LIMIT 20 OFFSET 20
)
SELECT json_build_object(
    'api', row_to_json(stats),
    'page_sha256', (SELECT encode(sha256(convert_to(string_agg(id::text, ',' ORDER BY api_time DESC, id DESC),
                                                   'UTF8')), 'hex') FROM seek_page),
    'api_table_bytes', pg_table_size('sys_api_log'),
    'api_index_bytes', pg_indexes_size('sys_api_log'),
    'wal_generated_bytes', pg_wal_lsn_diff(pg_current_wal_insert_lsn(), :'wal_start'),
    'database_bytes', pg_database_size(current_database()),
    'postgres', version(),
    'checks', json_build_object(
        'row_count', rows = :rows,
        'window', earliest = '2025-09-03' AND latest < '2026-01-01' AND recent = :rows/5,
        'hot_account', hot = :rows/5,
        'anonymous', anonymous = :rows/20,
        'rare_failures', failed = :rows/1000 AND consistent,
        'timestamp_tie', (SELECT max(api_time) FROM seek_page) = (SELECT api_time FROM boundary),
        'seek_page', (SELECT array_agg(id ORDER BY api_time DESC, id DESC) FROM seek_page)
                   = (SELECT array_agg(id ORDER BY api_time DESC, id DESC) FROM offset_page),
        'accounts', (SELECT count(*) FROM sys_account JOIN sys_profile ON id = account_id
                     WHERE NOT enabled) = :accounts,
        'organizations', (SELECT count(DISTINCT organization_id) FROM sys_account) = 20,
        'login', (SELECT count(*) FROM sys_login_log) = :controls,
        'operation', (SELECT count(*) FROM sys_operation_log) = :controls,
        'files', (SELECT count(*) FROM sys_file) = :controls,
        'messages', (SELECT count(*) FROM mail_message) = :controls,
        'recipients', (SELECT count(*) FROM mail_target) = :controls + :controls/10,
        'retries', (SELECT count(*) FROM mail_attempt) = :controls + :controls/20,
        'delivery', (SELECT count(*) FROM mail_attempt_target) = :controls + :controls/5
    )
) FROM stats;
