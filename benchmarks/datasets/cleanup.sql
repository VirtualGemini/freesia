-- Both arms get the same tied creation times. The last two rows remain
-- online even after the third round. Their event times precede the cutoff.
INSERT INTO freesia.sys_api_log(id, trace_id, client_ip, request_method, request_uri,
    http_status, business_code, result, cost_time_ms, api_time, created_at)
SELECT pg_temp.fixture_id(t, n), md5('cleanup:' || n), '192.0.2.10',
       'GET', '/api/brand', 200, 200, 1, 2, t - interval '2 milliseconds', t
FROM generate_series(0, :cleanup_days * :cleanup_rows + 1) n
CROSS JOIN LATERAL (
    SELECT n % :cleanup_rows AS pos,
           timestamptz '2025-08-01 03:00Z' + (n / :cleanup_rows) * interval '1 day' AS start_at
) cohort
CROSS JOIN LATERAL (
    SELECT start_at + CASE
        WHEN pos < 2 THEN pos * interval '1 microsecond'
        WHEN pos = :cleanup_rows - 1 THEN interval '1 day' - interval '1 microsecond'
        ELSE (1 + (pos-2)/3) * interval '1 second' END AS t
) times;
ANALYZE freesia.sys_api_log;
