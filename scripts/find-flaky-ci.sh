#!/usr/bin/env bash
# Lists CI failures that went away on a re-run without code changes (flaky), grouped by job step
# and by error or failing test, with job URLs.
# A run counts when a later attempt passed: every failed job of its earlier attempts is reported.
# Adapted from https://github.com/puzzle/pcts/blob/main/scripts/find-flaky-e2e-ci.sh
#
# Uses curl, not gh api, so it also runs where gh api is unavailable.
# Without a token GitHub allows 60 requests an hour and serves no job logs: only the failed steps
# and the check annotations (runner errors like "Collection was modified") are shown then.
# With GH_TOKEN, or a valid `gh auth token`, it also reads each job log for the failing tests
# (vitest, Maven surefire/failsafe, Playwright). FLAKY_LOG_DIR=<dir> keeps those logs.
#
# Prerequisites: curl jq sed awk grep
# Usage: scripts/find-flaky-ci.sh [days=14] [workflow=pr-gate.yml] [repo=swisstopo/lg-monteis]
set -uo pipefail

days=${1:-14}
workflow=${2:-pr-gate.yml}
repo=${3:-swisstopo/lg-monteis}
since=$(date -d "$days days ago" +%F)
api=https://api.github.com/repos/$repo
tab=$'\t'

