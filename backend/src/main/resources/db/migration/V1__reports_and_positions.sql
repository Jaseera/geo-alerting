-- V1: ingestion schema.
-- Rules enforced here (not only in application code):
--   R1  report.report_id is the primary key -> a reportId can be stored once, whatever instance
--       or connection delivers it (INSERT ... ON CONFLICT DO NOTHING).
--   R2  asset_position holds exactly one row per asset; the service updates it only under a row
--       lock and only when the new (observed_at, report_id) is greater.
--   R6  rejected_line keeps every rejected line for later inspection.

CREATE TABLE report (
    report_id    varchar(64)      NOT NULL,
    asset_id     varchar(32)      NOT NULL,
    observed_at  timestamptz      NOT NULL,
    lat          double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lon          double precision NOT NULL CHECK (lon BETWEEN -180 AND 180),
    kind         varchar(64),
    speed_kn     double precision,
    heading_deg  double precision,
    source       varchar(64),
    received_at  timestamptz      NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT report_pk PRIMARY KEY (report_id)
);

-- Track reads: one asset, ordered by event time. Covers ?from/&to range scans.
CREATE INDEX report_asset_observed_idx ON report (asset_id, observed_at, report_id);

CREATE TABLE asset_position (
    asset_id     varchar(32)      NOT NULL,
    report_id    varchar(64)      NOT NULL,
    observed_at  timestamptz      NOT NULL,
    lat          double precision NOT NULL,
    lon          double precision NOT NULL,
    kind         varchar(64),
    speed_kn     double precision,
    heading_deg  double precision,
    source       varchar(64),
    -- clock_timestamp() of the last change: drives the live stream poller (see LivePoller).
    updated_at   timestamptz      NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT asset_position_pk PRIMARY KEY (asset_id)
);

-- Viewport query (bbox). lat first: the latitude band is the selective, always-contiguous range;
-- longitude can wrap across the 180 degree meridian.
CREATE INDEX asset_position_lat_lon_idx ON asset_position (lat, lon);
CREATE INDEX asset_position_updated_idx ON asset_position (updated_at);

CREATE TABLE rejected_line (
    rejection_id bigint GENERATED ALWAYS AS IDENTITY,
    received_at  timestamptz   NOT NULL DEFAULT clock_timestamp(),
    request_id   varchar(64),
    line_no      integer       NOT NULL,
    code         varchar(32)   NOT NULL,
    detail       varchar(500)  NOT NULL,
    raw_line     varchar(2000) NOT NULL,   -- truncated copy of what was received
    raw_length   integer       NOT NULL,
    CONSTRAINT rejected_line_pk PRIMARY KEY (rejection_id)
);
CREATE INDEX rejected_line_received_idx ON rejected_line (received_at);

-- Running totals. Sharded so that parallel ingest transactions do not all queue on one hot row;
-- GET /stats sums the shards. Updated in the same transaction as the reports, so the totals never
-- disagree with the stored data (a rolled-back batch counts nothing).
CREATE TABLE ingest_counter (
    shard       smallint NOT NULL,
    received    bigint   NOT NULL DEFAULT 0,
    accepted    bigint   NOT NULL DEFAULT 0,
    duplicates  bigint   NOT NULL DEFAULT 0,
    rejected    bigint   NOT NULL DEFAULT 0,
    CONSTRAINT ingest_counter_pk PRIMARY KEY (shard)
);
INSERT INTO ingest_counter (shard) SELECT generate_series(0, 15);

-- Runtime-generated secrets shared by all instances (token signing key). Created on first start,
-- never part of an image or of the repository.
CREATE TABLE app_secret (
    name       varchar(64)  NOT NULL,
    value      varchar(256) NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT app_secret_pk PRIMARY KEY (name)
);
