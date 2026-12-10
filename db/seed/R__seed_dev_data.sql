-- Local/dev and Testcontainers only seed data — NOT run in AWS (the migration image never contains db/seed)
-- Repeatable migration: re-applies whenever this file's checksum changes.
-- Delete-then-insert so the script is the single source of truth.

-- 0. Truncate tables (added sensor_parameter to the list)
TRUNCATE TABLE experiment_owner, experiment_sensor, experiment_organisation, organisations, experiments, sensor_parameter, sensors, sensor_types, formulas CASCADE;

-- 1. Insert formulas (Parsington-compatible expressions using 'x')
INSERT INTO formulas (id, expression, version)
VALUES
    -- TEMP-1: Example conversion (e.g., Celsius to Fahrenheit)
    ('00000000-0000-7000-8000-000000000001', 'x * 1.8 + 32', 1),
    -- PRESS-1&2: Example scaling (e.g., kPa to Pa)
    ('00000000-0000-7000-8000-000000000002', 'x * 1000', 1),
    -- DISP-2: Example precision adjustment (e.g., mm to meters)
    ('00000000-0000-7000-8000-000000000003', 'x / 1000', 1),
    -- FLOW-2 / FLOW-Admin: 1:1 passthrough (no modification to the raw value)
    ('00000000-0000-7000-8000-000000000004', 'x', 1);


-- 2. Insert sensor types
INSERT INTO sensor_types (id, name, version)
VALUES
    ('00000000-0000-7000-8000-000000000101', 'Temperature', 1),
    ('00000000-0000-7000-8000-000000000102', 'Stress Radial', 1),
    ('00000000-0000-7000-8000-000000000103', 'Other', 1),
    ('00000000-0000-7000-8000-000000000104', 'Volume', 1);


-- 2b. Insert organisations (pick list for experiments)
INSERT INTO organisations (id, name, comment)
VALUES
    ('00000000-0000-7000-8000-000000000501', 'swisstopo', 'Federal Office of Topography, operator of the Mont Terri rock laboratory'),
    ('00000000-0000-7000-8000-000000000502', 'ETH Zurich', 'Swiss Federal Institute of Technology, research partner');


-- 3. Insert Experiments
-- MOVED UP: Must be inserted before sensors because sensors now have a main_experiment column
INSERT INTO experiments (
    "id", "name", "abbreviation", "comment",
    "version",
    "start",
    "end"
)
VALUES
    ('00000000-0000-7000-8000-000000000301', 'Mont Terri Alpha', 'MTA', 'Initial temperature and pressure survey', 1,
     DATE '2024-01-15', DATE '2024-06-30'),
    ('00000000-0000-7000-8000-000000000302', 'Mont Terri Beta', NULL, 'Deep borehole displacement and pressure monitoring', 1,
     DATE '2024-07-01', DATE '2025-03-31'),
    -- No sensors: alice reads it through "Experiment Gamma/read" in docker/keycloak/realm/patch.local.json.
    ('00000000-0000-7000-8000-000000000303', 'Mont Terri Gamma', NULL, 'Planned rock creep observation', 1,
     DATE '2025-04-01', DATE '2025-12-31');


-- 4. Insert corresponding sample sensors
-- Note: 'code' mapped to 'das_sensor_alias'. Measurement specs are removed from this insert.
INSERT INTO sensors (
    id, das_sensor_alias, name, comment,
    x, y, z,
    active, main_experiment, version
)
VALUES
    ('00000000-0000-7000-8000-000000000201', 'TEMP-1', 'monteis-001', 'Air temperature sensor near ventilation intake',
     100, 200, 300, true, '00000000-0000-7000-8000-000000000301', 1),

    ('00000000-0000-7000-8000-000000000202', 'PRESS-1&2', 'monteis-002', 'Radial stress/pressure sensor',
     110, 210, 310, true, '00000000-0000-7000-8000-000000000301', 1),

    ('00000000-0000-7000-8000-000000000203', 'DISP-2', 'monteis-003', 'Displacement monitoring sensor',
     120, 220, 320, true, '00000000-0000-7000-8000-000000000302', 1),

    ('00000000-0000-7000-8000-000000000204', 'FLOW-2', 'monteis-004', 'Flow/volume monitoring sensor',
     130, 230, 330, true, '00000000-0000-7000-8000-000000000302', 1),

    ('00000000-0000-7000-8000-000000000205', 'FLOW-Admin', 'ADMIN', 'Admin-only flow sensor',
     140, 240, 340, true, NULL, 1);


