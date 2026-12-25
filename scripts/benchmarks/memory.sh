#!/usr/bin/env bash
# Starts the containers of the server (deploy/compose.yaml) with little memory, plays the load of the organisers
# through Caddy, and reports what each container used. Has its own database and never touches the development one.
# Usage: scripts/benchmarks/memory.sh [HEAP:APP:POSTGRES:SHARED_BUFFERS:CADDY ...] in MB. A setup takes about 4 minutes.
#   SIM_ORDERS=600 SIM_RIDERS=200 ... plays more orders, see simulator.py --help
#   VIEWS='300 600 1000 2000' ... opens more and more live views instead, about 2 minutes. Needs the JDK of this machine.
# Results: docs/benchmarks/BENCH-0009-memory-of-the-whole-system.md
set -euo pipefail
cd "$(dirname "$0")/../.."

[[ $# -gt 0 ]] || set -- 512:900:512:256:320 320:640:320:128:128
export SIM_ORDERS=${SIM_ORDERS:-300} SIM_SECONDS=${SIM_SECONDS:-120}
readonly PROJECT=tomato-benchmark-memory

./gradlew --quiet bootJar
files=$(mktemp -d)
cp deploy/compose.yaml deploy/Caddyfile Dockerfile "$files"
cp build/libs/tomato-0.0.1-SNAPSHOT.jar "$files/tomato.jar"
compose() { docker compose --project-directory "$files" --project-name "$PROJECT" "$@"; }
stop() {
    [[ -z ${sampler:-} ]] || kill "$sampler" 2>/dev/null || true
    compose down --volumes >/dev/null 2>&1 || true
    rm -rf "$files"
}
if [[ -n $(docker ps --all --quiet --filter "label=com.docker.compose.project=$PROJECT") ]]; then
    echo "$PROJECT exists: another run is active or was interrupted" >&2
    rm -rf "$files"
    exit 1
fi
trap stop EXIT

# Memory of each container, once a second, read outside of it: a process inside would count as well. Two values:
# what the programs store, and the same with the parts of their files that are in use, such as the program itself.
# The second one is the real need. Below it Linux reads the program from disk again and again, and nothing answers.
sample() {
    local -A group
    for service in app postgres caddy; do
        group[$service]=/sys/fs/cgroup$(cut -d: -f3 "/proc/$(docker inspect --format '{{.State.Pid}}' "$PROJECT-$service-1")/cgroup")
    done
    while sleep 1; do
        for service in app postgres caddy; do
            awk -v service="$service" '{ value[$1] = $2 } END { mb = 1048576
                own = value["anon"] + value["kernel"]
                print service, int((own + value["shmem"]) / mb), int((own + value["file_mapped"]) / mb),
                    int(value["workingset_refault_file"] * 4096 / mb) }' "${group[$service]}/memory.stat" 2>/dev/null || true
        done
    done >"$files/samples.txt"
}
# highest SERVICE COLUMN
highest() { awk -v s="$1" -v c="$2" '$1 == s && $c > max { max = $c } END { print max + 0 }' "$files/samples.txt"; }

failed=0
for setup in "$@"; do
    IFS=: read -r heap app postgres shared caddy <<<"$setup"
    printf '\n== %s MB in total: application %s (heap %s), PostgreSQL %s (shared buffers %s), Caddy %s\n' \
        $((app + postgres + caddy)) "$app" "$heap" "$postgres" "$shared" "$caddy"
    cat >"$files/.env" <<ENV
SITE_ADDRESS=:80
HTTP_PORT=18085
HTTPS_PORT=18446
TOMATO_DB_PASSWORD=benchmark
TOMATO_JWT_SECRET=$(openssl rand -hex 32)
TOMATO_PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test
TOMATO_EVAL_ENABLED=true
TOMATO_AI_PROVIDERS=none
JAVA_HEAP=${heap}m
APP_MEMORY=${app}m
POSTGRES_MEMORY=${postgres}m
POSTGRES_SHARED_BUFFERS=${shared}MB
CADDY_MEMORY=${caddy}m
ENV
    # Compose reads this file by itself. The image of the server has no tools to look at the heap.
    [[ -z ${VIEWS:-} ]] || printf 'services: {app: {volumes: ["%s:/jdk:ro"]}}\n' "$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")" \
        >"$files/compose.override.yaml"
    SECONDS=0
    if ! compose up --build --detach --wait >"$files/up.log" 2>&1; then
        echo 'DID NOT START'
        tail -5 "$files/up.log"
        compose logs --tail 15 app
        failed=1
        compose down --volumes >/dev/null 2>&1
        continue
    fi
    echo "started and healthy after $SECONDS s"
    if [[ -n ${VIEWS:-} ]]; then
        # shellcheck disable=SC2086
        BASE_URL=http://localhost:18085 DATABASE=$PROJECT-postgres-1 \
            scripts/benchmarks/live-views.py "$PROJECT" $VIEWS || failed=1
        compose down --volumes >/dev/null 2>&1
        continue
    fi
    sample &
    sampler=$!
    TOMATO_PAYMENT_WEBHOOK_SECRET=whsec_aiopen_r2_test ./simulator.py http://localhost:18085 >"$files/simulator.txt" 2>&1 || failed=1
    kill $sampler
    wait $sampler 2>/dev/null || true
    grep -v ' s   placed' "$files/simulator.txt" | grep . | tail -20 || true
    for service in app postgres caddy; do
        container=$PROJECT-$service-1
        printf '%-9s highest %4s MB, with its files in use %4s; %s MB read again; %s killed, %s restarts\n' "$service" \
            "$(highest "$service" 2)" "$(highest "$service" 3)" "$(highest "$service" 4)" \
            "$(docker exec "$container" awk '$1 == "oom_kill" { print $2 }' /sys/fs/cgroup/memory.events 2>/dev/null || echo '?')" \
            "$(docker inspect --format '{{.RestartCount}}' "$container")"
    done
    # Live views are left out, because they stay open on purpose.
    docker logs "$PROJECT-caddy-1" 2>&1 | jq -rR 'fromjson? | select(.duration and (.request.uri | endswith("/track") | not))
        | "\(.duration) \(.status)"' | sort -n | awk '{ time[NR] = $1; if ($2 >= 500) errors++ } END {
        printf "%d requests: median %.1f ms, 95 of 100 under %.1f, 99 of 100 under %.1f, longest %.0f, server errors %d\n",
        NR, time[int(NR * .5)] * 1000, time[int(NR * .95)] * 1000, time[int(NR * .99)] * 1000, time[NR] * 1000, errors }'
    compose down --volumes >/dev/null 2>&1
done
exit $failed
