#!/usr/bin/env bash
# Plays the same evening with the simulator without and with two orders on one route (SPEC-0010). Both at the
# same moment, each with its own application and database, so that the computer is equally busy for both.
# Never uses the development database.
# Usage: scripts/benchmarks/pairs.sh [ORDERS:SECONDS:RIDERS:RESTAURANTS:SEED ...]. An evening takes about 2 minutes.
# Results: docs/benchmarks/BENCH-0008-pairs-in-a-surge.md
set -euo pipefail
cd "$(dirname "$0")/../.."

[[ $# -gt 0 ]] || set -- 100:40:25:5:1 100:40:25:5:2 100:40:25:5:3 100:40:25:20:1 100:40:100:5:1
readonly CONTAINER=tomato-benchmark-pairs
readonly DB_PORT=55436
declare -rA PORT=([false]=18083 [true]=18084)
declare -A app=()
TOMATO_PAYMENT_WEBHOOK_SECRET=$(openssl rand -hex 16)
export TOMATO_PAYMENT_WEBHOOK_SECRET

files=$(mktemp -d)
stop() {
    for pid in "${app[@]}"; do
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    done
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

# Usage: query PAIRS SQL
query() { docker exec "$CONTAINER" psql --username tomato --dbname "pairs_$1" --tuples-only --no-align --command "$2"; }

for pairs in false true; do
    docker exec "$CONTAINER" createdb --username tomato "pairs_$pairs"
    # All restaurants are in one place, as when BENCH-0008 was measured. TOMATO_EVAL_SPREADKM=2 spreads them.
    TOMATO_DB_HOST=localhost TOMATO_DB_PORT=$DB_PORT TOMATO_DB_NAME=pairs_$pairs TOMATO_DB_USER=tomato \
        TOMATO_DB_PASSWORD=benchmark TOMATO_JWT_SECRET=$(openssl rand -base64 48) \
        TOMATO_EVAL_ENABLED=true TOMATO_EVAL_SPREADKM=${TOMATO_EVAL_SPREADKM:-0.001} SERVER_PORT=${PORT[$pairs]} \
        TOMATO_DISPATCH_PAIRING_ENABLED=$pairs \
        java -Xmx512m -jar build/libs/tomato-0.0.1-SNAPSHOT.jar >"$files/$pairs.log" 2>&1 &
    app[$pairs]=$!
done
for pairs in false true; do
    until curl --silent --fail --output /dev/null "http://localhost:${PORT[$pairs]}/actuator/health"; do
        kill -0 "${app[$pairs]}" 2>/dev/null || { cat "$files/$pairs.log" >&2; exit 1; }
        sleep 0.5
    done
done

# Every evening is in a city of its own, because the riders of the last one are still online for a minute.
lat=10
failed=0
for evening in "$@"; do
    IFS=: read -r orders seconds riders restaurants seed <<<"$evening"
    declare -A run=() since=()
    for pairs in false true; do
        since[$pairs]=$(query $pairs 'SELECT now()')
        SIM_ORDERS=$orders SIM_SECONDS=$seconds SIM_RIDERS=$riders SIM_RESTAURANTS=$restaurants SIM_SEED=$seed \
            SIM_SILENT_RIDERS=0 SIM_IGNORED_OFFERS=0 SIM_LAT=$lat \
            ./simulator.py "http://localhost:${PORT[$pairs]}" >"$files/$pairs.txt" 2>&1 &
        run[$pairs]=$!
    done
    for pairs in false true; do
        wait "${run[$pairs]}" || failed=1
        printf '\n== %s orders in %s s, %s riders, %s restaurants, seed %s, pairs: %s\n' \
            "$orders" "$seconds" "$riders" "$restaurants" "$seed" "$pairs"
        tail -n +2 "$files/$pairs.txt" | grep -v ' s   placed' | grep .
        query $pairs "SELECT format('offers because of the route: %s, accepted: %s', count(*), count(accepted_at))
                      FROM offers WHERE paired_with IS NOT NULL AND created_at > '${since[$pairs]}'"
    done
    lat=$((lat + 1))
done

for pairs in false true; do
    printf '\n== pairs: %s\n' $pairs
    result=$(query $pairs "$(<scripts/benchmarks/audit.sql)")
    echo "$result"
    # Warnings are normal here: every payment is reported twice.
    grep ' ERROR ' "$files/$pairs.log" | cut -c1-200 || echo 'no errors in the log'
    ! grep -qv ': 0$' <<<"$result" || failed=1
done
if [[ $failed == 1 ]]; then
    echo 'FAILED: a rule was broken' >&2
    exit 1
fi
