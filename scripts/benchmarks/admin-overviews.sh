#!/usr/bin/env bash
# What do the two statements behind the admin overviews cost that no index fits, when there are many old orders?
# Measures both with 10,000, 100,000 and 1,000,000 orders, each without and with a trial index. About one minute.
# Uses its own temporary database, never the development one.
# Usage: scripts/benchmarks/admin-overviews.sh    Results: docs/benchmarks/BENCH-0011-admin-overviews.md
set -euo pipefail
cd "$(dirname "$0")/../.."

readonly CONTAINER=tomato-benchmark-overviews
readonly RUNS=5

if docker container inspect "$CONTAINER" >/dev/null 2>&1; then
    echo "$CONTAINER exists: another run is active or was interrupted" >&2
    exit 1
fi
trap 'docker rm --force --volumes "$CONTAINER" >/dev/null 2>&1 || true' EXIT

# The settings of the development database. Files are on the real disk.
mapfile -t settings < <(TOMATO_DB_PASSWORD=unused docker compose config --format json | jq -r '.services.postgres.command[]')
docker run --detach --name "$CONTAINER" --memory 1g --shm-size 256m \
    --env POSTGRES_USER=tomato --env POSTGRES_PASSWORD=benchmark postgres:19 "${settings[@]}" >/dev/null
until docker exec "$CONTAINER" pg_isready --quiet --host 127.0.0.1; do sleep 0.5; done

sql() { docker exec --interactive "$CONTAINER" psql --username tomato --quiet --no-align --tuples-only --set ON_ERROR_STOP=1 "$@"; }

cat src/main/resources/db/migration/V*.sql | sql

# The statements of OrderRepository.findUnfinished (DelayService asks for 201) and OfferRepository.countPairsOfLastHour.
readonly UNFINISHED="SELECT id FROM orders WHERE status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP') ORDER BY id LIMIT 201"
readonly PAIRS="SELECT count(*) AS offered, count(*) FILTER (WHERE accepted_at IS NOT NULL) AS accepted FROM offers
    WHERE paired_with IS NOT NULL AND created_at > statement_timestamp() - interval '1 hour'"

# 50,000 orders a day. The newest 500 are unfinished, all others delivered. Every third had a first offer that
# ran out, every tenth went to its rider as a pair.
fill() {
    sql <<SQL
-- Without triggers and foreign keys, because finished orders are inserted directly.
SET session_replication_role = replica;
TRUNCATE accounts, customers, restaurants, riders, orders, offers, order_events, payment_events, dispatch_jobs, rider_locations;
INSERT INTO orders (id, customer_id, restaurant_id, rider_id, status, total, lat, lng, idempotency_key, request, created_at, updated_at)
SELECT uuidv7(age), gen_random_uuid(), gen_random_uuid(), CASE WHEN number > 250 THEN gen_random_uuid() END,
       CASE WHEN number > 500 THEN 'DELIVERED' WHEN number > 250 THEN 'PICKED_UP' ELSE 'ACCEPTED' END,
       100, 17.4, 78.4, 'key', '{"total": 100}', now() + age, now() + age
FROM (SELECT number, number * interval '-1.728 seconds' AS age FROM generate_series($1, 1, -1) AS number) AS ages;
INSERT INTO offers (id, order_id, rider_id, status, created_at, expires_at, accepted_at, ended_at, paired_with)
SELECT uuidv7(created_at - now()), id, gen_random_uuid(), CASE WHEN try = 1 THEN 'EXPIRED' ELSE 'ACCEPTED' END,
       created_at, created_at + interval '30 seconds', CASE WHEN try = 2 THEN created_at END,
       CASE WHEN try = 1 THEN created_at + interval '30 seconds' END, CASE WHEN try = 2 AND number % 10 = 0 THEN id END
FROM (SELECT id, created_at, row_number() OVER (ORDER BY id) AS number FROM orders WHERE rider_id IS NOT NULL) AS taken,
     generate_series(1, 2) AS try
WHERE try = 2 OR number % 3 = 0
ORDER BY id, try;
SQL
    sql --command 'VACUUM (ANALYZE) orders' --command 'VACUUM (ANALYZE) offers'
}

# One warm-up, then the middle value and the range of RUNS runs, and the plan.
measure() {
    local name=$1 statement=$2 times=() plan
    sql --command "EXPLAIN (ANALYZE) $statement" >/dev/null
    for ((run = 0; run < RUNS; run++)); do
        plan=$(sql --command "EXPLAIN (ANALYZE, BUFFERS) $statement")
        times+=("$(awk '/^Execution Time/ {print $3}' <<<"$plan")")
    done
    mapfile -t times < <(printf '%s\n' "${times[@]}" | sort -g)
    echo "$name: ${times[RUNS / 2]} ms (${times[0]} to ${times[-1]})"
    grep -E 'Scan|Rows Removed|Buffers' <<<"$plan" | sed -n '1,6p'
}

for orders in 10000 100000 1000000; do
    fill "$orders"
    echo "=== $orders orders, $(sql --command 'SELECT count(*) FROM offers') offers"
    measure 'unfinished, today' "$UNFINISHED"
    measure 'pairs, today' "$PAIRS"
    sql --command "CREATE INDEX trial_unfinished ON orders (id) WHERE status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP')" \
        --command 'CREATE INDEX trial_pairs ON offers (created_at) WHERE paired_with IS NOT NULL' \
        --command 'ANALYZE orders' --command 'ANALYZE offers'
    measure 'unfinished, trial index' "$UNFINISHED"
    measure 'pairs, trial index' "$PAIRS"
    sql --command "SELECT relname || ' ' || pg_size_pretty(pg_relation_size(oid)) FROM pg_class
        WHERE relname IN ('orders', 'offers', 'trial_unfinished', 'trial_pairs') ORDER BY relname"
    sql --command 'DROP INDEX trial_unfinished, trial_pairs'
done
