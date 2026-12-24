#!/usr/bin/env bash
# Sends rider positions to the whole application with k6 and prints how long the answers take, in
# milliseconds. Uses its own temporary database and application, never the development ones.
# Usage: scripts/benchmarks/rider-pings.sh [RIDERS:PINGS_PER_SECOND ...], by default 100:20 2500:500.
# RUN_SECONDS changes the length of each of the three runs. Results: docs/benchmarks/BENCH-0003-rider-pings-over-http.md
set -euo pipefail
cd "$(dirname "$0")/../.."

[[ $# -gt 0 ]] || set -- 100:20 2500:500
readonly CONTAINER=tomato-benchmark-pings
readonly DB_PORT=55433
readonly APP_PORT=18080
export BASE_URL=http://localhost:$APP_PORT
export RUN_SECONDS=${RUN_SECONDS:-10}

files=$(mktemp -d)
app=''
stop() {
    if [[ -n $app ]]; then
        kill "$app" 2>/dev/null || true
        wait "$app" 2>/dev/null || true
    fi
    docker rm --force --volumes "$CONTAINER" >/dev/null 2>&1 || true
    rm -rf "$files"
}

./gradlew --quiet bootJar
if docker container inspect "$CONTAINER" >/dev/null 2>&1; then
    echo "$CONTAINER exists: another run is active or was interrupted" >&2
    exit 1
fi
trap stop EXIT

# The settings of the development database, so that both behave alike. Files are on the real disk.
mapfile -t settings < <(TOMATO_DB_PASSWORD=unused docker compose config --format json | jq -r '.services.postgres.command[]')
docker run --detach --name "$CONTAINER" --publish "127.0.0.1:$DB_PORT:5432" --memory 1g --shm-size 256m \
    --env POSTGRES_USER=tomato --env POSTGRES_PASSWORD=benchmark postgres:19 "${settings[@]}" >/dev/null
# The image starts a first server without TCP to prepare itself, so only a TCP answer counts.
until docker exec "$CONTAINER" pg_isready --quiet --host 127.0.0.1; do sleep 0.5; done

# No profile, like a server. The heap is the one planned for a small server.
TOMATO_DB_HOST=localhost TOMATO_DB_PORT=$DB_PORT TOMATO_DB_NAME=tomato TOMATO_DB_USER=tomato \
    TOMATO_DB_PASSWORD=benchmark TOMATO_JWT_SECRET=$(openssl rand -base64 48) \
    TOMATO_PAYMENT_WEBHOOK_SECRET=$(openssl rand -hex 16) TOMATO_EVAL_ENABLED=true SERVER_PORT=$APP_PORT \
    java -Xmx512m -jar build/libs/tomato-0.0.1-SNAPSHOT.jar >"$files/app.log" 2>&1 &
app=$!
until curl --silent --fail --output /dev/null "$BASE_URL/actuator/health"; do
    kill -0 "$app" 2>/dev/null || { cat "$files/app.log" >&2; exit 1; }
    sleep 0.5
done

query() { docker exec "$CONTAINER" psql --username tomato --tuples-only --no-align --command "$1"; }
used_seconds() { ps --no-headers -o cputimes= -p "$app" | tr -d ' '; }

for step in "$@"; do
    printf '\n%s riders, %s pings a second\n' "${step%:*}" "${step#*:}"
    before=$(used_seconds)
    SECONDS=0
    RIDERS=${step%:*} RATE=${step#*:} k6 run --quiet --no-usage-report scripts/benchmarks/rider-pings.js ||
        echo 'the target was missed'
    echo "the application used $(((100 * ($(used_seconds) - before)) / SECONDS)) % of one of $(nproc) processors"
done

query 'SELECT pg_stat_force_next_flush()' >/dev/null
printf '\npings that left the index untouched, and size of the table with its index: '
query "SELECT round(100.0 * n_tup_hot_upd / n_tup_upd, 1) || ' %, ' || pg_size_pretty(pg_total_relation_size(relid))
       FROM pg_stat_user_tables WHERE relname = 'rider_locations'"
grep -E ' (WARN|ERROR) ' "$files/app.log" | cut -c1-200 | grep -v 'evaluation hook is enabled' || echo 'no warnings in the log'
