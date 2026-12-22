-- Verifies the continuous aggregate behaviour the ADR "Continuous Aggregates für Chart und Trend"
-- relies on (TimescaleDB invalidation engine). LOCAL ONLY, on the perf data (generate_readings.sql);
-- run as the superuser. See db/perf/README.md.
--
--   docker cp db/perf/verify_cagg_invalidation.sql timescale-db:/tmp/
--   docker exec timescale-db psql -U user -d monteis -f /tmp/verify_cagg_invalidation.sql
--
-- Prints one PASS or FAIL line per check. A FAIL means TimescaleDB behaves differently from what the
-- ADR assumes (e.g. after an upgrade) and the ADR needs a second look.
--
--   1  A refresh policy does not recompute an update older than its start_offset; an explicit
--      refresh_continuous_aggregate over the range does.
--   2  Real-time aggregation does not show an update to an already materialized bucket.
--   3  Hierarchy (1d on 1h): refreshing 1d before 1h keeps 1d stale; bottom-up makes it correct.
--   4  A retention policy on 1h writes invalidations for the dropped range, and the next refresh of
--      1d over that range deletes the daily values.
--
-- The checks insert marker readings (raw_value -424242) into one perf parameter and delete them at
-- the end; aggregates, policies and jobs are test_verify_* objects, dropped at the end. Leftovers of
-- an aborted run are removed at the start.
\set ON_ERROR_STOP on
\set QUIET on
\pset footer off

DELETE FROM sensor_reading WHERE raw_value = -424242;
DROP MATERIALIZED VIEW IF EXISTS test_verify_1d;
DROP MATERIALIZED VIEW IF EXISTS test_verify_1h;

SELECT p.id AS pid, 'SOL_EXPERTS__' || s.das_sensor_alias || '__' || p.das_parameter_alias AS das_key
FROM sensor_parameter p JOIN sensors s ON s.id = p.sensor_id
WHERE s.name = 'perf-1' \gset
-- An hour and a day well in the past, relative to the newest reading of the parameter.
SELECT date_bin('1 hour', max("timestamp") - interval '200 days', '2000-01-03Z') AS old_hour,
       date_bin('1 day', max("timestamp") - interval '200 days', '2000-01-03Z') AS old_day
FROM sensor_reading WHERE sensor_parameter_id = :'pid' \gset

-- :n makes each marker's timestamp unique
\set marker 'INSERT INTO sensor_reading ("timestamp", das_key, raw_value, norm_value, version, status, sensor_parameter_id) VALUES (:''old_hour''::timestamptz + interval ''17 minutes 0.123457 seconds'' + :n * interval ''1 second'', :''das_key'', -424242, 1000000, 0, ''TOO_HIGH'', :''pid'')'
\set h1marker 'SELECT coalesce(max(max_norm), 0) >= 1000000 AS has_marker FROM test_verify_1h WHERE sensor_parameter_id = :''pid'' AND bucket = :''old_hour'''
\set d1count 'SELECT coalesce(max(count_norm), 0) AS cnt FROM test_verify_1d WHERE sensor_parameter_id = :''pid'' AND bucket = :''old_day'''
\set d1rows 'SELECT count(*) AS cnt FROM test_verify_1d WHERE bucket >= :''old_day''::timestamptz - interval ''10 days'' AND bucket < :''old_day''::timestamptz + interval ''10 days'''

SET ROLE monteis;
CREATE MATERIALIZED VIEW test_verify_1h WITH (timescaledb.continuous) AS
SELECT sensor_parameter_id, time_bucket('1 hour', "timestamp") AS bucket,
       sum(norm_value) AS sum_norm, count(norm_value) AS count_norm, max(norm_value) AS max_norm
FROM sensor_reading WHERE sensor_parameter_id IS NOT NULL
GROUP BY sensor_parameter_id, time_bucket('1 hour', "timestamp")
WITH NO DATA;
ALTER MATERIALIZED VIEW test_verify_1h SET (timescaledb.materialized_only = false);
CREATE MATERIALIZED VIEW test_verify_1d WITH (timescaledb.continuous) AS
SELECT sensor_parameter_id, time_bucket('1 day', bucket) AS bucket,
       sum(sum_norm) AS sum_norm, sum(count_norm) AS count_norm, max(max_norm) AS max_norm
