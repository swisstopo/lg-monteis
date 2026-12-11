-- =============================================================================
-- Baseline of the merged MONTEIS database (MON-250)
--
-- One PostgreSQL 18 database with TimescaleDB and one schema `public`. It
-- replaces the former meta DB (db/archive/meta, V1..V27) and the former
-- TimescaleDB (db/archive/timescale, V1..V4), which were linked by postgres_fdw.
-- Every environment starts empty from this file; db/seed is only applied locally
-- and in Testcontainers, never in AWS.
--
-- Runs as the database owner (monteis locally, monteis_ts in AWS); no owner
-- name is hardcoded. The roles core and pipeline and the extension timescaledb
-- come from the database setup (docker/dataset-init/init.sql locally, the
-- infrastructure in AWS); the schema grant and the default privileges for core
-- are set below, because CloudNativePG cannot declare them (MON-252, Q2=A).
--
-- Not carried over on purpose: postgres_fdw, the server timescale_server, its
-- user mapping and the foreign table raw_sensor_reading. sensor_reading is a
-- local hypertable without RLS; core reads it only through sensor_parameter
-- (see "Sensor readings: read access" below).
-- =============================================================================


-- -----------------------------------------------------------------------------
-- Schema grant and default privileges
--
-- Without FOR ROLE they apply to the role running Flyway, i.e. the owner. They
-- must run before the first CREATE: default privileges only cover objects
-- created afterwards. core reads and writes every table the owner creates; the
-- Grants section at the end takes sensor_reading away again (SELECT only).
-- pipeline gets no default privileges, only the explicit sensor_reading grant.
-- -----------------------------------------------------------------------------

GRANT USAGE ON SCHEMA public TO core, pipeline;

ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO core;
ALTER DEFAULT PRIVILEGES IN SCHEMA public
    GRANT USAGE, SELECT ON SEQUENCES TO core;


-- -----------------------------------------------------------------------------
-- Types
-- -----------------------------------------------------------------------------

CREATE TYPE unit AS ENUM ('SECONDS', 'METER', 'KILOGRAM', 'AMPERE', 'KELVIN', 'MOLE', 'CANDELA');

-- Range status of a reading. An enum stays small (4 bytes) and compresses well.
CREATE TYPE measurement_status AS ENUM ('TOO_LOW', 'CORRECT', 'TOO_HIGH');


-- -----------------------------------------------------------------------------
-- Row-level security context (MON-111, MON-196)
--
-- Read authorization is enforced by PostgreSQL. For each transaction the
-- application derives the caller's rights from AccessPolicy and sets four
-- transaction-local GUCs:
--   app.read_all_experiments   'true' = read every experiment
--   app.write_all_experiments  'true' = update every experiment
--   app.read_experiment_ids    comma-separated UUIDs the caller may read
--   app.write_experiment_ids   comma-separated UUIDs the caller may update
--                              (always a subset of the read ids)
--
-- Read and write stay two flags although every role grants both together:
-- the system context (SystemSecurityContext, background jobs without an HTTP
-- request) reads every experiment but must never update one, and for it RLS is
-- the only guard, as no filter chain runs.
--
-- Unset or empty settings fail closed: no flag, empty id arrays. A null target
-- id never yields TRUE for a caller without the matching flag.
-- -----------------------------------------------------------------------------

CREATE FUNCTION can_read_all_experiments() RETURNS boolean AS $$
    SELECT current_setting('app.read_all_experiments', true) = 'true'
$$ LANGUAGE sql STABLE;

CREATE FUNCTION can_write_all_experiments() RETURNS boolean AS $$
    SELECT current_setting('app.write_all_experiments', true) = 'true'
$$ LANGUAGE sql STABLE;

CREATE FUNCTION current_experiment_ids() RETURNS uuid[] AS $$
    SELECT COALESCE(
        string_to_array(NULLIF(current_setting('app.read_experiment_ids', true), ''), ',')::uuid[],
        ARRAY[]::uuid[]
    )
$$ LANGUAGE sql STABLE;

CREATE FUNCTION current_write_experiment_ids() RETURNS uuid[] AS $$
    SELECT COALESCE(
        string_to_array(NULLIF(current_setting('app.write_experiment_ids', true), ''), ',')::uuid[],
        ARRAY[]::uuid[]
    )
$$ LANGUAGE sql STABLE;

