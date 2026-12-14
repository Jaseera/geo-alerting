-- CR-1 step 4c. PostgreSQL 12+ uses the validated CHECK to prove there are no NULLs, so SET NOT NULL
-- does not scan: ACCESS EXCLUSIVE for milliseconds. The CHECK is then redundant and dropped.
SET LOCAL lock_timeout = '3s';
ALTER TABLE report ALTER COLUMN source_type SET NOT NULL;
ALTER TABLE report DROP CONSTRAINT report_source_type_nn;
