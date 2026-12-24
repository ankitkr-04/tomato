#!/usr/bin/env bash
# Compares two ways to find the nearest rider: plain numbers without an index, and PostGIS with a
# spatial index. Uses its own temporary database, never the development one. Takes about a minute.
# Usage: scripts/benchmarks/nearest-rider.sh [RIDERS] [SECONDS_PER_STEP]. Results: docs/benchmarks/BENCH-0001-nearest-rider-search.md
set -euo pipefail

RIDERS=${1:-5000}
SECONDS_PER_STEP=${2:-6}
CONTAINER=tomato-benchmark

docker run --detach --name "$CONTAINER" --tmpfs /var/lib/postgresql \
    --env POSTGRES_PASSWORD=benchmark postgis/postgis:19-3.7 >/dev/null
trap 'docker rm --force --volumes "$CONTAINER" >/dev/null' EXIT

# The image starts a first server without TCP to prepare itself, so only a TCP answer counts.
until docker exec "$CONTAINER" pg_isready --quiet --host 127.0.0.1; do sleep 0.5; done

psql() { docker exec --interactive "$CONTAINER" psql --username postgres --quiet --set ON_ERROR_STOP=1 "$@"; }
write() { docker exec --interactive "$CONTAINER" sh -c "cat > /tmp/$1.sql"; }

# Riders are spread evenly over 26 x 26 km around the centre of Bengaluru. Every tenth is full.
psql --set riders="$RIDERS" <<'SQL'
SET client_min_messages = warning;
CREATE EXTENSION IF NOT EXISTS postgis;
SELECT setseed(0.5) \g /dev/null

CREATE TABLE riders AS
    SELECT id, CASE WHEN id % 10 = 0 THEN 2 ELSE 0 END AS load, 2 AS capacity
    FROM generate_series(1, :riders) id;
ALTER TABLE riders ADD PRIMARY KEY (id);

CREATE UNLOGGED TABLE plain (
    rider_id int PRIMARY KEY, lat float8, lng float8, received_at timestamptz) WITH (fillfactor = 50);
INSERT INTO plain
    SELECT id, 12.9716 + (random() - 0.5) * 0.234, 77.5946 + (random() - 0.5) * 0.240, now() FROM riders;

CREATE UNLOGGED TABLE spatial (
    rider_id int PRIMARY KEY, position geography(Point), received_at timestamptz) WITH (fillfactor = 50);
INSERT INTO spatial SELECT rider_id, ST_MakePoint(lng, lat)::geography, now() FROM plain;
CREATE INDEX spatial_position ON spatial USING gist (position);

VACUUM ANALYZE;
SQL

PLACE='\set lat 12.9716 + random(-900, 900) / 10000.0
\set lng 77.5946 + random(-900, 900) / 10000.0'

write search_plain <<SQL
$PLACE
SELECT rider_id,
       2 * 6371000 * asin(sqrt(
           power(sind((lat - :lat) / 2), 2)
           + cosd(:lat) * cosd(lat) * power(sind((lng - :lng) / 2), 2))) AS metres
FROM plain JOIN riders ON riders.id = rider_id
WHERE lat BETWEEN :lat - 5000 / 111195.0 AND :lat + 5000 / 111195.0
  AND lng BETWEEN :lng - 5000 / (111195.0 * cosd(:lat)) AND :lng + 5000 / (111195.0 * cosd(:lat))
  AND received_at > now() - interval '1 hour' AND load < capacity
ORDER BY metres LIMIT 1;
SQL

write search_spatial <<SQL
$PLACE
SELECT rider_id, position <-> ST_MakePoint(:lng, :lat)::geography AS metres
FROM spatial JOIN riders ON riders.id = rider_id
WHERE ST_DWithin(position, ST_MakePoint(:lng, :lat)::geography, 5000)
  AND received_at > now() - interval '1 hour' AND load < capacity
ORDER BY metres LIMIT 1;
SQL

write ping_plain <<SQL
\set id random(1, $RIDERS)
$PLACE
UPDATE plain SET lat = :lat, lng = :lng, received_at = now() WHERE rider_id = :id;
SQL

write ping_spatial <<SQL
\set id random(1, $RIDERS)
$PLACE
UPDATE spatial SET position = ST_MakePoint(:lng, :lat)::geography, received_at = now() WHERE rider_id = :id;
SQL

average() {
    docker exec "$CONTAINER" pgbench --username postgres --no-vacuum --protocol prepared \
        --time "$SECONDS_PER_STEP" --file "/tmp/$1.sql" postgres 2>/dev/null |
        awk '/latency average/ {print $4 " ms"}'
}

echo "$RIDERS riders, one connection, average time per statement"
for kind in plain spatial; do
    size() { psql --tuples-only --no-align --command "SELECT pg_size_pretty(pg_total_relation_size('$kind'))"; }
    before=$(size)
    printf '\n%s\n' "$kind"
    echo "  nearest rider within 5 km:            $(average "search_$kind")"
    echo "  one ping:                             $(average "ping_$kind")"
    psql --command "SELECT pg_stat_force_next_flush()" >/dev/null
    echo "  pings that left all indexes untouched: $(psql --tuples-only --no-align --command \
        "SELECT round(100.0 * n_tup_hot_upd / n_tup_upd, 1) || ' %' FROM pg_stat_user_tables WHERE relname = '$kind'")"
    echo "  nearest rider after these pings:      $(average "search_$kind")"
    echo "  size with indexes, before and after:  $before, $(size)"
done