CREATE FUNCTION can_access_experiment(target_experiment_id uuid) RETURNS boolean AS $$
    SELECT can_read_all_experiments() OR target_experiment_id = ANY (current_experiment_ids())
$$ LANGUAGE sql STABLE;

CREATE FUNCTION can_write_experiment(target_experiment_id uuid) RETURNS boolean AS $$
    SELECT can_write_all_experiments() OR target_experiment_id = ANY (current_write_experiment_ids())
$$ LANGUAGE sql STABLE;


-- -----------------------------------------------------------------------------
-- Master data
-- -----------------------------------------------------------------------------

CREATE TABLE formulas
(
    id         UUID          NOT NULL DEFAULT uuidv7(),
    expression VARCHAR(1024) NOT NULL,
    version    INTEGER       NOT NULL DEFAULT 1,
    CONSTRAINT formulas_pkey PRIMARY KEY (id),
    CONSTRAINT formulas_expression_key UNIQUE (expression)
);

CREATE TABLE sensor_types
(
    id      UUID         NOT NULL DEFAULT uuidv7(),
    name    VARCHAR(100) NOT NULL,
    version INTEGER      NOT NULL DEFAULT 1,
    CONSTRAINT sensor_types_pkey PRIMARY KEY (id),
    CONSTRAINT sensor_types_name_key UNIQUE (name)
);

CREATE TABLE experiments
(
    id      UUID          NOT NULL DEFAULT uuidv7(),
    name    VARCHAR(100)  NOT NULL,
    start   DATE          NOT NULL,
    "end"   DATE          NOT NULL,
    comment VARCHAR(4096),
    version INTEGER       NOT NULL DEFAULT 1,
    CONSTRAINT experiments_pkey PRIMARY KEY (id),
    CONSTRAINT experiments_name_key UNIQUE (name)
);

-- A sensor is identified on the external DAS supplier's side by the combination
-- of which DAS system it comes from and its alias on that system
-- (das_sensor_alias): two SolExperts devices can't share an alias, but a
-- SolExperts device and another DAS system's device could.
--
-- `das` is NOT NULL DEFAULT: there is currently exactly one legal value. The
-- DEFAULT is a safety net for direct SQL inserts; the API layer still requires an
-- explicit value (WriteSensorDto, @NotNull). das_sensor_alias stays nullable, and
-- NULLs are distinct for the unique constraint.
CREATE TABLE sensors
(
    id                      UUID             NOT NULL DEFAULT uuidv7(),
    name                    VARCHAR(100)     NOT NULL,
    -- DOUBLE PRECISION, not INTEGER: Swiss LV95 coordinates carry decimals (MON-142)
    x                       DOUBLE PRECISION NOT NULL,
    y                       DOUBLE PRECISION NOT NULL,
    z                       DOUBLE PRECISION NOT NULL,
    active                  BOOLEAN          NOT NULL DEFAULT true,
    comment                 VARCHAR(4096),
    version                 INTEGER          NOT NULL DEFAULT 1,
    fulcrum_id              UUID,
    das_sensor_alias        VARCHAR(255),
    main_experiment         UUID,
    das                     VARCHAR(100)     NOT NULL DEFAULT 'SOL_EXPERTS',
    last_fulcrum_refresh_at TIMESTAMPTZ,
    CONSTRAINT sensors_pkey PRIMARY KEY (id),
    CONSTRAINT sensors_das_das_sensor_alias_key UNIQUE (das, das_sensor_alias)
);

CREATE TABLE experiment_sensor
(
    experiment_id UUID NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    sensor_id     UUID NOT NULL REFERENCES sensors (id) ON DELETE CASCADE,
    CONSTRAINT experiment_sensor_pkey PRIMARY KEY (experiment_id, sensor_id)
);

CREATE INDEX experiment_sensor_sensor_id_idx ON experiment_sensor (sensor_id);

