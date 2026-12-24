#!/usr/bin/env bash
# Opens many tracking streams while 100 riders send a position every 5 seconds, and measures how late the
# events arrive, the memory for each stream and the processor time. Then delivers all orders at once.
# Uses its own temporary database and application, never the development ones.
# Usage: scripts/benchmarks/tracking.sh [STREAMS:SECONDS ...], by default 300:15 as a warm-up, three
# times 300:20 and once 2000:20. Results: docs/benchmarks/BENCH-0006-live-tracking.md
set -euo pipefail
cd "$(dirname "$0")/../.."

[[ $# -gt 0 ]] || set -- 300:15 300:20 300:20 300:20 2000:20
readonly CONTAINER=tomato-benchmark-tracking
readonly DB_PORT=55436
readonly APP_PORT=18083
export BASE_URL=http://localhost:$APP_PORT
WEBHOOK_SECRET=$(openssl rand -hex 16)
# Each stream is a connection, on both sides.
ulimit -n 8192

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
    TOMATO_PAYMENT_WEBHOOK_SECRET=$WEBHOOK_SECRET TOMATO_EVAL_ENABLED=true SERVER_PORT=$APP_PORT \
    java -Xmx512m -jar build/libs/tomato-0.0.1-SNAPSHOT.jar >"$files/app.log" 2>&1 &
app=$!
until curl --silent --fail --output /dev/null "$BASE_URL/actuator/health"; do
    kill -0 "$app" 2>/dev/null || { cat "$files/app.log" >&2; exit 1; }
    sleep 0.5
done

docker exec "$CONTAINER" psql --username tomato --quiet --command "CREATE EXTENSION pg_stat_statements"
export DATABASE=$CONTAINER APP_PID=$app
for step in "$@"; do
    python3 scripts/benchmarks/tracking.py "${step%:*}" "${step#*:}"
done

echo "the two queries of a refresh, all steps together (calls, mean and longest ms, rows):"
docker exec "$CONTAINER" psql --username tomato --tuples-only --no-align --command "
    SELECT CASE WHEN query LIKE '%order_events%' THEN 'orders and events' ELSE 'positions' END,
           calls, round(mean_exec_time::numeric, 2), round(max_exec_time::numeric, 2), rows
    FROM pg_stat_statements WHERE query LIKE 'SELECT%restaurant_lat%' OR query LIKE 'SELECT rider_id, lat, lng, received_at%'"

start=$(date +%s%N)
kill "$app"
wait "$app" || true
app=''
echo "stopped after $((($(date +%s%N) - start) / 1000000)) ms"
grep -E ' (WARN|ERROR) ' "$files/app.log" | cut -c1-200 | sort | uniq -c | head || echo "no warnings in the log"
