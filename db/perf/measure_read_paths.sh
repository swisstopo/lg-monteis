#!/usr/bin/env bash
# Measures the read paths of core on sensor_reading (MON-250: T6) as role core with an RLS context,
# for the read paths the webapp uses: measurement table (first page, sorted by newest measurement
# in both directions, filtered on newest measurement with its row count, trend), CSV export,
# sensor detail and chart (10 days as the webapp proposes, whole range, the parameter with the
# das_key of its newest reading). Chart and trend are downsampled as in core: the chart bucket is
# the one ChartResolution picks for the range, its bounds are widened to whole buckets, the trend
# averages per hour. The measured parameter is a perf sensor with the fastest rate (2 minutes, see
# generate_readings.sql). core reads sensor_reading only through sensor_parameter. The SQL
# in read-paths/ is the SQL jOOQ generates, taken from the IT log, with the values replaced by
# psql variables. The unfiltered row count reads no readings and is not measured.
# LOCAL ONLY. See db/perf/README.md.
#
# Usage: measure_read_paths.sh <container> <db> <outdir> [runs]
#   COLD=1         restarts the database before the first run of every query (empties
#                  shared_buffers; the operating system's page cache stays)
#   TIMEOUT=300s   statement_timeout per query
#   ONLY=<regex>   measures only the queries whose name (as printed) matches, e.g.
#                  ONLY='oldest|stale|export|sensor-detail|chart-10d'
# Prints one line per query and caller: first run, median of the remaining runs, rows.
# The full EXPLAIN (ANALYZE, BUFFERS) output of every run is written to <outdir>.
set -euo pipefail
CONTAINER=$1; DB=$2; OUT=$3; RUNS=${4:-5}
COLD=${COLD:-0}; TIMEOUT=${TIMEOUT:-300s}; ONLY=${ONLY:-}
DIR=$(cd "$(dirname "$0")" && pwd)/read-paths
mkdir -p "$OUT"

psql_su() { docker exec -i "$CONTAINER" psql -U user -d "$DB" -v ON_ERROR_STOP=1 -At "$@"; }

wait_ready() {
  until docker exec "$CONTAINER" pg_isready -U user -d "$DB" -q; do sleep 1; done
}

