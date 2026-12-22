-- Generates test data for performance measurements (MON-250: A4.9, T6).
-- LOCAL ONLY. Not a Flyway location; never run it against AWS.
--
-- Creates :params sensors with one sensor parameter each (alias perf-<i>), assigns
-- them round-robin to all experiments and writes readings over the last :days days.
-- :rows / :params sets the time grid per parameter (e.g. 720 per day = 2 minutes, the
-- fastest rate the DAS deliver today).
-- Requires a database with the seed (db/seed) and without earlier perf sensors; run
-- it as a superuser. See db/perf/README.md.
--
-- The readings look like a real series, so downsampling and aggregates can be checked
-- on a chart: a level per sensor, a daily and a yearly cycle, a slow drift, noise and
-- rare spikes beyond the alarm limits (status TOO_HIGH / TOO_LOW). Sensors measure
-- every grid step, every 3rd or every 30th (2 min / 6 min / 1 h on a 2-minute grid),
-- with +-10 s jitter, a one-day outage every 40 days, a one-week outage on every 10th
-- sensor and 0.01 % NULL norm_value (as after a failed reprocessing). Rate and gaps
-- mean fewer rows than :rows are written.
--
--   psql -v params=150 -v days=365 -v rows=39420000 -f generate_readings.sql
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
-- The series stays within level +-10 (cycles, drift, noise), so only spikes cross the limits.
CREATE TEMP TABLE perf_sensor AS
SELECT i, uuidv7() AS sensor_id, uuidv7() AS parameter_id,
       (ARRAY[1, 1, 3, 30])[i % 4 + 1] AS rate,
       10 + (i % 20) * 5 - 15          AS lower_limit,
       10 + (i % 20) * 5 + 15          AS upper_limit
FROM generate_series(1, :params) AS i;

INSERT INTO sensors (id, name, x, y, z, das, das_sensor_alias)
SELECT sensor_id, 'perf-' || i, 0, 0, 0, 'SOL_EXPERTS', 'perf-' || i FROM perf_sensor;

INSERT INTO sensor_parameter (id, sensor_id, name, das_parameter_alias, type_id, unit, formula_id,
                              lower_alarm_limit, upper_alarm_limit)
SELECT ps.parameter_id, ps.sensor_id, 'perf', 'value', t.type_id, t.unit, t.formula_id,
       ps.lower_limit, ps.upper_limit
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
        SELECT t.ts,
               'SOL_EXPERTS__perf-' || ps.i || '__value',
               v.val,
               v.norm,
               0,
               (CASE WHEN v.norm IS NULL          THEN NULL
                     WHEN v.norm > ps.upper_limit THEN 'TOO_HIGH'
                     WHEN v.norm < ps.lower_limit THEN 'TOO_LOW'
                     ELSE 'CORRECT' END)::measurement_status,
               ps.parameter_id
        FROM generate_series(k_high, k_low, -1) AS k
        CROSS JOIN perf_sensor ps
        CROSS JOIN LATERAL (
            SELECT newest - make_interval(secs => k * step + (random() - 0.5) * 20) AS ts,
                   k * step / 86400.0 AS age_days) t
        CROSS JOIN LATERAL (
            SELECT 10 + (ps.i % 20) * 5                                                   -- level
                   + (1 + ps.i % 3) * sin(2 * pi() * extract(epoch FROM t.ts) / 86400 + ps.i) -- daily
                   + 3 * sin(2 * pi() * extract(epoch FROM t.ts) / 31557600)              -- yearly
                   - (ps.i % 5) * t.age_days / 365.0                                      -- drift
                   + (random() - 0.5) * 0.4                                               -- noise
                   + CASE WHEN random() < 0.0002                                          -- spike
                          THEN (CASE WHEN random() < 0.5 THEN -1 ELSE 1 END) * (15 + random() * 10)
                          ELSE 0 END AS val) v0
        CROSS JOIN LATERAL (
            SELECT v0.val, CASE WHEN random() < 0.0001 THEN NULL ELSE v0.val END AS norm) v
        WHERE k % ps.rate = 0
          AND (floor(t.age_days)::bigint + ps.i) % 40 <> 0
          AND NOT (ps.i % 10 = 0 AND t.age_days BETWEEN 100 AND 107);

        COMMIT;
        day := day + 1;
        RAISE NOTICE 'day % of % written, % elapsed',
            day, days, date_trunc('second', clock_timestamp() - newest);
        k_high := k_low - 1;
    END LOOP;
END
$$;

ANALYZE sensors;
ANALYZE sensor_parameter;
ANALYZE experiment_sensor;
ANALYZE sensor_reading;

SELECT count(*) AS readings, min("timestamp"), max("timestamp") FROM sensor_reading;
