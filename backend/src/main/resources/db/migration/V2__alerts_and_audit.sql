-- V2: alerts and their audit trail.
--   R3  at most one OPEN/CLAIMED alert per (asset, zone): partial unique index.
--   R4  one owner column; CHECKs tie owner to status. Commands lock the row (SELECT ... FOR UPDATE).
--   R5  the audit row is written by a trigger on alert, so it is in the same transaction as the
--       state change by construction and no code path can change state without it.
--       alert_audit is append-only: UPDATE and DELETE are refused by a trigger.

CREATE TABLE alert (
    alert_id            bigint GENERATED ALWAYS AS IDENTITY,
    asset_id            varchar(32)  NOT NULL,
    zone_id             varchar(32)  NOT NULL,
    status              varchar(16)  NOT NULL,
    opened_at           timestamptz  NOT NULL DEFAULT clock_timestamp(),
    trigger_report_id   varchar(64)  NOT NULL,
    trigger_observed_at timestamptz  NOT NULL,
    claimed_by          varchar(64),
    claimed_at          timestamptz,
    resolved_by         varchar(64),
    resolved_at         timestamptz,
    resolution_note     varchar(500),
    last_actor          varchar(64)  NOT NULL,   -- who made the latest change; read by the audit trigger
    version             integer      NOT NULL DEFAULT 1,
    updated_at          timestamptz  NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT alert_pk PRIMARY KEY (alert_id),
    CONSTRAINT alert_status_ck CHECK (status IN ('OPEN', 'CLAIMED', 'RESOLVED')),
    CONSTRAINT alert_open_has_no_owner_ck CHECK (status <> 'OPEN' OR claimed_by IS NULL),
    CONSTRAINT alert_claimed_has_owner_ck CHECK (status <> 'CLAIMED' OR claimed_by IS NOT NULL),
    CONSTRAINT alert_resolved_ck CHECK (status <> 'RESOLVED'
        OR (resolved_by IS NOT NULL AND resolved_at IS NOT NULL
            AND resolution_note IS NOT NULL AND length(resolution_note) BETWEEN 1 AND 500))
);

CREATE UNIQUE INDEX alert_one_active_uq ON alert (asset_id, zone_id) WHERE status IN ('OPEN', 'CLAIMED');
CREATE INDEX alert_status_idx  ON alert (status, alert_id);
CREATE INDEX alert_asset_idx   ON alert (asset_id, alert_id);
CREATE INDEX alert_zone_idx    ON alert (zone_id, alert_id);
CREATE INDEX alert_updated_idx ON alert (updated_at);

CREATE TABLE alert_audit (
    audit_id    bigint GENERATED ALWAYS AS IDENTITY,
    alert_id    bigint      NOT NULL REFERENCES alert (alert_id),
    at          timestamptz NOT NULL DEFAULT clock_timestamp(),
    actor       varchar(64) NOT NULL,
    action      varchar(16) NOT NULL CHECK (action IN ('OPENED', 'CLAIMED', 'RELEASED', 'RESOLVED')),
    from_status varchar(16),
    to_status   varchar(16) NOT NULL,
    CONSTRAINT alert_audit_pk PRIMARY KEY (audit_id)
);
CREATE INDEX alert_audit_alert_idx ON alert_audit (alert_id, audit_id);

CREATE FUNCTION alert_write_audit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    v_action varchar(16);
BEGIN
    IF TG_OP = 'INSERT' THEN
        INSERT INTO alert_audit (alert_id, actor, action, from_status, to_status)
        VALUES (NEW.alert_id, NEW.last_actor, 'OPENED', NULL, NEW.status);
        RETURN NEW;
    END IF;

    IF NEW.status = OLD.status THEN
        RETURN NEW;                          -- not a state change: no audit entry
    END IF;

    v_action := CASE
        WHEN OLD.status = 'OPEN'    AND NEW.status = 'CLAIMED'  THEN 'CLAIMED'
        WHEN OLD.status = 'CLAIMED' AND NEW.status = 'OPEN'     THEN 'RELEASED'
        WHEN OLD.status = 'CLAIMED' AND NEW.status = 'RESOLVED' THEN 'RESOLVED'
    END;
    IF v_action IS NULL THEN
        RAISE EXCEPTION 'illegal alert transition % -> %', OLD.status, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;

    INSERT INTO alert_audit (alert_id, actor, action, from_status, to_status)
    VALUES (NEW.alert_id, NEW.last_actor, v_action, OLD.status, NEW.status);
    RETURN NEW;
END $$;

CREATE TRIGGER alert_audit_on_insert AFTER INSERT ON alert
    FOR EACH ROW EXECUTE FUNCTION alert_write_audit();
CREATE TRIGGER alert_audit_on_update AFTER UPDATE OF status ON alert
    FOR EACH ROW EXECUTE FUNCTION alert_write_audit();

CREATE FUNCTION alert_audit_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'alert_audit is append-only' USING ERRCODE = 'insufficient_privilege';
END $$;

CREATE TRIGGER alert_audit_no_update BEFORE UPDATE OR DELETE ON alert_audit
    FOR EACH ROW EXECUTE FUNCTION alert_audit_is_append_only();
CREATE TRIGGER alert_audit_no_truncate BEFORE TRUNCATE ON alert_audit
    FOR EACH STATEMENT EXECUTE FUNCTION alert_audit_is_append_only();
