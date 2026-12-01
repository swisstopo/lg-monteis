-- Generates test data for performance measurements (MON-250: A4.9, T6).
-- LOCAL ONLY. Not a Flyway location; never run it against AWS.
--
-- Creates :params sensors with one sensor parameter each (alias perf-<i>), assigns
-- them round-robin to all experiments and writes :rows readings, spread evenly over
-- the last :days days. Requires a database with the seed (db/seed) and without
-- earlier perf sensors; run it as a superuser. See db/perf/README.md.
--
--   psql -v params=500 -v days=10 -v rows=20000000 -f generate_readings.sql
--
-- The readings are written one day at a time, oldest first, each day in its own
-- transaction with a progress line. A day's foreign key checks run at the end of its
-- INSERT, so they do not pile up until the very end. If the script stops halfway,
-- the days written so far stay; start again on a fresh database.
\set ON_ERROR_STOP on

-- psql does not substitute variables inside the DO block below; pass them as settings.
SELECT set_config('perf.params', :'params', false),
       set_config('perf.days', :'days', false),
       set_config('perf.rows', :'rows', false);

BEGIN;

-- Type, unit and formula are taken from any parameter of the seed.
CREATE TEMP TABLE template ON COMMIT DROP AS
SELECT type_id, unit, formula_id FROM sensor_parameter LIMIT 1;

-- Kept for the whole session: the day-by-day inserts below need it.
CREATE TEMP TABLE perf_sensor AS
SELECT i, uuidv7() AS sensor_id, uuidv7() AS parameter_id
FROM generate_series(1, :params) AS i;

INSERT INTO sensors (id, name, x, y, z, das, das_sensor_alias)
SELECT sensor_id, 'perf-' || i, 0, 0, 0, 'SOL_EXPERTS', 'perf-' || i FROM perf_sensor;

INSERT INTO sensor_parameter (id, sensor_id, name, das_parameter_alias, type_id, unit, formula_id)
SELECT ps.parameter_id, ps.sensor_id, 'perf', 'value', t.type_id, t.unit, t.formula_id
FROM perf_sensor ps CROSS JOIN template t;

-- Round-robin: sensor i belongs to experiment number (i mod number of experiments).
INSERT INTO experiment_sensor (experiment_id, sensor_id)
SELECT e.id, ps.sensor_id
FROM perf_sensor ps
JOIN (SELECT id, row_number() OVER (ORDER BY id) - 1 AS nr, count(*) OVER () AS total
      FROM experiments) e ON e.nr = ps.i % e.total;

COMMIT;

-- Readings: per parameter rows / params values, step seconds apart, the newest at the
-- start of the loop. Value number k is k * step seconds old. Each loop pass writes one
-- day's worth of k, oldest first, so TimescaleDB fills one chunk after the other.
DO $$
DECLARE
    params    CONSTANT bigint      := current_setting('perf.params')::bigint;
    days      CONSTANT bigint      := current_setting('perf.days')::bigint;
    per_param CONSTANT bigint      := current_setting('perf.rows')::bigint / params;
    step      CONSTANT float8      := days * 86400.0 / per_param;
    per_day   CONSTANT bigint      := ceil(per_param::numeric / days);
    newest    CONSTANT timestamptz := clock_timestamp();
    k_high    bigint := per_param - 1;
    k_low     bigint;
    day       bigint := 0;
BEGIN
    WHILE k_high >= 0 LOOP
        k_low := greatest(k_high - per_day + 1, 0);

        INSERT INTO sensor_reading ("timestamp", das_key, raw_value, norm_value, version, status,
                                    sensor_parameter_id)
        SELECT newest - make_interval(secs => k * step),
               'SOL_EXPERTS__perf-' || ps.i || '__value',
               random(), random(), 0, 'correct', ps.parameter_id
        FROM generate_series(k_high, k_low, -1) AS k
        CROSS JOIN perf_sensor ps;

        COMMIT;
        day := day + 1;
        RAISE NOTICE 'day % of %: % readings written, % elapsed',
            day, days, (per_param - k_low) * params, date_trunc('second', clock_timestamp() - newest);
        k_high := k_low - 1;
    END LOOP;
END
$$;

ANALYZE sensors;
ANALYZE sensor_parameter;
ANALYZE experiment_sensor;
ANALYZE sensor_reading;

SELECT count(*) AS readings, min("timestamp"), max("timestamp") FROM sensor_reading;
