-- The runner supplies scale, batch size and a fixed seed. All timestamps are UTC.
SET search_path = freesia, public;
SET timezone = 'UTC';
SELECT pg_current_wal_insert_lsn() AS wal_start \gset

-- Time-ordered synthetic UUIDv7 keys. Preserve the production index shape while
-- making ties and cursor positions reproducible across independent clusters.
CREATE FUNCTION pg_temp.fixture_id(at_time timestamptz, n bigint) RETURNS uuid
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT (lpad(to_hex(floor(extract(epoch FROM at_time) * 1000)::bigint), 12, '0')
            || '70008000' || lpad(to_hex(n), 12, '0'))::uuid
$$;

-- The final fifth of events falls in the last day. Groups of three deliberately
-- straddle 20-row page boundaries. The historical window excludes live requests.
CREATE FUNCTION pg_temp.event_time(n bigint, total bigint) RETURNS timestamptz
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT CASE WHEN n <= total * 4 / 5 THEN
        timestamptz '2025-09-03 00:00Z' + interval '119 days' * (((n-1)/3)*3.0 / (total*4/5))::float8
    ELSE
        timestamptz '2026-01-01 00:00Z' - interval '1 day' * ((((total-n)/3)*3.0 + 1) / (total/5))::float8
    END
$$;

INSERT INTO sys_organization(id, parent_id, code, name, created_at, updated_at)
SELECT pg_temp.fixture_id('2025-09-01', i), root.id, 'BENCH_' || i, 'Unit ' || i,
       '2025-09-01', '2025-09-01'
FROM generate_series(1, 20) i CROSS JOIN sys_organization root WHERE root.is_root;

-- Disabled fixture identities, not login credentials.
INSERT INTO sys_account(id, username, organization_id, enabled, password_hash, created_at, updated_at)
SELECT pg_temp.fixture_id('2025-09-02', i), 'bench_' || i,
       pg_temp.fixture_id('2025-09-01', 1 + (i-1)%20), false, '$argon2id$disabled',
       '2025-09-02', '2025-09-02'
FROM generate_series(1, :accounts) i;

INSERT INTO sys_profile(account_id, email)
SELECT id, username || '@example.invalid' FROM sys_account;

-- One transaction per batch. Keep production indexes, WAL and constraints on.
CREATE PROCEDURE pg_temp.load_access(first_row bigint, last_row bigint, total bigint, users int, seed int)
LANGUAGE sql AS $$
    INSERT INTO sys_api_log(id, account_id, username, organization_id, session_id, trace_id,
        creator_id, creator_name, client_ip, request_method, request_uri, user_agent,
        http_status, business_code, result, cost_time_ms, request_size, response_size,
        api_time, created_at)
    SELECT pg_temp.fixture_id(t, n), a.id, a.username, a.organization_id,
           CASE WHEN a.id IS NOT NULL THEN 'fixture-' || a.username || '-' || (n/10000) END,
           md5('freesia-v1:' || n), a.id, coalesce(a.username, 'System'),
           inet '192.0.2.1' + (n%250), 'GET',
           CASE WHEN a.id IS NULL THEN '/api/brand'
                WHEN n%3 = 0 THEN '/api/role/list' ELSE '/api/account/list' END,
           'Freesia fixture/' || repeat('x', (n%181)::int),
           status, status, (status = 200)::int, n%301, n%1000, 256+n%32768,
           t, t + interval '1 millisecond' * (n%301)
    FROM (
        SELECT n, pg_temp.event_time(n, total) AS t,
               CASE WHEN n%20 = 0 THEN NULL
                    WHEN n%5 = 1 THEN 1
                    ELSE 2 + (n*7919 + seed)%(users-1) END AS actor,
               CASE WHEN (n-1)%1000 = ((n-1)/1000 * 17 + seed)%1000 THEN 500 ELSE 200 END AS status
        FROM generate_series(first_row, last_row) n
    ) event
    LEFT JOIN sys_account a ON a.id = pg_temp.fixture_id('2025-09-02', actor)
$$;

SELECT format('CALL pg_temp.load_access(%s, %s, %s, %s, %s)',
              i, least(i+:batch-1, :rows), :rows, :accounts, :seed)
FROM generate_series(1, :rows, :batch) i
\gexec

VACUUM (ANALYZE) sys_api_log;