token=${GH_TOKEN:-$(gh auth token 2>/dev/null || true)}
auth=()
if [[ -n $token ]]; then
  auth=(-H "Authorization: Bearer $token")
  if [[ $(curl -s -o /dev/null -w '%{http_code}' "${auth[@]}" https://api.github.com/rate_limit) != 200 ]]; then
    echo "Token rejected, continuing without it: no job logs." >&2
    auth=()
  fi
else
  echo "No token: no job logs, 60 requests an hour." >&2
fi

# Prints the JSON of a GitHub API GET, or stops the script with GitHub's error.
get() {
  local body status
  body=$(curl -sL -w '\n%{http_code}' "${auth[@]}" -H 'Accept: application/vnd.github+json' "$1")
  status=${body##*$'\n'}
  body=${body%$'\n'*}
  if [[ $status != 200 ]]; then
    echo "GET $1 failed ($status): $(jq -r '.message? // empty' <<<"$body" 2>/dev/null | head -1)" >&2
    exit 1
  fi
  printf '%s' "$body"
}

# Turns a raw job log (stdin) into one failure per line: failing vitest files and tests with their
# error, surefire/failsafe tests, the first javac error, unresolvable Maven plugins and Playwright
# tests or web server start failures. Ports, run paths and UUIDs are dropped so equal failures group.
failing_tests() {
  sed -E -e 's/\r$//' -e 's/\x1b\[[0-9;]*[A-Za-z]//g' -e '1s/^\xEF\xBB\xBF//' \
         -e 's/^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z ?//' -e 's/^\[WebServer\] //' \
    | awk '
      function out(s) {
        gsub(/\/home\/runner\/work\/[^\/]+\/[^\/]+\//, "", s)
        gsub(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/, "<id>", s)
        gsub(/ +/, " ", s); sub(/^ /, "", s); sub(/ $/, "", s)
        if (!seen[s]++) { print s; printed++ }
      }
      # The line after a vitest FAIL is its error; a failed import names its cause on the line after.
      vitest != "" {
        line = $0; sub(/^ +/, "", line)
        if (line ~ /^Error: Failed to import test file/) next
        if (line ~ /^(Caused by: )?[A-Za-z]*Error: /) {
          sub(/^Caused by: /, "", line); sub(/: https?:\/\/localhost:[0-9]+.*$/, "", line)
          sub(/ "[^"]*"/, "", line); sub(/\. .*$/, "", line)
          out("vitest " vitest ": " substr(line, 1, 160)); vitest = ""; next
        }
        if (++skipped > 5) { out("vitest " vitest); vitest = "" }
      }
      /^ *FAIL +/ && /\.(spec|test)\.ts/ {
        s = $0; sub(/^ *FAIL +/, "", s); sub(/ +\[ .* \]$/, "", s)
        if (s !~ /^[^ ]*\//) sub(/^[^ ]+ +/, "", s)
        vitest = s; skipped = 0; next
      }
      /^Error: Failed to run the test [^ ]+\.(spec|test)\.ts\.$/ {
        s = $NF; sub(/\.$/, "", s); sub(/^.*\/webapp\//, "", s); vitest = s " (unhandled error)"; skipped = 0; next
      }
      /ClassSelector \[className = .* resolution failed/ {
        s = $0; sub(/^.*className = \x27/, "", s); sub(/\x27.*$/, "", s); out("junit discovery failed " s); next
      }
      /<<< (FAILURE|ERROR)!/ && !/Tests run:/ {
        s = $0; sub(/^\[ERROR\] +/, "", s); kind = (s ~ /<<< ERROR!/ ? "error" : "failure")
        sub(/ +(-- )?Time elapsed.*$/, "", s); out("junit " kind " " s); next
      }
      /^\[ERROR\] .*\.java:\[[0-9]+,[0-9]+\] / {
        s = $0; sub(/^\[ERROR\] .*\//, "", s); sub(/:\[[0-9]+,[0-9]+\]/, ":", s)
        if (!javac_seen[s]++ && javac++ == 0) javac_first = s; next
      }
      /^\[ERROR\] Plugin [^ ]+ or one of its dependencies could not be resolved/ {
        out("maven cannot resolve plugin " $3); next
      }
      /^\[ERROR\] Failed to execute goal .*Could not resolve dependencies/ {
        s = $0; sub(/^.*Could not resolve dependencies/, "Could not resolve dependencies", s)
        out("maven " substr(s, 1, 160)); next
      }
      /^ +[0-9]+\) \[[a-z]+\] › / {
        s = $0; sub(/^ +[0-9]+\) /, "", s); sub(/ *─+$/, "", s); out("playwright " s); next
      }
      /^Error: (Timed out waiting [0-9]+ms from config\.webServer|Process from config\.webServer was not able to start)/ {
        out("playwright " $0); next
      }
      tolower($0) ~ /^(\[error\]|error:) / && !/^\[ERROR\] *$/ { first_error = first_error == "" ? $0 : first_error }
      END {
        if (vitest != "") out("vitest " vitest)
        if (javac) out("javac " javac_first (javac > 1 ? " (+" javac - 1 " more)" : ""))
        if (!printed && first_error != "") out("error " substr(first_error, 1, 160))
      }'
}

runs=""
for page in $(seq 1 10); do
  json=$(get "$api/actions/workflows/$workflow/runs?per_page=100&page=$page&created=>=$since") || exit 1
  runs+=$(jq -r '.workflow_runs[] | select(.run_attempt > 1 and .conclusion == "success")
                 | "\(.id) \(.run_attempt)"' <<<"$json")$'\n'
  (( $(jq '.workflow_runs | length' <<<"$json") < 100 )) && break
done
runs=$(grep . <<<"$runs")

n=$(grep -c . <<<"$runs")
echo "Found $n $workflow runs since $since that passed on a re-run." >&2
i=0
records=""
while read -r id attempts; do
  [[ -z $id ]] && continue
  i=$((i + 1))
  echo "[$i/$n] run $id" >&2
  for ((attempt = 1; attempt < attempts; attempt++)); do
    jobs=$(get "$api/actions/runs/$id/attempts/$attempt/jobs?per_page=100") || exit 1
    jobs=$(jq -r '
      .jobs[] | select(.conclusion == "failure")
      | "\(.id)\t\(.name)\t\([.steps[] | select(.conclusion == "failure" and .name != "Parallel group"
                                         and (.name | startswith("Post ") | not)) | .name] | join(", "))\t\(.html_url)"' <<<"$jobs")
    while IFS="$tab" read -r job name steps url; do
      [[ -z $job ]] && continue
      annotations=$(get "$api/check-runs/$job/annotations") || exit 1
      errors=$(jq -r '.[] | select(.annotation_level == "failure") | .message
                      | select(test("^Process completed with exit code") | not) | split("\n")[0]
                      | gsub("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"; "<id>")' <<<"$annotations")
      if (( ${#auth[@]} )); then
        log=$(curl -sL "${auth[@]}" "$api/actions/jobs/$job/logs")
        [[ -n ${FLAKY_LOG_DIR:-} ]] && mkdir -p "$FLAKY_LOG_DIR" && printf '%s\n' "$log" >"$FLAKY_LOG_DIR/$job.log"
        tests=$(printf '%s\n' "$log" | failing_tests)
        errors=$(printf '%s\n%s' "$errors" "$tests")
      fi
      errors=$(grep . <<<"$errors" || echo "(no error message, see log)")
      while read -r error; do
        records+="$name › $steps$tab$error$tab$url"$'\n'
      done <<<"$errors"
    done <<<"$jobs"
  done
done <<<"$runs"

# Prints the records grouped by step (key=step) or by step and error, largest group first.
group() {
  awk -F "$tab" -v key="$1" '
    { k = (key == "step" ? $1 : $1 "\001  " $2); count[k]++; urls[k] = urls[k] "\001    " $3 }
    END { for (k in count) printf "%d\t%dx  %s%s\001\n", count[k], count[k], k, urls[k] }' \
    | sort -rn | cut -f2- | tr '\001' '\n'
}

printf '\n=== failed steps that passed on re-run, since %s ===\n' "$since"
printf '%s' "$records" | grep . | awk -F "$tab" '!seen[$1 FS $3]++' | group step
printf '\n=== errors and failing tests ===\n'
printf '%s' "$records" | grep . | group error
