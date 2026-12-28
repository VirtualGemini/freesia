-- Never accept an existing application database, even with matching table names.
DO $$
BEGIN
    IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
       OR inet_server_addr() IS NOT NULL
       OR current_setting('freesia.fixture', true) IS DISTINCT FROM 'http'
       OR now() < timestamptz '2026-01-01 00:00Z'
       OR NOT EXISTS (SELECT FROM public.flyway_schema_history WHERE version='1' AND success)
       OR (SELECT count(*) FROM freesia.sys_account) <> 1
       OR NOT EXISTS (SELECT FROM freesia.sys_bootstrap b JOIN freesia.sys_account a ON a.id=b.account_id
                      WHERE b.completed_at IS NOT NULL AND a.enabled AND a.username='fixture-owner')
       OR EXISTS (SELECT FROM freesia.sys_api_log)
       OR EXISTS (SELECT FROM freesia.sys_login_log)
       OR EXISTS (SELECT FROM freesia.sys_operation_log) THEN
        RAISE EXCEPTION 'Expected a newly bootstrapped HTTP fixture';
    END IF;
END $$;

-- Keep historical rows across the scheduled cleanup. Audit writes stay enabled.
UPDATE freesia.sys_log_policy SET cleanup_days=365000;
SET search_path = freesia, public;
-- The shared generator inserts disabled identities and profiles for all of them.
-- A session-local, updatable view excludes the sole bootstrap identity from both
-- profile creation and the 20-organization control, without changing offline SQL.
CREATE TEMP VIEW sys_account AS SELECT * FROM freesia.sys_account WHERE NOT enabled WITH CHECK OPTION;
