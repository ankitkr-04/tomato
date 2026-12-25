#!/usr/bin/env bash
# Asks the support endpoint 60 questions as people type them, worded by the real models, and prints every
# answer beside the facts, so that a person can look for false ones. Uses its own temporary database and
# application, never the development ones. Needs TOMATO_GEMINI_API_KEY in .env.
# Takes 5 minutes, because the free limit is 15 requests a minute for each model. It needs about 70 of the
# 500 free requests a day.
# Usage: scripts/benchmarks/support-questions.sh [FIRST-LAST], such as 1-10. Results: TEST-0001
set -euo pipefail
cd "$(dirname "$0")/../.."

readonly CONTAINER=tomato-support-questions
readonly DB_PORT=55437
readonly APP_PORT=18084
export BASE_URL=http://localhost:$APP_PORT DATABASE=$CONTAINER

# The last line wins, as in the application.
setting() { sed -n "s/^$1=//p" .env | tail -n 1; }
key=$(setting TOMATO_GEMINI_API_KEY)
[[ -n $key ]] || { echo "TOMATO_GEMINI_API_KEY is not set in .env" >&2; exit 1; }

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

docker run --detach --name "$CONTAINER" --publish "127.0.0.1:$DB_PORT:5432" --memory 512m \
    --env POSTGRES_USER=tomato --env POSTGRES_PASSWORD=benchmark postgres:19 >/dev/null
# The image starts a first server without TCP to prepare itself, so only a TCP answer counts.
until docker exec "$CONTAINER" pg_isready --quiet --host 127.0.0.1; do sleep 0.5; done

# DEBUG shows the texts that the check refuses. The orders are made up, so nothing private gets into the log.
TOMATO_DB_HOST=localhost TOMATO_DB_PORT=$DB_PORT TOMATO_DB_NAME=tomato TOMATO_DB_USER=tomato \
    TOMATO_DB_PASSWORD=benchmark TOMATO_JWT_SECRET=$(openssl rand -base64 48) \
    TOMATO_PAYMENT_WEBHOOK_SECRET=$(openssl rand -hex 16) TOMATO_EVAL_ENABLED=true SERVER_PORT=$APP_PORT \
    TOMATO_AI_PROVIDERS=${TOMATO_AI_PROVIDERS:-gemini,none} TOMATO_GEMINI_API_KEY=$key \
    TOMATO_DISPATCH_WORKERS=0 LOGGING_LEVEL_COM_INDIAAI_TOMATO_SUPPORT=DEBUG \
    java -Xmx256m -jar build/libs/tomato-0.0.1-SNAPSHOT.jar >"$files/app.log" 2>&1 &
app=$!
until curl --silent --fail --output /dev/null "$BASE_URL/actuator/health"; do
    kill -0 "$app" 2>/dev/null || { cat "$files/app.log" >&2; exit 1; }
    sleep 0.5
done

APP_LOG=$files/app.log python3 scripts/benchmarks/support-questions.py "${1:-1-60}"
