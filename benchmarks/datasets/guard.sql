-- Run before the unmodified product migration, never against an existing schema.
DO $$
BEGIN
    IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
       OR inet_server_addr() IS NOT NULL OR current_setting('listen_addresses') <> ''
       OR to_regnamespace('freesia') IS NOT NULL THEN
        RAISE EXCEPTION 'Expected an empty, socket-only Freesia benchmark database';
    END IF;
END $$;
