-- Only with every instance back on 1.0.0. Metadata-only, milliseconds.
SET lock_timeout = '3s';
DROP TRIGGER IF EXISTS report_fill_source_type ON report;
DROP FUNCTION IF EXISTS report_fill_source_type();
ALTER TABLE report DROP CONSTRAINT IF EXISTS report_source_type_nn;
ALTER TABLE report DROP COLUMN IF EXISTS source_type;
DROP FUNCTION IF EXISTS report_source_type(text);
DROP TABLE IF EXISTS backfill_progress;
DELETE FROM flyway_schema_history WHERE version IN ('3','4','5','6');