-- 5. Insert Sensor Parameters
-- This maps the old measurement limits and formulas to the new child table.
-- Explicit ids (following the same 0400-series convention as formulas/types/sensors/experiments
-- below) rather than the DEFAULT uuidv7() - MeasurementQueryRepositoryIT looks these up by fixed
-- id, the same way every other seeded entity in this file is referenced.
INSERT INTO sensor_parameter (
    id, sensor_id, name, das_parameter_alias, type_id, unit, formula_id,
    lower_range_limit, upper_range_limit,
    notification_active, upper_alarm_limit, lower_alarm_limit,
    closely_monitored, upper_special_alarm_limit, lower_special_alarm_limit,
    active, version
)
-- das_parameter_alias is the DAS-side field name for the measurement itself (e.g. "temperature"),
-- not a repeat of the sensor's own das_sensor_alias - a real DAS device reports one or more named
-- measurements, and the alias here identifies which one, independent of the device's own name.
VALUES
    -- Param for TEMP-1: every monitoring setting filled in
    ('00000000-0000-7000-8000-000000000401', '00000000-0000-7000-8000-000000000201',
     'Temperature Param', 'temperature', '00000000-0000-7000-8000-000000000101', 'KELVIN',
     '00000000-0000-7000-8000-000000000001',
     -100.0, 200.0,
     true, 100.0, -50.0,
     true, 110.0, -60.0,
     true, 1),

    -- Param for PRESS-1&2: range limits and notifications, no close monitoring
    ('00000000-0000-7000-8000-000000000402', '00000000-0000-7000-8000-000000000202',
     'Pressure Param', 'pressure', '00000000-0000-7000-8000-000000000102', 'KILOGRAM',
     '00000000-0000-7000-8000-000000000002',
     0.0, 6000.0,
     true, 5000.0, 0.0,
     false, NULL, NULL,
     true, 1),

    -- Param for DISP-2: range limits only
    ('00000000-0000-7000-8000-000000000403', '00000000-0000-7000-8000-000000000203',
     'Displacement Param', 'displacement', '00000000-0000-7000-8000-000000000103', 'METER',
     '00000000-0000-7000-8000-000000000003',
     -100.0, 100.0,
     false, 50.0, -50.0,
     false, NULL, NULL,
     true, 1),

    -- Param for FLOW-2: range limits only
    ('00000000-0000-7000-8000-000000000404', '00000000-0000-7000-8000-000000000204',
     'Flow Param', 'flow', '00000000-0000-7000-8000-000000000104', 'SECONDS',
     '00000000-0000-7000-8000-000000000004',
     0.0, 2000.0,
     false, 1500.0, 0.0,
     false, NULL, NULL,
     true, 1),

    -- Param for ADMIN: range limits only
    ('00000000-0000-7000-8000-000000000405', '00000000-0000-7000-8000-000000000205',
     'Admin Flow Param', 'flow', '00000000-0000-7000-8000-000000000103', 'METER',
     '00000000-0000-7000-8000-000000000004',
     0.0, 2000.0,
     false, 1500.0, 0.0,
     false, NULL, NULL,
     true, 1);

-- PRESS-1&2 waits 6 hours for new data; its readings stop 2 days ago
UPDATE sensor_parameter
SET timeout = 21600
WHERE id = '00000000-0000-7000-8000-000000000402';