-- Measurement config of one parameter of a sensor. Within a sensor, parameters
-- are told apart by their DAS-side alias; different sensors may reuse an alias.
--
-- Soft delete (MON-250): a removed parameter gets deleted_at and stays as a row,
-- so readings referencing it keep a valid foreign key. Every read path in core
-- filters deleted_at IS NULL in code (not in sensor_parameter_read: an UPDATE
-- setting deleted_at would then fail the SELECT policy check on the new row).
-- There is no restore. Hard deletion follows in MON-265.
CREATE TABLE sensor_parameter
(
    id                         UUID             NOT NULL DEFAULT uuidv7(),
    sensor_id                  UUID             NOT NULL REFERENCES sensors (id) ON DELETE CASCADE,
    name                       VARCHAR(255),
    das_parameter_alias        VARCHAR(255),
    type_id                    UUID             NOT NULL REFERENCES sensor_types (id) ON DELETE RESTRICT,
    unit                       unit             NOT NULL,
    formula_id                 UUID             NOT NULL REFERENCES formulas (id) ON DELETE RESTRICT,
    active                     BOOLEAN          NOT NULL DEFAULT true,
    version                    INTEGER          NOT NULL DEFAULT 1,

    -- Alarm limits are optional: a parameter without them is stored without a bounds check
    lower_alarm_limit          DOUBLE PRECISION,
    upper_alarm_limit          DOUBLE PRECISION,
    -- Measuring range of the sensor, from the manufacturer's config file
    lower_range_limit          DOUBLE PRECISION,
    upper_range_limit          DOUBLE PRECISION,
    -- Switches notifications on the alarm limits on or off
    notification_active        BOOLEAN          NOT NULL DEFAULT false,
    -- Switches the separate "closely monitored" alarm limits on or off
    closely_monitored          BOOLEAN          NOT NULL DEFAULT false,
    lower_special_alarm_limit  DOUBLE PRECISION,
    upper_special_alarm_limit  DOUBLE PRECISION,
    -- Seconds without a new reading before alerting, e.g. 9000 (2.5 hours)
    timeout                    INTEGER,
    -- Consecutive readings outside the alarm limits before alerting
    notification_trigger_count INTEGER,

    deleted_at                 TIMESTAMPTZ,

    CONSTRAINT sensor_parameter_pkey PRIMARY KEY (id),
    CONSTRAINT sensor_parameter_timeout_check CHECK (timeout > 0),
    CONSTRAINT sensor_parameter_notification_trigger_count_check CHECK (notification_trigger_count > 0),
    CONSTRAINT chk_sensor_parameter_notification_active_needs_alarm_limits
        CHECK (NOT notification_active OR (lower_alarm_limit IS NOT NULL)),
    CONSTRAINT chk_sensor_parameter_closely_monitored_needs_special_alarm_limi
        CHECK (NOT closely_monitored OR (lower_special_alarm_limit IS NOT NULL)),
    -- A limit pair is either fully set or fully absent, so readers only need to null-check one side.
    CONSTRAINT chk_sensor_parameter_alarm_limits_pair
        CHECK ((lower_alarm_limit IS NULL) = (upper_alarm_limit IS NULL)),
    CONSTRAINT chk_sensor_parameter_range_limits_pair
        CHECK ((lower_range_limit IS NULL) = (upper_range_limit IS NULL)),
    CONSTRAINT chk_sensor_parameter_special_alarm_limits_pair
        CHECK ((lower_special_alarm_limit IS NULL) = (upper_special_alarm_limit IS NULL))
);

CREATE INDEX idx_sensor_parameter_formula_id ON sensor_parameter (formula_id);

-- Partial instead of UNIQUE (sensor_id, das_parameter_alias): a parameter with
-- the alias of a soft-deleted one can be created while the deleted row exists.
CREATE UNIQUE INDEX sensor_parameter_sensor_alias_active_key
    ON sensor_parameter (sensor_id, das_parameter_alias)
    WHERE deleted_at IS NULL;

-- Needs experiment_sensor, so it is defined after it.
CREATE FUNCTION can_access_sensor(target_sensor_id uuid) RETURNS boolean AS $$
    SELECT can_read_all_experiments() OR EXISTS (
        SELECT 1 FROM experiment_sensor es
        WHERE es.sensor_id = target_sensor_id
          AND es.experiment_id = ANY (current_experiment_ids())
    )
$$ LANGUAGE sql STABLE;

CREATE FUNCTION can_write_an_experiment_of_sensor(target_sensor_id uuid) RETURNS boolean AS $$
    SELECT can_write_all_experiments() OR EXISTS (
        SELECT 1 FROM experiment_sensor es
        WHERE es.sensor_id = target_sensor_id
          AND es.experiment_id = ANY (current_write_experiment_ids())
    )
