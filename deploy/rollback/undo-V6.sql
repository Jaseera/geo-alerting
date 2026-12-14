SET lock_timeout = '3s';
ALTER TABLE report ALTER COLUMN source_type DROP NOT NULL;
DELETE FROM flyway_schema_history WHERE version IN ('4','5','6');
