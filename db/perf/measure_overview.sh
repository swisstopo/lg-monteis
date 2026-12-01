#!/usr/bin/env bash
# Measures the overview query (MON-250: A4.9) as role core with an RLS context, for a
# caller without visible readings, with one experiment and with all experiments.
# LOCAL ONLY. See db/perf/README.md.
#
# Usage: measure_overview.sh <container> <db> <outdir> [runs]
#   EXTRA="SET LOCAL jit = off;" adds a statement after SET ROLE.
# Prints the first and the median execution time per variant; the full
# EXPLAIN (ANALYZE, BUFFERS) output of every run is written to <outdir>.
set -euo pipefail
CONTAINER=$1; DB=$2; OUT=$3; RUNS=${4:-5}
LIMIT=100
mkdir -p "$OUT"

# Current form (OverviewQueryRepository): newest LIMIT readings per visible parameter, then merged.
read -r -d '' Q_NEW <<SQL || true
SELECT recent_readings."timestamp", recent_readings.das_key, recent_readings.raw_value,
       recent_readings.norm_value, recent_readings.version, recent_readings.status, sensor_parameter.id
FROM sensor_parameter
CROSS JOIN LATERAL (
    SELECT sensor_reading_secured."timestamp", sensor_reading_secured.das_key,
           sensor_reading_secured.raw_value, sensor_reading_secured.norm_value,
           sensor_reading_secured.version, sensor_reading_secured.status
    FROM sensor_reading_secured
    WHERE sensor_reading_secured.sensor_parameter_id = sensor_parameter.id
    ORDER BY sensor_reading_secured."timestamp" DESC
    LIMIT $LIMIT) AS recent_readings
WHERE sensor_parameter.deleted_at IS NULL
ORDER BY recent_readings."timestamp" DESC
LIMIT $LIMIT
SQL

# Previous form (main before A4.9, plus the soft-delete filter): ORDER BY ... LIMIT over the whole view.
read -r -d '' Q_OLD <<SQL || true
SELECT sensor_reading_secured."timestamp", sensor_reading_secured.das_key, sensor_reading_secured.raw_value,
       sensor_reading_secured.norm_value, sensor_reading_secured.version, sensor_reading_secured.status,
       sensor_parameter.id
FROM sensor_reading_secured
JOIN sensor_parameter ON sensor_reading_secured.sensor_parameter_id = sensor_parameter.id
WHERE sensor_parameter.deleted_at IS NULL
ORDER BY sensor_reading_secured."timestamp" DESC
LIMIT $LIMIT
SQL

ONE_EXPERIMENT=$(docker exec "$CONTAINER" psql -U user -d "$DB" -Atc \
  "SELECT id FROM experiments WHERE name = 'bulk-experiment-1'")

run() { # name read_all ids query
  local name=$1 all=$2 ids=$3 query=$4 times=()
  for r in $(seq 1 "$RUNS"); do
    docker exec -i "$CONTAINER" psql -U user -d "$DB" -At > "$OUT/$name-$r.txt" <<SQL
BEGIN;
-- SET ROLE does not apply role settings such as jit = off; pass them with EXTRA.
SET LOCAL ROLE core;
${EXTRA:-}
SELECT set_config('app.read_all_experiments', '$all', true),
       set_config('app.read_experiment_ids', '$ids', true),
       set_config('app.write_all_experiments', 'false', true),
       set_config('app.write_experiment_ids', '', true);
EXPLAIN (ANALYZE, BUFFERS) $query;
COMMIT;
SQL
    times+=("$(grep -oP 'Execution Time: \K[0-9.]+' "$OUT/$name-$r.txt")")
  done
  local rows; rows=$(grep -m1 -oP '^Limit .*actual time=[0-9.]+\.\.[0-9.]+ rows=\K[0-9.]+' "$OUT/$name-1.txt" || echo "?")
  local median; median=$(printf '%s\n' "${times[@]}" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}')
  printf '%-14s first=%9s ms  median=%9s ms  rows=%s  runs=%s\n' "$name" "${times[0]}" "$median" "$rows" "${times[*]}"
}

for ctx in none one all; do
  case $ctx in
    none) all=false; ids='' ;;
    one)  all=false; ids=$ONE_EXPERIMENT ;;
    all)  all=true;  ids='' ;;
  esac
  run "new-$ctx" "$all" "$ids" "$Q_NEW"
  run "old-$ctx" "$all" "$ids" "$Q_OLD"
done