ONE_EXPERIMENT=$(psql_su -c "SELECT id FROM experiments WHERE name = 'bulk-experiment-1'")
# A parameter of that experiment: visible with one experiment and with all experiments. A perf
# sensor that measures every grid step (perf-<i> with i % 4 in (0, 1)), so the most readings.
PARAM_ID=$(psql_su -c "SELECT sp.id FROM sensor_parameter sp JOIN sensors s ON s.id = sp.sensor_id
                       JOIN experiment_sensor es ON es.sensor_id = sp.sensor_id
                       WHERE es.experiment_id = '$ONE_EXPERIMENT' AND s.name LIKE 'perf-%'
                         AND substring(s.name FROM 6)::int % 4 IN (0, 1)
                       ORDER BY sp.id LIMIT 1")
SENSOR_ID=$(psql_su -c "SELECT sensor_id FROM sensor_parameter WHERE id = '$PARAM_ID'")
# Parameters of the first page of the measurement table (default sort), per caller.
ids_all=$(psql_su -c "SELECT string_agg(quote_literal(id), ', ') FROM (SELECT id FROM sensor_parameter
                      WHERE deleted_at IS NULL ORDER BY sensor_id, id LIMIT 100) p")
ids_one=$(psql_su -c "SELECT string_agg(quote_literal(id), ', ') FROM (SELECT sp.id FROM sensor_parameter sp
                      JOIN experiment_sensor es ON es.sensor_id = sp.sensor_id
                      WHERE es.experiment_id = '$ONE_EXPERIMENT' AND sp.deleted_at IS NULL
                      ORDER BY sp.sensor_id, sp.id LIMIT 100) p")
# Fixed points in time, as jOOQ binds them. "Now" is the newest reading plus one second, so the
# generated data looks like live operation however long ago it was generated: now - 4 days
# (trend), now - 10 days (the chart range the webapp proposes), the oldest reading (longest chart
# range) and the day of "now" (date filter "newest measurement before today", the parameters that
# went silent).
NOW=$(psql_su -c "SELECT (max(\"timestamp\") + interval '1 second')::text FROM sensor_reading")
NOW_4D=$(psql_su -c "SELECT date_bin('1 hour', '$NOW'::timestamptz - interval '4 days', '2000-01-03Z')::text")
NOW_10D=$(psql_su -c "SELECT ('$NOW'::timestamptz - interval '10 days')::text")
TODAY=$(psql_su -c "SELECT ('$NOW'::timestamptz)::date::text")
OLDEST=$(psql_su -c "SELECT (min(\"timestamp\") - interval '1 second')::text FROM sensor_reading")

# Bucket and bounds of a chart from $1 to $2, as ChartResolution.bucketFor and
# MeasurementQueryRepository.bucketFloor / bucketCeil compute them: "bucket|from|to".
chart_args() {
  psql_su -F '|' <<SQL
WITH t AS (SELECT extract(epoch FROM '$2'::timestamptz - '$1'::timestamptz) / 1500 AS secs),
b AS (SELECT make_interval(secs => coalesce(
        (SELECT s FROM unnest(ARRAY[60, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400]) s
         WHERE s >= t.secs ORDER BY s LIMIT 1),
        ceil(t.secs / 86400) * 86400)) AS iv FROM t),
f AS (SELECT iv, date_bin(iv, '$1'::timestamptz, '2000-01-03Z') AS lo, date_bin(iv, '$2'::timestamptz, '2000-01-03Z') AS hi FROM b)
SELECT iv, lo, CASE WHEN hi = '$2'::timestamptz THEN hi ELSE hi + iv END FROM f;
SQL
}
IFS='|' read -r C10_BUCKET C10_FROM C10_TO <<< "$(chart_args "$NOW_10D" "$NOW")"
IFS='|' read -r CALL_BUCKET CALL_FROM CALL_TO <<< "$(chart_args "$OLDEST" "$NOW")"

run() { # name file read_all ids param_ids [chart_from chart_to bucket]
  local name=$1 file=$2 all=$3 ids=$4 param_ids=$5 chart_from=${6:-$C10_FROM} chart_to=${7:-$C10_TO}
  local bucket=${8:-$C10_BUCKET} times=() rows
  if [ -n "$ONLY" ] && ! [[ $name =~ $ONLY ]]; then return; fi
  local sql; sql=$(grep -v '^--' "$DIR/$file")
  for r in $(seq 1 "$RUNS"); do
    if [ "$COLD" = 1 ] && [ "$r" = 1 ]; then docker restart "$CONTAINER" > /dev/null; wait_ready; fi
    docker exec -i "$CONTAINER" psql -U user -d "$DB" -At \
      -v page_size=100 -v param_id="$PARAM_ID" -v sensor_id="$SENSOR_ID" -v "param_ids=$param_ids" \
      -v stale_before="$TODAY" \
      -v trend_from="$NOW_4D" -v chart_from="$chart_from" -v chart_to="$chart_to" -v bucket="$bucket" \
      > "$OUT/$name-$r.txt" 2>&1 <<SQL || true
BEGIN;
SET LOCAL ROLE core;
SET LOCAL jit = off;
SET LOCAL statement_timeout = '$TIMEOUT';
SELECT set_config('app.read_all_experiments', '$all', true),
       set_config('app.read_experiment_ids', '$ids', true),
       set_config('app.write_all_experiments', 'false', true),
       set_config('app.write_experiment_ids', '', true);
EXPLAIN (ANALYZE, BUFFERS) $sql
COMMIT;
SQL
    local t; t=$(grep -oP 'Execution Time: \K[0-9.]+' "$OUT/$name-$r.txt" || true)
    if [ -z "$t" ]; then
      if grep -q 'statement timeout' "$OUT/$name-$r.txt"; then t=">${TIMEOUT}"; else t="error"; fi
    fi
    times+=("$t")
    [ "$t" = ">${TIMEOUT}" ] && break
  done
  # Actual rows of the top plan node (not the planner's estimate in the cost part).
  rows=$(grep -m1 -oP 'actual time=[0-9.]+\.\.[0-9.]+ rows=\K[0-9]+' "$OUT/$name-1.txt" || true)
  local median="-"
  if [ "${#times[@]}" -gt 1 ]; then
    median=$(printf '%s\n' "${times[@]:1}" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}')
  fi
  printf '%-34s first=%10s ms  median=%10s ms  rows=%s\n' "$name" "${times[0]}" "$median" "${rows:-?}"
}

echo "cold=$COLD runs=$RUNS parameter=$PARAM_ID now=$NOW"
echo "chart-10d bucket=$C10_BUCKET  chart-all bucket=$CALL_BUCKET"
for ctx in none one all; do
  case $ctx in
    none) all=false; ids='';              page_ids=$ids_one ;;
    one)  all=false; ids=$ONE_EXPERIMENT; page_ids=$ids_one ;;
    all)  all=true;  ids='';              page_ids=$ids_all ;;
  esac
  run "measurements-page-$ctx"        measurements_page.sql        "$all" "$ids" "$page_ids"
  run "measurements-page-newest-$ctx" measurements_page_newest.sql "$all" "$ids" "$page_ids"
  run "measurements-page-oldest-$ctx" measurements_page_oldest.sql "$all" "$ids" "$page_ids"
  run "measurements-page-stale-$ctx"  measurements_page_stale.sql  "$all" "$ids" "$page_ids"
  run "measurements-count-stale-$ctx" measurements_count_stale.sql "$all" "$ids" "$page_ids"
  run "measurements-trend-$ctx"       measurements_trend.sql       "$all" "$ids" "$page_ids"
  run "measurements-export-$ctx"      measurements_export.sql      "$all" "$ids" "$page_ids"
  run "sensor-detail-$ctx"            sensor_detail.sql            "$all" "$ids" "$page_ids"
  run "chart-10d-$ctx"                chart.sql                    "$all" "$ids" "$page_ids" "$C10_FROM" "$C10_TO" "$C10_BUCKET"
  run "chart-all-$ctx"                chart.sql                    "$all" "$ids" "$page_ids" "$CALL_FROM" "$CALL_TO" "$CALL_BUCKET"
  run "chart-parameter-$ctx"          chart_parameter.sql          "$all" "$ids" "$page_ids"
done
