#!/usr/bin/env bash
# Measures the read paths of core end to end over its REST API (MON-250: T6): the same paths as
# measure_read_paths.sh, but including the RLS context, jOOQ, JSON or CSV serialisation and the
# transfer, which EXPLAIN does not see. Needs core running locally against the database with the
# generated readings (db/perf/README.md) and Keycloak with the local realm.
# LOCAL ONLY. See db/perf/README.md.
#
# Usage: measure_rest.sh <container> <db> [runs]
#   BARRIER=on     measures with security_barrier switched on (restored to off afterwards)
#   CORE=http://localhost:8080  KEYCLOAK=http://localhost:8081/auth
#   MAX_TIME=330   curl timeout per request in seconds
#   ONLY=<regex>   measures only the requests whose name (as printed) matches, e.g. ONLY='^(page|export|sensor)'
# Callers: basis-user (no visible readings), bob (one experiment), admin-user (all experiments).
# Prints one line per request and caller: first run, median of the remaining runs, bytes, status.
set -euo pipefail
CONTAINER=$1; DB=$2; RUNS=${3:-5}
BARRIER=${BARRIER:-off}; MAX_TIME=${MAX_TIME:-330}; ONLY=${ONLY:-}
CORE=${CORE:-http://localhost:8080}; KEYCLOAK=${KEYCLOAK:-http://localhost:8081/auth}

psql_su() { docker exec -i "$CONTAINER" psql -U user -d "$DB" -v ON_ERROR_STOP=1 -At "$@"; }

if [ "$BARRIER" = on ]; then
  psql_su -c "ALTER VIEW sensor_reading_secured SET (security_barrier = true)" > /dev/null
  trap 'psql_su -c "ALTER VIEW sensor_reading_secured RESET (security_barrier)" > /dev/null' EXIT
fi

# A generated parameter of bob's experiment (Keycloak group "Experiment Beta/read", experiment
# ...0302 of the seed): visible to bob and to admin-user.
PARAM_ID=$(psql_su -c "SELECT sp.id FROM sensor_parameter sp
                       JOIN experiment_sensor es ON es.sensor_id = sp.sensor_id
                       JOIN sensors s ON s.id = sp.sensor_id
                       WHERE es.experiment_id = '00000000-0000-7000-8000-000000000302'
                         AND s.name LIKE 'perf-%' ORDER BY sp.id LIMIT 1")
SENSOR_ID=$(psql_su -c "SELECT sensor_id FROM sensor_parameter WHERE id = '$PARAM_ID'")
# core takes "now" from its clock (trend, @PastOrPresent); the chart and the date filter use the
# newest reading, like measure_read_paths.sh.
NEWEST=$(psql_su -c "SELECT to_char(max(\"timestamp\") + interval '1 second', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM sensor_reading")
FROM_10D=$(psql_su -c "SELECT to_char(max(\"timestamp\") - interval '10 days', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM sensor_reading")
OLDEST=$(psql_su -c "SELECT to_char(min(\"timestamp\") - interval '1 second', 'YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"') FROM sensor_reading")
TODAY=${NEWEST%%T*}

token() { # user; the local test users have their name as password
  curl -sf "$KEYCLOAK/realms/monteis/protocol/openid-connect/token" \
    --data-urlencode grant_type=password --data-urlencode client_id=monteis-spa \
    --data-urlencode "username=$1" --data-urlencode "password=$1" \
    | python3 -I -c 'import json, sys; print(json.load(sys.stdin)["access_token"])'
}

run() { # name user path [curl -G --data-urlencode arguments ...]
  local name=$1 user=$2 path=$3; shift 3
  if [ -n "$ONLY" ] && ! [[ $name =~ $ONLY ]]; then return; fi
  local times=() bytes status out
  for r in $(seq 1 "$RUNS"); do
    # A fresh token per request: a run with security_barrier can outlast the token's lifetime.
    local tok; tok=$(token "$user")
    out=$(curl -s -o /dev/null -G --max-time "$MAX_TIME" -H "Authorization: Bearer $tok" \
      -w '%{time_total} %{size_download} %{http_code}' "$CORE$path" "$@" || true)
    read -r t bytes status <<< "$out"
    if [ "$status" = 000 ]; then t=">${MAX_TIME}s"; else t=$(awk "BEGIN {printf \"%.0f\", $t * 1000}"); fi
    times+=("$t")
    [ "$t" = ">${MAX_TIME}s" ] && break
  done
  local median="-"
  if [ "${#times[@]}" -gt 1 ]; then
    median=$(printf '%s\n' "${times[@]:1}" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}')
  fi
  printf '%-30s first=%9s ms  median=%9s ms  bytes=%11s  status=%s\n' \
    "$name" "${times[0]}" "$median" "$bytes" "$status"
}

echo "security_barrier=$BARRIER runs=$RUNS parameter=$PARAM_ID sensor=$SENSOR_ID newest=$NEWEST"
for ctx in none one all; do
  case $ctx in
    none) user=basis-user ;;
    one)  user=bob ;;
    all)  user=admin-user ;;
  esac
  page=(--data-urlencode startRow=0 --data-urlencode endRow=100)
  run "page-$ctx"           $user /api/measurements "${page[@]}"
  run "page-newest-$ctx"    $user /api/measurements "${page[@]}" \
    --data-urlencode 'sortModel=[{"colId":"newestMeasurement","sort":"desc"}]'
  run "page-oldest-$ctx"    $user /api/measurements "${page[@]}" \
    --data-urlencode 'sortModel=[{"colId":"newestMeasurement","sort":"asc"}]'
  run "page-stale-$ctx"     $user /api/measurements "${page[@]}" --data-urlencode \
    "filterModel={\"newestMeasurement\":{\"filterType\":\"date\",\"type\":\"lessThan\",\"dateFrom\":\"$TODAY\"}}"
  run "export-$ctx"         $user /api/measurements/csv
  run "sensor-detail-$ctx"  $user "/api/measurements/sensors/$SENSOR_ID"
  run "chart-10d-$ctx"      $user /api/measurements/charts/data \
    --data-urlencode "id=$PARAM_ID" --data-urlencode "from=$FROM_10D" --data-urlencode "to=$NEWEST"
  run "chart-all-$ctx"      $user /api/measurements/charts/data \
    --data-urlencode "id=$PARAM_ID" --data-urlencode "from=$OLDEST" --data-urlencode "to=$NEWEST"
done
