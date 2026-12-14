-- CR-1 step 4b. Scans the table but holds only SHARE UPDATE EXCLUSIVE: reads and writes continue.
-- Fails (and changes nothing) if any NULL is left: that is the verification of the backfill.
ALTER TABLE report VALIDATE CONSTRAINT report_source_type_nn;
