#!/usr/bin/env bash
# When does a request get no database connection, and what does its caller see then? Three situations: many orders at
# once, one locked order that everybody wants to change, and a stopped database. About two minutes.
# Uses its own temporary database and application, never the development ones.
# Usage: scripts/benchmarks/connection-limit.sh    Results: docs/benchmarks/BENCH-0005-no-free-connection.md
set -euo pipefail
cd "$(dirname "$0")/../.."

readonly CONTAINER=tomato-benchmark-connections
readonly DB_PORT=55435
readonly APP_PORT=18082
readonly LOCK_SECONDS=45
export BASE_URL=http://localhost:$APP_PORT
# Each waiting request is an open file of k6 and of the application.
ulimit -n 16384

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

mapfile -t settings < <(TOMATO_DB_PASSWORD=unused docker compose config --format json | jq -r '.services.postgres.command[]')
docker run --detach --name "$CONTAINER" --publish "127.0.0.1:$DB_PORT:5432" --memory 1g --shm-size 256m \
    --env POSTGRES_USER=tomato --env POSTGRES_PASSWORD=benchmark postgres:19 "${settings[@]}" >/dev/null
database_answers() { docker exec "$CONTAINER" pg_isready --quiet --host 127.0.0.1; }
until database_answers; do sleep 0.5; done

TOMATO_DB_HOST=localhost TOMATO_DB_PORT=$DB_PORT TOMATO_DB_NAME=tomato TOMATO_DB_USER=tomato \
    TOMATO_DB_PASSWORD=benchmark TOMATO_JWT_SECRET=$(openssl rand -base64 48) \
    TOMATO_PAYMENT_WEBHOOK_SECRET=$(openssl rand -hex 16) TOMATO_EVAL_ENABLED=true SERVER_PORT=$APP_PORT \
    java -Xmx512m -jar build/libs/tomato-0.0.1-SNAPSHOT.jar >"$files/app.log" 2>&1 &
app=$!
until curl --silent --fail --output /dev/null "$BASE_URL/actuator/health"; do
    kill -0 "$app" 2>/dev/null || { cat "$files/app.log" >&2; exit 1; }
    sleep 0.5
done

post() { curl --silent --json "$2" "${@:3}" "$BASE_URL/api$1"; }
load() { k6 run --quiet --no-usage-report "$@" scripts/benchmarks/connection-limit.js; }

actors=$(post /eval/actors '{"restaurants": 1, "customers": 1, "near": {"lat": 10, "lng": 77}}')
CUSTOMER=$(jq -r '.customers[0].token' <<<"$actors")
RESTAURANT=$(jq -r '.restaurants[0].token' <<<"$actors")
RESTAURANT_ID=$(jq -r '.restaurants[0].id' <<<"$actors")
export CUSTOMER RESTAURANT RESTAURANT_ID
new_order() {
    post /orders "{\"restaurant_id\": \"$RESTAURANT_ID\"}" --header "Authorization: Bearer $CUSTOMER" \
        --header "Idempotency-Key: $1" | jq -r .id
}

printf '\nwarm-up, does not count\n'
SITUATION=burst CALLERS=200 ORDERS=3000 RUN=warm-up load
for run in 1 2 3; do
    printf '\nrun %s: 5000 orders from 1000 callers at once\n' "$run"
    SITUATION=burst CALLERS=1000 ORDERS=5000 RUN=$run load
done

printf '\n150 changes of an order that is locked for %s seconds, and 5 readers of another order\n' "$LOCK_SECONDS"
LOCKED_ORDER=$(new_order locked)
OTHER_ORDER=$(new_order other)
export LOCKED_ORDER OTHER_ORDER
docker exec "$CONTAINER" psql --username tomato --quiet --output /dev/null --command \
    "BEGIN; SELECT FROM orders WHERE id = '$LOCKED_ORDER' FOR UPDATE; SELECT pg_sleep($LOCK_SECONDS); COMMIT" &
sleep 1
SITUATION=lock load
wait $!

printf '\none reader while the database is stopped\n'
docker stop "$CONTAINER" >/dev/null
curl --silent --output "$files/answer" --write-out 'status %{http_code} after %{time_total} seconds\n' \
    --header "Authorization: Bearer $CUSTOMER" "$BASE_URL/api/orders/$OTHER_ORDER"
cat "$files/answer"
docker start "$CONTAINER" >/dev/null
until database_answers; do sleep 0.2; done
SECONDS=0
until curl --silent --fail --output /dev/null --header "Authorization: Bearer $CUSTOMER" "$BASE_URL/api/orders/$OTHER_ORDER"; do
    sleep 0.2
done
printf '\nworks again %s seconds after the database\n\nerrors and warnings in the log, by kind:\n' "$SECONDS"
grep -E ' (WARN|ERROR) ' "$files/app.log" | cut -c61-190 | sed -E 's/[0-9]+/N/g' | sort | uniq -c | sort -rn | head -12