$$ LANGUAGE sql STABLE;


-- -----------------------------------------------------------------------------
-- Experiment owners (MON-177)
--
-- Only the Keycloak user id is stored; name and email are read from Keycloak
-- whenever they are shown, so no personal data ends up in this database.
-- Reading follows the experiment. Assigning owners is admin only (filter chain);
-- the write policies repeat the experiment write rule as defence in depth.
-- -----------------------------------------------------------------------------

CREATE TABLE experiment_owner
(
    experiment_id UUID NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    user_id       UUID NOT NULL,
    CONSTRAINT experiment_owner_pkey PRIMARY KEY (experiment_id, user_id)
);

CREATE INDEX experiment_owner_user_id_idx ON experiment_owner (user_id);


-- -----------------------------------------------------------------------------
-- Experiment recipients (MON-245)
--
-- Who receives an experiment's alarms. Only the Keycloak user id is stored;
-- contact details stay in Keycloak. A row in experiment_recipient_list means the
-- list was saved once: until then the experiment's PIs are the recipients, and a
-- saved empty list means nobody. Rows of users who lost access to the experiment
-- stay and are filtered on read; such a user is a recipient again once access is
-- back. Reading and writing follow the experiment.
-- -----------------------------------------------------------------------------

CREATE TABLE experiment_recipient_list
(
    experiment_id UUID PRIMARY KEY REFERENCES experiments (id) ON DELETE CASCADE
);

CREATE TABLE experiment_recipient
(
    experiment_id UUID NOT NULL REFERENCES experiment_recipient_list (experiment_id) ON DELETE CASCADE,
    user_id       UUID NOT NULL,
    PRIMARY KEY (experiment_id, user_id)
);

-- Recipients of the alarms of closely monitored sensor parameters (MON-246): one
-- global list of Keycloak user ids, no "list saved" marker, so an empty table
-- means nobody. Rows of users who lost the Monteis-Admin role stay and are
-- filtered on read. RLS allows global editors too; the API is Monteis-Admin only
-- (filter chain).
CREATE TABLE closely_monitored_recipient
(
    user_id UUID PRIMARY KEY
);


-- -----------------------------------------------------------------------------
-- Organisations
--
-- A pick list the admin maintains, and the many-to-many link from experiments to
-- it. Deleting an organisation removes it from every experiment. Names are unique
-- case-insensitively. The organisations themselves have no row-level security,
-- the list is the same for every caller. The links follow their experiment:
-- whoever may read the experiment reads its links, whoever may update it adds and
-- removes them. The application layer enforces the same rules
-- (ExperimentWriteAuthorizationManager).
-- -----------------------------------------------------------------------------

CREATE TABLE organisations
(
    id      UUID          NOT NULL DEFAULT uuidv7(),
    name    VARCHAR(100)  NOT NULL,
    comment VARCHAR(4096),
    CONSTRAINT organisations_pkey PRIMARY KEY (id)
);

CREATE UNIQUE INDEX organisations_name_lower_idx ON organisations (lower(name));

CREATE TABLE experiment_organisation
(
    experiment_id   UUID NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    organisation_id UUID NOT NULL REFERENCES organisations (id) ON DELETE CASCADE,
    CONSTRAINT experiment_organisation_pkey PRIMARY KEY (experiment_id, organisation_id)
);

CREATE INDEX experiment_organisation_organisation_id_idx ON experiment_organisation (organisation_id);


