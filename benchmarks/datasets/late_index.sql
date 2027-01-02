-- Disposable fixture only. Existing rows are eligible for aggregation.
ALTER TABLE freesia.sys_api_log ADD COLUMN accepted_from timestamptz NOT NULL DEFAULT '-infinity';
CREATE INDEX late_events ON freesia.sys_api_log(api_time) WHERE api_time < accepted_from;

CREATE TYPE freesia.day_group AS (
    result integer, http_status integer, business_code integer, request_uri text, n bigint
);
CREATE TABLE freesia.daily_counts (
    starts timestamptz PRIMARY KEY,
    ends timestamptz NOT NULL CHECK (ends > starts),
    n bigint NOT NULL CHECK (n > 0),
    groups freesia.day_group[] NOT NULL
);
CREATE TABLE freesia.fence (boundary timestamptz NOT NULL);
INSERT INTO freesia.fence VALUES ('-infinity');
CREATE TABLE freesia.invalid_days (starts timestamptz NOT NULL);

-- Old rows predate the NOT VALID check. Make edits deltas even when the
-- editing transaction predates a fence advance. Invalidate the original day.
CREATE FUNCTION freesia.reclassify() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.accepted_from := 'infinity';
    RETURN NEW;
END $$;
CREATE TRIGGER reclassify BEFORE UPDATE ON freesia.sys_api_log
FOR EACH ROW EXECUTE FUNCTION freesia.reclassify();

CREATE FUNCTION freesia.invalidate_days() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO freesia.invalid_days
    SELECT DISTINCT date_trunc('day',api_time,'UTC') FROM previous WHERE api_time >= accepted_from;
    RETURN NULL;
END $$;
CREATE TRIGGER removed AFTER DELETE ON freesia.sys_api_log
REFERENCING OLD TABLE AS previous FOR EACH STATEMENT EXECUTE FUNCTION freesia.invalidate_days();
CREATE TRIGGER edited AFTER UPDATE ON freesia.sys_api_log
REFERENCING OLD TABLE AS previous FOR EACH STATEMENT EXECUTE FUNCTION freesia.invalidate_days();

CREATE FUNCTION freesia.clear_days() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    TRUNCATE freesia.daily_counts, freesia.invalid_days;
    RETURN NULL;
END $$;
CREATE TRIGGER reset BEFORE TRUNCATE ON freesia.sys_api_log
FOR EACH STATEMENT EXECUTE FUNCTION freesia.clear_days();
