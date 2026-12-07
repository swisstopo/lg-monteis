#!/usr/bin/env bash
# Benchmarks MeasurementQueryRepository.findPaged for the first page of the measurement table
# (100 rows, default sort, no filter) without fetchTrends: the page query
# (read-paths/measurements_page.sql) and the unfiltered row count (read-paths/measurements_count.sql),
# as findPaged sends them, one after the other in one read-only transaction as role core with an
# RLS context and jit = off, for a caller without visible readings, with one experiment and with
# all experiments. The time is measured by psql (\timing) on the real execution, planning
# included, not by EXPLAIN ANALYZE; the rows are fetched and discarded.
# LOCAL ONLY. See db/perf/README.md.
#
# Usage: measure_find_paged.sh <container> <db> [runs]
#   TIMEOUT=300s   statement_timeout per query
# Prints one line per caller: first run and median of the remaining runs, for page, count and the
# sum (= findPaged without trend).
set -euo pipefail
CONTAINER=$1; DB=$2; RUNS=${3:-5}
TIMEOUT=${TIMEOUT:-300s}
DIR=$(cd "$(dirname "$0")" && pwd)/read-paths

psql_su() { docker exec -i "$CONTAINER" psql -U user -d "$DB" -v ON_ERROR_STOP=1 -At "$@"; }

PAGE_SQL=$(grep -v '^--' "$DIR/measurements_page.sql")
COUNT_SQL=$(grep -v '^--' "$DIR/measurements_count.sql")
ONE_EXPERIMENT=$(psql_su -c "SELECT id FROM experiments WHERE name = 'bulk-experiment-1'")

median() { printf '%s\n' "$@" | sort -n | awk '{a[NR]=$1} END {if (NR) print a[int((NR+1)/2)]; else print "-"}'; }

once() { # read_all ids -> "page_ms count_ms" or "timeout"/"error"
  local all=$1 ids=$2 out
  out=$(docker exec -i "$CONTAINER" psql -U user -d "$DB" -At -v ON_ERROR_STOP=1 -v page_size=100 2>&1 <<SQL || true
BEGIN READ ONLY;
SET LOCAL ROLE core;
SET LOCAL jit = off;
SET LOCAL statement_timeout = '$TIMEOUT';
SELECT set_config('app.read_all_experiments', '$all', true),
       set_config('app.read_experiment_ids', '$ids', true),
       set_config('app.write_all_experiments', 'false', true),
       set_config('app.write_experiment_ids', '', true) \gset
\o /dev/null
\timing on
$PAGE_SQL
$COUNT_SQL
\timing off
\o
ROLLBACK;
SQL
)
  if grep -q 'statement timeout' <<<"$out"; then echo timeout; return; fi
  if grep -q 'ERROR' <<<"$out"; then echo "error: $(grep -m1 ERROR <<<"$out")" >&2; echo error; return; fi
  grep -oP 'Time: \K[0-9.]+' <<<"$out" | tr '\n' ' '
}

echo "findPaged without trend: first page, 100 rows, default sort; runs=$RUNS timeout=$TIMEOUT"
printf '%-12s %12s %12s %12s %12s %12s %12s\n' caller page-first page-median count-first count-median total-first total-median
for ctx in none one all; do
  case $ctx in
    none) all=false; ids='' ;;
    one)  all=false; ids=$ONE_EXPERIMENT ;;
    all)  all=true;  ids='' ;;
  esac
  pages=(); counts=(); totals=(); first=()
  for r in $(seq 1 "$RUNS"); do
    res=$(once "$all" "$ids")
    if [ "$res" = timeout ] || [ "$res" = error ]; then first=("$res" "-" "-"); break; fi
    read -r p c <<<"$res"
    t=$(awk -v a="$p" -v b="$c" 'BEGIN {printf "%.3f", a + b}')
    if [ "$r" = 1 ]; then first=("$p" "$c" "$t"); else pages+=("$p"); counts+=("$c"); totals+=("$t"); fi
  done
  printf '%-12s %12s %12s %12s %12s %12s %12s\n' "$ctx" \
    "${first[0]}" "$(median "${pages[@]}")" "${first[1]}" "$(median "${counts[@]}")" \
    "${first[2]}" "$(median "${totals[@]}")"
done