-- 6. Link Sensors to secondary Experiments (Many-to-Many)
INSERT INTO experiment_sensor (experiment_id, sensor_id)
VALUES
    -- Experiment 1 (Alpha) contains: TEMP-1 and PRESS-1&2
    ('00000000-0000-7000-8000-000000000301', '00000000-0000-7000-8000-000000000201'),
    ('00000000-0000-7000-8000-000000000301', '00000000-0000-7000-8000-000000000202'),

    -- Experiment 2 (Beta) contains: PRESS-1&2, DISP-2, and FLOW-2
    ('00000000-0000-7000-8000-000000000302', '00000000-0000-7000-8000-000000000202'),
    ('00000000-0000-7000-8000-000000000302', '00000000-0000-7000-8000-000000000203'),
    ('00000000-0000-7000-8000-000000000302', '00000000-0000-7000-8000-000000000204');

-- 6b. Experiment owners: alice (docker/keycloak/realm/patch.local.json) is a PI of Alpha.
INSERT INTO experiment_owner (experiment_id, user_id)
VALUES ('00000000-0000-7000-8000-000000000301', 'a11ce43c-8733-4a5e-a389-4760cbc21984');

-- 7. Bulk load-testing experiments. Unlike the
-- fixed sensors above, these IDs aren't referenced anywhere else, so they use
-- real generated uuidv7() values.
-- CHANGE THE NUMBER 6 BELOW TO GENERATE MORE OR FEWER EXPERIMENTS

INSERT INTO experiments (
    "name", "comment",
    "version",
    "start",
    "end"
)
SELECT
    'bulk-experiment-' || i,                               -- name
    'Auto-generated load testing experiment ' || i,   -- comment
    1,                                                -- version
    -- start
    CURRENT_DATE + (
                       CASE
                           WHEN i % 3 = 0 THEN -90                   -- past
                           WHEN i % 3 = 1 THEN -15                   -- started before today
                           ELSE 30                                   -- future
                           END
                       ) * INTERVAL '1 day',

    -- end
    CURRENT_DATE + (
                       CASE
                           WHEN i % 3 = 0 THEN -30                   -- ended in the past
                           WHEN i % 3 = 1 THEN 30                    -- ends in the future
                           ELSE 90                                   -- future
                           END
                       ) * INTERVAL '1 day'
FROM generate_series(1, 6) AS i;

-- FLOW-Admin (Sensor ID 5) is intentionally linked to no experiment —
-- only admins can see it.

-- 8. Bulk load-testing sensors
-- Generates sensors, their corresponding parameters, and links them to Experiment 1
WITH bulk_sensors AS (
INSERT INTO sensors (
    das_sensor_alias, name, comment,
    x, y, z,
    active, main_experiment, version
)
SELECT
    'BULK-' || i,                                      -- das_sensor_alias
    'bulk-sensor-' || i,                               -- name
    'Auto-generated load testing sensor ' || i,        -- comment
    random() * 100,                                    -- random x_local
    random() * 100,                                    -- random y_local
    random() * 100,                                    -- random z_local
    true,                                              -- active
    '00000000-0000-7000-8000-000000000301',            -- main_experiment (Alpha)
    1                                                  -- version
FROM generate_series(1, 10) AS i
    RETURNING id, das_sensor_alias
),
bulk_parameters AS (
INSERT INTO sensor_parameter (
    sensor_id, name, das_parameter_alias, type_id, unit, formula_id,
    upper_alarm_limit, lower_alarm_limit, active
)
SELECT
    id,
    'Bulk Param',
    'BULK-P1',
    '00000000-0000-7000-8000-000000000101',           -- type
    'METER',                                          -- unit
    '00000000-0000-7000-8000-000000000004',           -- formula_id (passthrough)
    100.0,                                            -- upper_alarm_bound
    -50.0,                                            -- lower_alarm_bound
    true
FROM bulk_sensors
    RETURNING id
    )
INSERT INTO experiment_sensor (experiment_id, sensor_id)
SELECT '00000000-0000-7000-8000-000000000301', id
FROM bulk_sensors;