-- -----------------------------------------------------------------------------
-- Experiment documents (MON-171) and sensor documents (MON-182)
--
-- Files uploaded to the master data of an experiment or a sensor. The content
-- lives in S3 under a key derived from the owning id and the document id; these
-- tables hold the metadata the document lists show. Whoever may read the
-- experiment (sensor) reads its documents; whoever may update the experiment (one
-- of the sensor's experiments) adds and deletes them. There is no UPDATE policy,
-- so RLS rejects updates. For sensor documents the filter chain only checks the
-- experiment write grant and the policy decides per sensor; a refused insert
-- deletes the file the application already stored in S3.
-- -----------------------------------------------------------------------------

CREATE TABLE experiment_documents
(
    id            UUID         NOT NULL DEFAULT uuidv7(),
    experiment_id UUID         NOT NULL REFERENCES experiments (id) ON DELETE CASCADE,
    file_name     VARCHAR(255) NOT NULL,
    content_type  VARCHAR(255) NOT NULL,
    size_bytes    BIGINT       NOT NULL,
    uploaded_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    uploaded_by   VARCHAR(255) NOT NULL,
    CONSTRAINT experiment_documents_pkey PRIMARY KEY (id)
);

CREATE INDEX experiment_documents_experiment_id_uploaded_at_idx
    ON experiment_documents (experiment_id, uploaded_at DESC);

CREATE TABLE sensor_documents
(
    id           UUID         NOT NULL DEFAULT uuidv7(),
    sensor_id    UUID         NOT NULL REFERENCES sensors (id) ON DELETE CASCADE,
    file_name    VARCHAR(255) NOT NULL,
    content_type VARCHAR(255) NOT NULL,
    size_bytes   BIGINT       NOT NULL,
    uploaded_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    uploaded_by  VARCHAR(255) NOT NULL,
    CONSTRAINT sensor_documents_pkey PRIMARY KEY (id)
);

CREATE INDEX sensor_documents_sensor_id_uploaded_at_idx
    ON sensor_documents (sensor_id, uploaded_at DESC);


-- -----------------------------------------------------------------------------
-- Fulcrum Documents (MON-228)
--
-- A mirror of the Mont Terri literature maintained in Fulcrum, filled by the
-- nightly sync in core (ADR "Fulcrum Documents spiegeln statt On-Demand
-- abrufen"). One row is one literature entry with its metadata and its one file,
-- whose content is in S3 under fulcrum-documents/<attachment_id>. The id is
-- Fulcrum's record id, attachment_id Fulcrum's id of the file.
--
-- The content goes to S3 first and the row after, so a document only exists once
-- its file does. A replaced file is downloaded under its new attachment id before
-- the row switches to it; the old object stays in S3 as a backup. Nothing is ever
-- deleted: a document Fulcrum no longer returns keeps its row and gets removed_at.
--
-- No row-level security: the documents belong to no experiment and every caller
-- sees the same list. Every signed-in user may open a document; the filter
-- chain only requires authentication.
-- -----------------------------------------------------------------------------

CREATE TABLE fulcrum_documents
(
    id            UUID         NOT NULL,
    number        VARCHAR(100),
    title         TEXT,
    authors       TEXT,
    year          INTEGER,
    category      TEXT,
    keywords      TEXT[]       NOT NULL DEFAULT '{}',
    attachment_id UUID         NOT NULL,
    file_name     VARCHAR(255) NOT NULL,
    content_type  VARCHAR(255) NOT NULL,
    size_bytes    BIGINT       NOT NULL,
    removed_at    TIMESTAMPTZ,
    CONSTRAINT fulcrum_documents_pkey PRIMARY KEY (id)
);

-- When the last successful sync started: it reached Fulcrum, saved every
-- document, imported every file it had to and finished within its time budget.
-- One row, overwritten at the end of each successful sync. Not a log of the
-- syncs; a failed one leaves it as it is.
CREATE TABLE fulcrum_document_sync
(
    id                      BOOLEAN     NOT NULL DEFAULT true,
    last_successful_sync_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fulcrum_document_sync_pkey PRIMARY KEY (id),
    CONSTRAINT fulcrum_document_sync_id_check CHECK (id)
);

-- ShedLock (JdbcTemplateLockProvider) keeps the sync to one core pod at a time
-- and tells whether a sync is running. The schema ShedLock documents for
-- PostgreSQL; it writes UTC into plain TIMESTAMP.
CREATE TABLE shedlock
(
    name       VARCHAR(64)  NOT NULL,
    lock_until TIMESTAMP    NOT NULL,
    locked_at  TIMESTAMP    NOT NULL,
    locked_by  VARCHAR(255) NOT NULL,
    CONSTRAINT shedlock_pkey PRIMARY KEY (name)
);


-- -----------------------------------------------------------------------------
-- JaVers audit repository (schema as JaVers creates it for PostgreSQL)
-- -----------------------------------------------------------------------------

CREATE SEQUENCE jv_commit_pk_seq CACHE 100;
CREATE SEQUENCE jv_global_id_pk_seq CACHE 100;
CREATE SEQUENCE jv_snapshot_pk_seq CACHE 100;

CREATE TABLE jv_commit
(
    commit_pk           BIGINT NOT NULL,
    author              VARCHAR(200),
    commit_date         TIMESTAMP,
    commit_date_instant VARCHAR(30),
    commit_id           NUMERIC(22, 2),
    CONSTRAINT jv_commit_pk PRIMARY KEY (commit_pk)
);

CREATE TABLE jv_commit_property
(
    commit_fk      BIGINT       NOT NULL,
    property_name  VARCHAR(191) NOT NULL,
    property_value VARCHAR(600),
    CONSTRAINT jv_commit_property_pk PRIMARY KEY (commit_fk, property_name),
    CONSTRAINT jv_commit_property_commit_fk FOREIGN KEY (commit_fk) REFERENCES jv_commit (commit_pk)
);

CREATE TABLE jv_global_id
(
    global_id_pk BIGINT NOT NULL,
    local_id     VARCHAR(191),
    fragment     VARCHAR(200),
    type_name    VARCHAR(200),
    owner_id_fk  BIGINT,
    CONSTRAINT jv_global_id_pk PRIMARY KEY (global_id_pk),
    CONSTRAINT jv_global_id_owner_id_fk FOREIGN KEY (owner_id_fk) REFERENCES jv_global_id (global_id_pk)
);

CREATE TABLE jv_snapshot
(
    snapshot_pk        BIGINT NOT NULL,
    type               VARCHAR(200),
    version            BIGINT,
    state              TEXT,
    changed_properties VARCHAR(2000),
    managed_type       VARCHAR(200),
    commit_fk          BIGINT,
    global_id_fk       BIGINT,
    CONSTRAINT jv_snapshot_pk PRIMARY KEY (snapshot_pk),
    CONSTRAINT jv_snapshot_commit_fk FOREIGN KEY (commit_fk) REFERENCES jv_commit (commit_pk),
    CONSTRAINT jv_snapshot_global_id_fk FOREIGN KEY (global_id_fk) REFERENCES jv_global_id (global_id_pk)
);


-- -----------------------------------------------------------------------------
-- Sensor readings (time series)
--
-- das_key is the composite DAS ingest key (<DAS>__<das_sensor_alias>__<das_parameter_alias>),
-- always derivable from the raw payload the moment it arrives. sensor_parameter_id
-- is the stable id of the parameter. It is nullable and not part of the primary
-- key because the pipeline may not yet know it for a key (core hasn't published
-- that parameter's config yet); it is filled once resolved via the
-- SensorConfigCache and backfilled for older rows by the reprocessing flow
-- (HistoricalReadingChunkProcessor).
--
-- The foreign key accepts NULL and rejects an unknown non-NULL id with 23503.
-- ON DELETE SET NULL prepares the hard deletion of parameters in MON-265; until
-- then parameters are only soft-deleted and the referenced rows always exist.
-- -----------------------------------------------------------------------------

CREATE TABLE sensor_reading
(
    "timestamp"         TIMESTAMPTZ      NOT NULL,
    das_key             VARCHAR(500)     NOT NULL,
    raw_value           DOUBLE PRECISION NOT NULL,
    norm_value          DOUBLE PRECISION,
    version             SMALLINT                  DEFAULT 0,
    status              measurement_status,
    sensor_parameter_id UUID,
    CONSTRAINT sensor_reading_pkey PRIMARY KEY ("timestamp", das_key),
    CONSTRAINT sensor_reading_sensor_parameter_fk
        FOREIGN KEY (sensor_parameter_id) REFERENCES sensor_parameter (id)
            ON DELETE SET NULL
);

-- Serves every per-key range scan:
--   WHERE das_key = ? AND timestamp BETWEEN ? AND ? ORDER BY timestamp
-- The ordering comes straight off this index, so no sort is needed.
--
-- Do NOT add a plain (das_key) index on top of this. It is fully covered here, and
-- when it existed the planner preferred a BitmapOr over it and then had to sort:
--   with it:    Bitmap Index Scan -> Sort (quicksort 3166kB)
--   without it: ChunkAppend -> per-chunk Index Scan, no sort
CREATE INDEX sensor_reading_das_key_time_idx
    ON sensor_reading (das_key, "timestamp" DESC);

-- Mirrors sensor_reading_das_key_time_idx for the id-matched reads and the
-- reprocessing backlog scan (sensor_parameter_id = ? ORDER BY timestamp DESC),
-- without a BitmapOr or a local sort. It also serves the ON DELETE SET NULL
-- lookups of the foreign key.
CREATE INDEX sensor_reading_sensor_parameter_time_idx
    ON sensor_reading (sensor_parameter_id, "timestamp" DESC);

-- create_default_indexes => FALSE: the default would add an index on
-- (timestamp DESC), which is redundant because the primary key already leads with
-- timestamp and PostgreSQL scans it backwards for DESC ordering. Measured with and
-- without on the 525k-row dev seed, the time-ordered read (ORDER BY timestamp DESC
-- LIMIT 100) is identical at ~1.9 ms, so the extra index only costs ~7 MB and one
-- more B-tree insert per row, which matters for an ingest workload.
SELECT create_hypertable('sensor_reading', 'timestamp', create_default_indexes => FALSE);


-- -----------------------------------------------------------------------------
-- Row-level security
--
-- Reads are filtered by experiment membership. Writes to sensors and
-- sensor_parameter stay unrestricted at the DB level: all access goes through the
-- shared role core, and command authorization is enforced in the application
-- layer. Experiment updates are also scoped here (MON-196).
--
-- Write checks sit in WITH CHECK, not USING: USING silently filters rows, so a
-- forbidden update would affect 0 rows and surface as an optimistic locking
-- conflict. WITH CHECK raises SQLSTATE 42501 instead, which the application maps
-- to 403. USING keeps the candidate rows to the ones the caller may read.
-- -----------------------------------------------------------------------------

-- Experiments are checked directly by id so experiments without sensors remain
-- visible to authorized users.
ALTER TABLE experiments ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiments_read ON experiments FOR SELECT
    USING (can_access_experiment(id));
CREATE POLICY experiments_insert ON experiments FOR INSERT WITH CHECK (true);
CREATE POLICY experiments_update ON experiments FOR UPDATE
    USING (can_access_experiment(id))
    WITH CHECK (can_write_experiment(id));
CREATE POLICY experiments_delete ON experiments FOR DELETE USING (true);

ALTER TABLE sensors ENABLE ROW LEVEL SECURITY;
CREATE POLICY sensors_read ON sensors FOR SELECT
    USING (can_access_sensor(id));
CREATE POLICY sensors_insert ON sensors FOR INSERT WITH CHECK (true);
CREATE POLICY sensors_update ON sensors FOR UPDATE USING (true) WITH CHECK (true);
CREATE POLICY sensors_delete ON sensors FOR DELETE USING (true);

-- A parameter's accessibility is entirely determined by its parent sensor.
ALTER TABLE sensor_parameter ENABLE ROW LEVEL SECURITY;
CREATE POLICY sensor_parameter_read ON sensor_parameter FOR SELECT
    USING (can_access_sensor(sensor_id));
CREATE POLICY sensor_parameter_insert ON sensor_parameter FOR INSERT WITH CHECK (true);
CREATE POLICY sensor_parameter_update ON sensor_parameter FOR UPDATE USING (true) WITH CHECK (true);
CREATE POLICY sensor_parameter_delete ON sensor_parameter FOR DELETE USING (true);

ALTER TABLE experiment_owner ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiment_owner_read ON experiment_owner FOR SELECT
    USING (can_access_experiment(experiment_id));
CREATE POLICY experiment_owner_insert ON experiment_owner FOR INSERT
    WITH CHECK (can_write_experiment(experiment_id));
CREATE POLICY experiment_owner_delete ON experiment_owner FOR DELETE
    USING (can_write_experiment(experiment_id));

ALTER TABLE experiment_recipient_list ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiment_recipient_list_read ON experiment_recipient_list FOR SELECT
    USING (can_access_experiment(experiment_id));
CREATE POLICY experiment_recipient_list_insert ON experiment_recipient_list FOR INSERT
    WITH CHECK (can_write_experiment(experiment_id));
CREATE POLICY experiment_recipient_list_delete ON experiment_recipient_list FOR DELETE
    USING (can_write_experiment(experiment_id));

ALTER TABLE experiment_recipient ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiment_recipient_read ON experiment_recipient FOR SELECT
    USING (can_access_experiment(experiment_id));
CREATE POLICY experiment_recipient_insert ON experiment_recipient FOR INSERT
    WITH CHECK (can_write_experiment(experiment_id));
CREATE POLICY experiment_recipient_delete ON experiment_recipient FOR DELETE
    USING (can_write_experiment(experiment_id));

ALTER TABLE closely_monitored_recipient ENABLE ROW LEVEL SECURITY;
CREATE POLICY closely_monitored_recipient_read ON closely_monitored_recipient FOR SELECT
    USING (can_read_all_experiments());
CREATE POLICY closely_monitored_recipient_insert ON closely_monitored_recipient FOR INSERT
    WITH CHECK (can_write_all_experiments());
CREATE POLICY closely_monitored_recipient_delete ON closely_monitored_recipient FOR DELETE
    USING (can_write_all_experiments());

ALTER TABLE experiment_organisation ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiment_organisation_read ON experiment_organisation FOR SELECT
    USING (can_access_experiment(experiment_id));
CREATE POLICY experiment_organisation_insert ON experiment_organisation FOR INSERT
    WITH CHECK (can_write_experiment(experiment_id));
CREATE POLICY experiment_organisation_delete ON experiment_organisation FOR DELETE
    USING (can_write_experiment(experiment_id));

ALTER TABLE experiment_documents ENABLE ROW LEVEL SECURITY;
CREATE POLICY experiment_documents_read ON experiment_documents FOR SELECT
    USING (can_access_experiment(experiment_id));
CREATE POLICY experiment_documents_insert ON experiment_documents FOR INSERT
    WITH CHECK (can_write_experiment(experiment_id));
CREATE POLICY experiment_documents_delete ON experiment_documents FOR DELETE
    USING (can_write_experiment(experiment_id));

ALTER TABLE sensor_documents ENABLE ROW LEVEL SECURITY;
CREATE POLICY sensor_documents_read ON sensor_documents FOR SELECT
    USING (can_access_sensor(sensor_id));
CREATE POLICY sensor_documents_insert ON sensor_documents FOR INSERT
    WITH CHECK (can_write_an_experiment_of_sensor(sensor_id));
CREATE POLICY sensor_documents_delete ON sensor_documents FOR DELETE
    USING (can_write_an_experiment_of_sensor(sensor_id));

-- sensor_reading has no RLS on purpose: TimescaleDB refuses compression and
-- continuous aggregates on a hypertable with row security, and both are planned
-- (arc42, runtime view, scenario 8).
--
-- -----------------------------------------------------------------------------
-- Sensor readings: read access
--
-- core may only SELECT sensor_reading (see Grants), and the database does not
-- filter it. core reads readings only through the parameters it can see: every
-- query starts from sensor_parameter, whose policy sensor_parameter_read applies
-- can_access_sensor(sensor_id), filters deleted_at IS NULL itself (the policy
-- cannot, see sensor_parameter.deleted_at) and reaches sensor_reading only by
-- sensor_reading.sensor_parameter_id = sensor_parameter.id, for example in a
-- LATERAL subquery. Readings without a parameter (sensor_parameter_id NULL) and
-- readings of soft-deleted parameters are therefore never read.
--
-- The rule lives in the queries of core, not in the database. The integration
-- test SensorReadingAccessPathIT guards it: it lists the classes of core that
-- read sensor_reading, plans every one of their queries as core and fails when a
-- scan of sensor_reading (or one of its chunks) is not driven by a filtered scan
-- of sensor_parameter.
--
-- Reading directly (not through a view) lets ORDER BY ... LIMIT reach the index
-- (sensor_parameter_id, timestamp), so the newest reading of a parameter is one
-- index lookup (db/perf).
-- -----------------------------------------------------------------------------


-- -----------------------------------------------------------------------------
-- Grants
--
-- core gets SELECT, INSERT, UPDATE, DELETE on every table and view and USAGE,
-- SELECT on every sequence through the default privileges at the top of this
-- file. On sensor_reading core gets only SELECT (see "Sensor
-- readings: read access"); every future continuous aggregate needs the same
-- REVOKE and GRANT and is guarded by the same test. pipeline has no default
-- privileges and gets only sensor_reading.
-- -----------------------------------------------------------------------------

REVOKE ALL ON sensor_reading FROM core;
GRANT SELECT ON sensor_reading TO core;
GRANT SELECT, INSERT, UPDATE, DELETE ON sensor_reading TO pipeline;
