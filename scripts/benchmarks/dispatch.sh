#!/usr/bin/env bash
# Runs a whole delivery service with k6: customers order, restaurants cook, riders deliver. Then asks the
# database whether any order had two riders or any rider too many orders, and exits with 1 if so.
# Uses its own temporary database and application, never the development ones.
# Usage: scripts/benchmarks/dispatch.sh [ORDERS:SECONDS[:ABANDONED] ...], by default 300:120. Each step takes
# SECONDS and 75 more. ABANDONED orders wait where no rider is and stay in the database, so put
# them last. Results: docs/benchmarks/BENCH-0004-dispatch-under-load.md
set -euo pipefail
cd "$(dirname "$0")/../.."

[[ $# -gt 0 ]] || set -- 300:120
readonly CONTAINER=tomato-benchmark-dispatch
readonly DB_PORT=55434
readonly APP_PORT=18081
export BASE_URL=http://localhost:$APP_PORT
WEBHOOK_SECRET=$(openssl rand -hex 16)
export WEBHOOK_SECRET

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

query() { docker exec "$CONTAINER" psql --username tomato --tuples-only --no-align --command "$1"; }
used_seconds() { ps --no-headers -o cputimes= -p "$app" | tr -d ' '; }

# Counts what must never happen. All numbers must be 0.
audit() {
    query "
    SELECT 'orders with two live offers: ' || count(*) FROM (
        SELECT FROM offers WHERE status IN ('PENDING', 'ACCEPTED') GROUP BY order_id HAVING count(*) > 1)
    UNION ALL SELECT 'orders offered to two riders at the same time: ' || count(*) FROM offers a JOIN offers b
        ON a.order_id = b.order_id AND a.id < b.id
        AND tstzrange(a.created_at, a.ended_at) && tstzrange(b.created_at, b.ended_at)
    UNION ALL SELECT 'orders accepted twice: ' || count(*) FROM (
        SELECT FROM offers WHERE accepted_at IS NOT NULL GROUP BY order_id HAVING count(*) > 1)
    UNION ALL SELECT 'orders whose rider did not accept: ' || count(*) FROM orders WHERE rider_id IS NOT NULL
        AND NOT EXISTS (SELECT FROM offers WHERE order_id = orders.id AND rider_id = orders.rider_id AND status = 'ACCEPTED')
    UNION ALL SELECT 'accepted after the end: ' || count(*) FROM offers WHERE accepted_at >= expires_at
    UNION ALL SELECT 'riders above their capacity at any moment: ' || count(DISTINCT rider_id) FROM (
        SELECT rider_id, sum(change) OVER (PARTITION BY rider_id ORDER BY at, change) AS places FROM ($(places)))
        JOIN riders ON riders.id = rider_id WHERE places > capacity
    UNION ALL SELECT 'riders with a wrong load: ' || count(*) FROM riders WHERE load <> (
        SELECT count(*) FROM offers JOIN orders ON orders.id = order_id WHERE offers.rider_id = riders.id
        AND (offers.status = 'PENDING' OR offers.status = 'ACCEPTED' AND orders.status IN ('READY', 'PICKED_UP')))"
}

# When each place was taken and given back.
places() {
    cat <<'SQL'
        SELECT rider_id, created_at AS at, 1 AS change FROM offers
        UNION ALL SELECT rider_id, ended_at, -1 FROM offers WHERE ended_at IS NOT NULL
        UNION ALL SELECT offers.rider_id, event.created_at, -1 FROM offers
            JOIN order_events event ON event.order_id = offers.order_id AND to_status = 'DELIVERED'
            WHERE status = 'ACCEPTED'
SQL
}

# Usage: waiting LATITUDE. Only the orders of this step, which has a city of its own.
waiting() {
    query "
    WITH waited AS (
        SELECT orders.status, extract(epoch FROM offer.first - ready.created_at) AS first,
               extract(epoch FROM offer.accepted - ready.created_at) AS accepted, offer.number
        FROM orders JOIN restaurants ON restaurants.id = restaurant_id
        JOIN order_events ready ON ready.order_id = orders.id AND ready.to_status = 'READY'
        LEFT JOIN LATERAL (SELECT min(created_at) AS first, max(accepted_at) AS accepted, count(*) AS number
                           FROM offers WHERE order_id = orders.id) offer ON true
        WHERE restaurants.lat BETWEEN $1 - 0.5 AND $1 + 0.5)
    SELECT format('%s orders ready, %s delivered, %s without any offer, %s offers',
                  count(*), count(*) FILTER (WHERE status = 'DELIVERED'), count(*) FILTER (WHERE first IS NULL), sum(number))
    FROM waited
    UNION ALL SELECT format('seconds from ready to the first offer: median %s, 95 of 100 under %s, longest %s',
        round(percentile_cont(0.5) WITHIN GROUP (ORDER BY first)::numeric, 2),
        round(percentile_cont(0.95) WITHIN GROUP (ORDER BY first)::numeric, 2), round(max(first), 2)) FROM waited
    UNION ALL SELECT format('seconds from ready to accepted: median %s, 95 of 100 under %s, longest %s',
        round(percentile_cont(0.5) WITHIN GROUP (ORDER BY accepted)::numeric, 2),
        round(percentile_cont(0.95) WITHIN GROUP (ORDER BY accepted)::numeric, 2), round(max(accepted), 2)) FROM waited"
}

lat=10
for step in "$@"; do
    IFS=: read -r orders seconds abandoned <<<"$step:0"
    printf '\n%s orders in %s seconds, %s abandoned orders\n' "$orders" "$seconds" "${abandoned%%:*}"
    before=$(used_seconds)
    SECONDS=0
    ORDERS=$orders ORDER_SECONDS=$seconds ABANDONED=${abandoned%%:*} LAT=$lat \
        k6 run --quiet --no-usage-report scripts/benchmarks/dispatch.js || echo 'a target was missed'
    echo "the application used $(((100 * ($(used_seconds) - before)) / SECONDS)) % of one of $(nproc) processors"
    waiting $lat
    lat=$((lat + 10))
done

echo
result=$(audit)
echo "$result"
echo
grep -E ' (WARN|ERROR) ' "$files/app.log" | cut -c1-200 | grep -v 'evaluation hook is enabled' || echo 'no warnings in the log'
if grep -qv ': 0$' <<<"$result"; then
    echo 'FAILED: a rule was broken' >&2
    exit 1
fi