FROM test_verify_1h
GROUP BY sensor_parameter_id, time_bucket('1 day', bucket)
WITH NO DATA;
\echo 'filling the test aggregates (about 20 s on one year of perf data) ...'
CALL refresh_continuous_aggregate('test_verify_1h', NULL, date_trunc('day', now()));
CALL refresh_continuous_aggregate('test_verify_1d', NULL, date_trunc('day', now()));
SELECT add_continuous_aggregate_policy('test_verify_1h', start_offset => interval '30 days',
         end_offset => interval '1 hour', schedule_interval => interval '1 hour') AS refresh_job \gset
RESET ROLE;

-- 1 and 2: an update older than the policy window
\set n 1
:marker;
:h1marker \gset c2_
SET ROLE monteis; CALL run_job(:refresh_job); RESET ROLE;
:h1marker \gset c1a_
SET ROLE monteis;
CALL refresh_continuous_aggregate('test_verify_1h', :'old_hour', :'old_hour'::timestamptz + interval '1 hour');
RESET ROLE;
:h1marker \gset c1b_
SELECT NOT :'c2_has_marker'::boolean AS ok \gset
\if :ok
  \echo 'PASS 2 real-time aggregation does not show an update to a materialized bucket'
\else
  \echo 'FAIL 2 real-time aggregation showed an update to a materialized bucket'
\endif
SELECT NOT :'c1a_has_marker'::boolean AND :'c1b_has_marker'::boolean AS ok \gset
\if :ok
  \echo 'PASS 1 the policy skips an update older than start_offset, an explicit refresh applies it'
\else
  \echo 'FAIL 1 marker in 1h after the policy:' :c1a_has_marker ', after the explicit refresh:' :c1b_has_marker
\endif

-- 3: hierarchy order, counted on the daily bucket (both levels first absorb marker 1)
SET ROLE monteis;
CALL refresh_continuous_aggregate('test_verify_1d', :'old_day', :'old_day'::timestamptz + interval '1 day');
RESET ROLE;
:d1count \gset before_
\set n 2
:marker;
SET ROLE monteis;
CALL refresh_continuous_aggregate('test_verify_1d', :'old_day', :'old_day'::timestamptz + interval '1 day');
RESET ROLE;
:d1count \gset mid_
SET ROLE monteis;
CALL refresh_continuous_aggregate('test_verify_1h', :'old_day', :'old_day'::timestamptz + interval '1 day');
CALL refresh_continuous_aggregate('test_verify_1d', :'old_day', :'old_day'::timestamptz + interval '1 day');
RESET ROLE;
:d1count \gset end_
SELECT :mid_cnt = :before_cnt AND :end_cnt = :before_cnt + 1 AS ok \gset
\if :ok
  \echo 'PASS 3 hierarchy: 1d refreshed before 1h stays stale, bottom-up makes it correct'
\else
  \echo 'FAIL 3 readings in the daily bucket before:' :before_cnt ', after 1d first:' :mid_cnt ', after bottom-up:' :end_cnt
\endif

-- 4: a retention policy on the lower level leaves invalidations that wipe the upper level
SELECT mat_hypertable_id AS mat_1h FROM _timescaledb_catalog.continuous_agg WHERE user_view_name = 'test_verify_1h' \gset
:d1rows \gset d1before_
SET ROLE monteis;
SELECT add_retention_policy('test_verify_1h', drop_after => interval '60 days') AS retention_job \gset
CALL run_job(:retention_job);
RESET ROLE;
SELECT count(*) > 0 AS logged FROM _timescaledb_catalog.continuous_aggs_hypertable_invalidation_log
WHERE hypertable_id = :mat_1h \gset
SET ROLE monteis;
CALL refresh_continuous_aggregate('test_verify_1d', :'old_day'::timestamptz - interval '10 days', :'old_day'::timestamptz + interval '10 days');
RESET ROLE;
:d1rows \gset d1after_
SELECT :'logged'::boolean AND :d1before_cnt > 0 AND :d1after_cnt = 0 AS ok \gset
\if :ok
  \echo 'PASS 4 retention on 1h logs invalidations, the next 1d refresh over the range deleted' :d1before_cnt 'daily rows'
\else
  \echo 'FAIL 4 invalidations logged:' :logged ', daily rows before:' :d1before_cnt ', after:' :d1after_cnt
\endif

-- clean up
DELETE FROM sensor_reading WHERE raw_value = -424242;
SET ROLE monteis;
DROP MATERIALIZED VIEW test_verify_1d;
DROP MATERIALIZED VIEW test_verify_1h;
RESET ROLE;
\echo 'done, test aggregates, policies and marker readings removed'
