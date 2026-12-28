-- Build one index at a time to bound scratch space. controls.sql runs ANALYZE afterwards.
SELECT ddl FROM expected_api_indexes ORDER BY name
\gexec
SELECT format('COMMENT ON INDEX freesia.%I IS %L', name, description)
FROM expected_api_indexes WHERE description IS NOT NULL
\gexec

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM expected_api_indexes)
       OR EXISTS (TABLE expected_api_indexes EXCEPT TABLE live_api_indexes)
       OR EXISTS (TABLE live_api_indexes EXCEPT TABLE expected_api_indexes) THEN
        RAISE EXCEPTION 'Restored API log indexes differ from V1';
    END IF;
END $$;
