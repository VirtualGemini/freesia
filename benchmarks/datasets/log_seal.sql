-- Disposable prototype, not a migration. Preserve the UUID primary key,
-- defaults, checks and secondary indexes on every leaf.
DO $$
BEGIN
    IF current_database() <> 'freesia_benchmark' OR current_user <> 'freesia_benchmark'
       OR inet_server_addr() IS NOT NULL OR current_setting('listen_addresses') <> '' THEN
        RAISE EXCEPTION 'Requires the socket-only benchmark cluster';
    END IF;
END $$;

CREATE TABLE freesia.seal_log (LIKE freesia.sys_api_log INCLUDING ALL) PARTITION BY RANGE (id);
CREATE TABLE freesia.seal_state (
    leaf regclass PRIMARY KEY,
    valid boolean NOT NULL DEFAULT false
);
CREATE TABLE freesia.seal_groups (
    leaf regclass NOT NULL REFERENCES freesia.seal_state,
    day timestamptz NOT NULL,
    result integer NOT NULL,
    http_status integer NOT NULL,
    business_code integer,
    request_uri text NOT NULL,
    n bigint NOT NULL,
    times timestamptz[] NOT NULL,
    ids uuid[] NOT NULL
);

-- Only historical leaves pay for invalidation. Update a permanent row rather
-- than replacing it: a stale repeatable-read writer must conflict with reseal.
CREATE FUNCTION freesia.invalidate_leaf() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT valid FROM freesia.seal_state WHERE leaf=TG_RELID FOR UPDATE) THEN
        UPDATE freesia.seal_state SET valid=false WHERE leaf=TG_RELID;
        DELETE FROM freesia.seal_groups WHERE leaf=TG_RELID;
    END IF;
    RETURN NULL;
END $$;
