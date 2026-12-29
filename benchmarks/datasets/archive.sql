-- Appended to the guarded HTTP fixture in the same session, after verifying
-- the primary scale. Both comparison arms get exactly the same older rows.
INSERT INTO freesia.sys_api_log(id, trace_id, client_ip, request_method, request_uri,
    http_status, business_code, result, cost_time_ms, api_time, created_at)
SELECT pg_temp.fixture_id(t, n), md5('maintenance:' || day_no || ':' || n), '192.0.2.10',
       'GET', '/api/brand', 200, 200, 1, 2, t - interval '2 milliseconds', t
FROM generate_series(0, :archive_days - 1) day_no
CROSS JOIN generate_series(1, :archive_rows) n
CROSS JOIN LATERAL (
    SELECT timestamptz '2025-08-01 00:00Z' + day_no * interval '1 day'
           + ((n-1)/3) * interval '1 second' AS t
) times;
ANALYZE freesia.sys_api_log;
