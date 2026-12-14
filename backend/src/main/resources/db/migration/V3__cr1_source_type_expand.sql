-- CR-1 step 1 (EXPAND). Safe while v1.0.0 runs. Metadata-only changes: no table rewrite, no scan.
-- Locks: ACCESS EXCLUSIVE on report for milliseconds (ADD COLUMN without default) and
-- SHARE ROW EXCLUSIVE for CREATE TRIGGER. lock_timeout makes the step fail fast (and be retried)
-- instead of queueing behind a long transaction and blocking all writers behind it.
SET LOCAL lock_timeout = '3s';

CREATE FUNCTION report_source_type(src text) RETURNS varchar(16)
    LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT CASE
        WHEN src LIKE 'SAT%' THEN 'SATELLITE'
        WHEN src LIKE 'GND%' THEN 'GROUND'
        WHEN src LIKE 'MOB%' THEN 'MOBILE'
        ELSE 'UNKNOWN' END
$$;

ALTER TABLE report ADD COLUMN source_type varchar(16);

-- Rows written by v1.0.0 instances (which do not know the column) get it filled in by the
-- database, so from this moment no NEW row is ever NULL, whichever version wrote it.
CREATE FUNCTION report_fill_source_type() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.source_type IS NULL THEN
        NEW.source_type := report_source_type(NEW.source);
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER report_fill_source_type BEFORE INSERT ON report
    FOR EACH ROW EXECUTE FUNCTION report_fill_source_type();

-- Progress of the backfill job (resumable).
CREATE TABLE backfill_progress (
    job        varchar(64) NOT NULL,
    last_key   varchar(64) NOT NULL,
    rows_done  bigint      NOT NULL DEFAULT 0,
    finished   boolean     NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT backfill_progress_pk PRIMARY KEY (job)
);
