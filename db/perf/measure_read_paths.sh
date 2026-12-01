#!/usr/bin/env bash
# Measures the read paths of core on sensor_reading_secured (MON-250: T6) as role core with an
# RLS context: overview, measurement table (page, page sorted by newest measurement, count,
# trend) and chart (7 days, whole range, das_key). The SQL in read-paths/ is the SQL jOOQ
# generates, taken from the IT log, with the values replaced by psql variables.
# LOCAL ONLY. See db/perf/README.md.
#
# Usage: measure_read_paths.sh <container> <db> <outdir> [runs]
#   BARRIER=on     measures with security_barrier switched on (restored to off afterwards)
#   COLD=1         restarts the database before the first run of every query (empties
#                  shared_buffers; the operating system's page cache stays)
#   TIMEOUT=300s   statement_timeout per query
# Prints one line per query and caller: first run, median of the remaining runs, rows.
# The full EXPLAIN (ANALYZE, BUFFERS) output of every run is written to <outdir>.
set -euo pipefail
CONTAINER=$1; DB=$2; OUT=$3; RUNS=${4:-5}
BARRIER=${BARRIER:-off}; COLD=${COLD:-0}; TIMEOUT=${TIMEOUT:-300s}
DIR=$(cd "$(dirname "$0")" && pwd)/read-paths
mkdir -p "$OUT"

psql_su() { docker exec -i "$CONTAINER" psql -U user -d "$DB" -v ON_ERROR_STOP=1 -At "$@"; }

wait_ready() {
  until docker exec "$CONTAINER" pg_isready -U user -d "$DB" -q; do sleep 1; done
}

if [ "$BARRIER" = on ]; then
  psql_su -c "ALTER VIEW sensor_reading_secured SET (security_barrier = true)" > /dev/null
  trap 'psql_su -c "ALTER VIEW sensor_reading_secured RESET (security_barrier)" > /dev/null' EXIT
fi

ONE_EXPERIMENT=$(psql_su -c "SELECT id FROM experiments WHERE name = 'bulk-experiment-1'")
# A parameter of that experiment: visible with one experiment and with all experiments.
PARAM_ID=$(psql_su -c "SELECT sp.id FROM sensor_parameter sp JOIN experiment_sensor es ON es.sensor_id = sp.sensor_id
                       WHERE es.experiment_id = '$ONE_EXPERIMENT' ORDER BY sp.id LIMIT 1")
# Parameters of the first page of the measurement table (default sort), per caller.
ids_all=$(psql_su -c "SELECT string_agg(quote_literal(id), ', ') FROM (SELECT id FROM sensor_parameter
                      WHERE deleted_at IS NULL ORDER BY sensor_id, id LIMIT 100) p")
ids_one=$(psql_su -c "SELECT string_agg(quote_literal(id), ', ') FROM (SELECT sp.id FROM sensor_parameter sp
                      JOIN experiment_sensor es ON es.sensor_id = sp.sensor_id
                      WHERE es.experiment_id = '$ONE_EXPERIMENT' AND sp.deleted_at IS NULL
                      ORDER BY sp.sensor_id, sp.id LIMIT 100) p")
# Fixed points in time, as jOOQ binds them: now, now - 4 days (trend), now - 7 days and the
# oldest reading (chart ranges).
NOW=$(psql_su -c "SELECT now()::text")
NOW_4D=$(psql_su -c "SELECT (now() - interval '4 days')::text")
NOW_7D=$(psql_su -c "SELECT (now() - interval '7 days')::text")
OLDEST=$(psql_su -c "SELECT (min(\"timestamp\") - interval '1 second')::text FROM sensor_reading")

run() { # name file read_all ids param_ids [chart_from]
  local name=$1 file=$2 all=$3 ids=$4 param_ids=$5 chart_from=${6:-$NOW_7D} times=() rows
  local sql; sql=$(grep -v '^--' "$DIR/$file")
  for r in $(seq 1 "$RUNS"); do
    if [ "$COLD" = 1 ] && [ "$r" = 1 ]; then docker restart "$CONTAINER" > /dev/null; wait_ready; fi
    docker exec -i "$CONTAINER" psql -U user -d "$DB" -At \
      -v limit=100 -v page_size=100 -v param_id="$PARAM_ID" -v "param_ids=$param_ids" \
      -v trend_from="$NOW_4D" -v chart_from="$chart_from" -v chart_to="$NOW" \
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

echo "security_barrier=$BARRIER cold=$COLD runs=$RUNS parameter=$PARAM_ID now=$NOW"
for ctx in none one all; do
  case $ctx in
    none) all=false; ids='';              page_ids=$ids_one ;;
    one)  all=false; ids=$ONE_EXPERIMENT; page_ids=$ids_one ;;
    all)  all=true;  ids='';              page_ids=$ids_all ;;
  esac
  run "overview-$ctx"                 overview.sql                 "$all" "$ids" "$page_ids"
  run "measurements-page-$ctx"        measurements_page.sql        "$all" "$ids" "$page_ids"
  run "measurements-page-newest-$ctx" measurements_page_newest.sql "$all" "$ids" "$page_ids"
  run "measurements-count-$ctx"       measurements_count.sql       "$all" "$ids" "$page_ids"
  run "measurements-trend-$ctx"       measurements_trend.sql       "$all" "$ids" "$page_ids"
  run "chart-7d-$ctx"                 chart.sql                    "$all" "$ids" "$page_ids" "$NOW_7D"
  run "chart-all-$ctx"                chart.sql                    "$all" "$ids" "$page_ids" "$OLDEST"
  run "chart-das-key-$ctx"            chart_das_key.sql            "$all" "$ids" "$page_ids"
done
