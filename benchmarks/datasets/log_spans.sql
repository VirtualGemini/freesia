-- Disposable fixture only. A complete UTC day or its published prefix.
CREATE TYPE freesia.span_group AS (
    result integer, http_status integer, business_code integer, request_uri text, n bigint
);
CREATE TABLE freesia.log_spans (
    starts timestamptz PRIMARY KEY,
    ends timestamptz NOT NULL CHECK (ends > starts),
    n bigint NOT NULL CHECK (n > 0),
    groups freesia.span_group[] NOT NULL
);
CREATE TABLE freesia.span_guard (boundary timestamptz NOT NULL);
INSERT INTO freesia.span_guard VALUES ('-infinity');

-- A receipt works even when the writer's snapshot predates the summary.
-- Updating a "valid" flag instead could silently touch zero rows.
CREATE TABLE freesia.changed_days (starts timestamptz NOT NULL);
CREATE FUNCTION freesia.mark_day() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO freesia.changed_days VALUES (date_trunc('day', NEW.api_time, 'UTC'));
    RETURN NULL;
END $$;

-- Cleanup can delete thousands of rows. Record each affected day once per statement.
CREATE FUNCTION freesia.mark_changes() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO freesia.changed_days SELECT DISTINCT date_trunc('day',api_time,'UTC') FROM previous;
    IF TG_OP = 'UPDATE' THEN
        INSERT INTO freesia.changed_days SELECT DISTINCT date_trunc('day',api_time,'UTC') FROM updated;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER edited AFTER UPDATE ON freesia.sys_api_log
REFERENCING OLD TABLE AS previous NEW TABLE AS updated
FOR EACH STATEMENT EXECUTE FUNCTION freesia.mark_changes();
CREATE TRIGGER removed AFTER DELETE ON freesia.sys_api_log
REFERENCING OLD TABLE AS previous FOR EACH STATEMENT EXECUTE FUNCTION freesia.mark_changes();

CREATE FUNCTION freesia.reset_spans() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM freesia.log_spans;
    DELETE FROM freesia.changed_days;
    RETURN NULL;
END $$;
CREATE TRIGGER reset BEFORE TRUNCATE ON freesia.sys_api_log
FOR EACH STATEMENT EXECUTE FUNCTION freesia.reset_spans();
