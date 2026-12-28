-- Only the empty, isolated V1 fixture may use this read-benchmark setup.
-- Keep the primary key, constraints, WAL and indexes on other tables live.
SET search_path = freesia, public;
DO $$
BEGIN
    IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
       OR inet_server_addr() IS NOT NULL OR current_setting('listen_addresses') <> ''
       OR EXISTS (SELECT FROM freesia.sys_api_log) THEN
        RAISE EXCEPTION 'Expected an empty, socket-only Freesia benchmark table';
    END IF;
END $$;

CREATE TEMP VIEW live_api_indexes AS
SELECT c.relname AS name, pg_get_indexdef(i.indexrelid) AS ddl,
       obj_description(i.indexrelid, 'pg_class') AS description
FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
WHERE i.indrelid = 'freesia.sys_api_log'::regclass
  AND NOT i.indisunique AND NOT i.indisprimary AND NOT i.indisexclusion
  AND NOT i.indisreplident AND NOT i.indisclustered
  AND i.indisvalid AND i.indisready AND i.indislive;

CREATE TEMP TABLE expected_api_indexes AS TABLE live_api_indexes;
SELECT format('DROP INDEX freesia.%I', name) FROM expected_api_indexes ORDER BY name
\gexec
