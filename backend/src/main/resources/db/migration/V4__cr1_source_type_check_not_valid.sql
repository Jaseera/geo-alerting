-- CR-1 step 4a (CONTRACT). Only after the backfill has finished (docs/CR-1.md).
-- NOT VALID: no scan; ACCESS EXCLUSIVE for milliseconds. New rows are checked from now on.
SET LOCAL lock_timeout = '3s';
ALTER TABLE report ADD CONSTRAINT report_source_type_nn CHECK (source_type IS NOT NULL) NOT VALID;
