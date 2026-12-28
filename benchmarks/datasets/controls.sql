-- Secondary fixtures are comparisons, never part of the API log scale.
SET search_path = freesia, public;
CREATE TEMP TABLE samples AS
SELECT n, pg_temp.event_time(n, :controls) AS t, a.id AS account, a.username, a.organization_id
FROM generate_series(1, :controls) n
JOIN sys_account a ON a.id = pg_temp.fixture_id('2025-09-02', 1 + (n-1)%:accounts);

INSERT INTO sys_login_log(id, account_id, username, organization_id, event_type, result,
                          outcome_code, client_ip, event_time, created_at)
SELECT pg_temp.fixture_id(t, n), account, username, organization_id, 'LOGIN',
       (n%20 <> 0)::int, CASE WHEN n%20 = 0 THEN '10001' ELSE '200' END, '192.0.2.1', t, t
FROM samples;

INSERT INTO sys_operation_log(id, actor_id, username, organization_id, action, result,
                              outcome_code, occurred_at, created_at, creator_id, creator_name)
SELECT pg_temp.fixture_id(t, n), account, username, organization_id, 'system:role:query',
       1, '200', t, t, account, username
FROM samples;

-- Only metadata; never connect to a storage provider.
INSERT INTO sys_file_object(id, revision_id, purpose, state, size_bytes, content_type, updated_at)
SELECT pg_temp.fixture_id(t, n), r.id, 'FILE', 'READY', n*128, 'image/png', t
FROM samples CROSS JOIN sys_file_config_revision r
JOIN sys_file_config c ON c.id = r.config_id AND c.revision = r.revision WHERE c.is_default;

INSERT INTO sys_file(id, object_id, name, uploader_id, organization_id, uploaded_at)
SELECT pg_temp.fixture_id(t, n), pg_temp.fixture_id(t, n), 'fixture-' || n || '.png',
       account, organization_id, t FROM samples;

-- Every tenth message has a second recipient, every twentieth a retry.
INSERT INTO mail_message(id, purpose, language, created_at, finished_at, result, acceptance, attempt_count)
SELECT pg_temp.fixture_id(t, n), 'LOGIN_CODE', CASE WHEN n%3 = 0 THEN 'en' ELSE 'zh' END,
       t, t + interval '1 second', 'SMTP_ACCEPTED', 'ACCEPTED', 1 + (n%20 = 0)::int
FROM samples;

INSERT INTO mail_target(id, message_id, display_code, role, masked_address, result)
SELECT pg_temp.fixture_id(t, n*2+k), pg_temp.fixture_id(t, n), repeat((k+2)::text, 16),
       CASE k WHEN 0 THEN 'TO' ELSE 'CC' END, 'a*****b@example.invalid', 'SMTP_ACCEPTED'
FROM samples CROSS JOIN LATERAL generate_series(0, (n%10 = 0)::int) k;

INSERT INTO mail_attempt(id, message_id, account_id, account_name, started_at, finished_at,
                         result, execution_owner)
SELECT pg_temp.fixture_id(t, n*2+k), pg_temp.fixture_id(t, n),
       pg_temp.fixture_id('2025-09-01', 100 + n%7), 'sender-' || n%7,
       t + k * interval '500 milliseconds', t + (k+1) * interval '500 milliseconds',
       CASE k WHEN 0 THEN 'NOT_ACCEPTED_TEMPORARY' ELSE 'SMTP_ACCEPTED' END, 'fixture'
FROM samples CROSS JOIN LATERAL generate_series(1 - (n%20 = 0)::int, 1) k;

INSERT INTO mail_attempt_target(attempt_id, target_id, result)
SELECT a.id, t.id, a.result FROM mail_attempt a JOIN mail_target t USING (message_id);

ANALYZE;
