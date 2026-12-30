-- Only on the verified, offline 10k/100k fixture. Rank 1 is the oldest.
DO $$
BEGIN
    IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
       OR inet_server_addr() IS NOT NULL OR current_setting('listen_addresses') <> ''
       OR (SELECT count(*) FROM freesia.sys_api_log) NOT IN (10000, 100000) THEN
        RAISE EXCEPTION 'Expected a small, socket-only Freesia benchmark fixture';
    END IF;
END $$;

-- Overlap fixed terms so both plans see the same rows. The 21st match leaves
-- 1 or 2 older rows for old21/old22, exactly 21 for capped and 23 for beyond.
WITH oldest AS (
    SELECT id, row_number() OVER (ORDER BY api_time,id) AS pos
    FROM freesia.sys_api_log ORDER BY api_time,id LIMIT 50
)
UPDATE freesia.sys_api_log a SET request_uri='/api/'
    || CASE WHEN pos=1 THEN 'split' ELSE '' END
    || CASE WHEN pos BETWEEN 2 AND 21 THEN '/old20' ELSE '' END
    || CASE WHEN pos BETWEEN 2 AND 22 THEN '/old21' ELSE '' END
    || CASE WHEN pos BETWEEN 2 AND 23 THEN '/old22' ELSE '' END
    || CASE WHEN pos BETWEEN 2 AND 42 THEN '/capped' ELSE '' END
    || CASE WHEN pos=1 OR pos BETWEEN 24 AND 44 THEN '/beyond' ELSE '' END
    || CASE WHEN pos IN (3,5,7) THEN '/中文%_O''Neil' ELSE '' END
FROM oldest o WHERE o.id=a.id;

UPDATE freesia.sys_api_log SET request_uri='/api/split'
WHERE id=(SELECT id FROM freesia.sys_api_log ORDER BY api_time DESC,id DESC LIMIT 1);
VACUUM (ANALYZE) freesia.sys_api_log;