-- Add a second parameter to BULK-1
INSERT INTO sensor_parameter (
    sensor_id,
    name,
    das_parameter_alias,
    type_id,
    unit,
    formula_id,
    upper_alarm_limit,
    lower_alarm_limit,
    active
)
SELECT
    id,
    'Bulk Param 2',
    'BULK-P2',
    '00000000-0000-7000-8000-000000000101',
    'METER',
    '00000000-0000-7000-8000-000000000004',
    200.0,
    -100.0,
    true
FROM sensors
WHERE das_sensor_alias = 'BULK-1';


-- -----------------------------------------------------------------------------
-- Sensor readings. They come after the metadata above: the foreign key on
-- sensor_reading.sensor_parameter_id needs the sensor_parameter rows to exist.
-- -----------------------------------------------------------------------------

-- TRUNCATE works fine on hypertables. The TRUNCATE ... CASCADE at the top already
-- empties sensor_reading through the foreign key; this one keeps the section
-- self-contained.
TRUNCATE TABLE sensor_reading;

-- sensor_parameter_id values below are the fixed ids of the matching sensor_parameter rows
-- further up in this file (same das_parameter_alias); the foreign key rejects an id that
-- does not exist there.
INSERT INTO sensor_reading (timestamp, das_key, sensor_parameter_id, raw_value, norm_value, version, status)
SELECT
    data.ts,
    data.das_key,
    data.sensor_parameter_id,
    data.raw_value,
    data.norm_value,
    0,
    CASE
        WHEN data.norm_value < data.lower_alarm_limit THEN 'TOO_LOW'::measurement_status
        WHEN data.norm_value > data.upper_alarm_limit THEN 'TOO_HIGH'::measurement_status
        ELSE 'CORRECT'::measurement_status
        END
FROM (
         SELECT
             gs.ts,
             s.das_key,
             s.sensor_parameter_id,
             s.lower_alarm_limit,
             s.upper_alarm_limit,
             round(((50 + 30 * sin(extract(epoch FROM gs.ts) / 3600.0 + s.phase_shift)))::numeric, 2) AS raw_value,
             round(((50 + 30 * sin(extract(epoch FROM gs.ts) / 3600.0 + s.phase_shift)) * 0.98)::numeric, 2) AS norm_value
         FROM generate_series(
                      now() - interval '365 days',
                      now(),
                      interval '5 minutes'
              ) AS gs(ts)
                  CROSS JOIN (VALUES
                                  ('SOL_EXPERTS__TEMP-1__temperature', 0.0, '00000000-0000-7000-8000-000000000401'::uuid, -50.0, 100.0),
                                  ('SOL_EXPERTS__PRESS-1&2__pressure', 2.1, '00000000-0000-7000-8000-000000000402'::uuid, 0.0, 5000.0),
                                  ('SOL_EXPERTS__FLOW-2__flow', 4.2, '00000000-0000-7000-8000-000000000404'::uuid, 0.0, 1500.0),
                                  ('SOL_EXPERTS__DISP-2__displacement', 3.7, '00000000-0000-7000-8000-000000000403'::uuid, -50.0, 50.0),
                                  ('SOL_EXPERTS__FLOW-Admin__flow', 5.8, '00000000-0000-7000-8000-000000000405'::uuid, 0.0, 1500.0)
         ) AS s(das_key, phase_shift, sensor_parameter_id, lower_alarm_limit, upper_alarm_limit)
     ) AS data
-- PRESS-1&2 delivered its last data 2 days ago
WHERE NOT (data.das_key = 'SOL_EXPERTS__PRESS-1&2__pressure' AND data.ts > now() - interval '2 days');

-- Bulk INSERT leaves the hypertable with no statistics, and autovacuum may not
-- reach it for a long time. Without stats the planner costs every path from
-- garbage, which is how a single-parameter range scan ends up picking a bitmap
-- scan plus a sort. ANALYZE on the hypertable propagates to all chunks.
ANALYZE sensor_reading;