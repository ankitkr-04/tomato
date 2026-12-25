#!/usr/bin/env bash
# Builds the jar here, copies it to the server and starts it there. The database keeps its data.
# Usage: deploy/deploy.sh USER@SERVER
# The server is prepared once with setup-server.sh. Steps: docs/runbooks/RUN-0004-deployment.md
set -euo pipefail
cd "$(dirname "$0")/.."

server=${1:?name the server, such as admin@203.0.113.7}
readonly APP=/opt/tomato

ssh "$server" "test -f $APP/.env" || { echo "$APP/.env is missing on the server, see deploy/.env.example" >&2; exit 1; }
[[ -z $(git status --porcelain -- src build.gradle* Dockerfile deploy) ]] || echo 'note: with changes that are not committed'

./gradlew --quiet bootJar
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
cp Dockerfile .dockerignore deploy/compose.yaml deploy/Caddyfile deploy/backup.sh "$stage"
cp build/libs/tomato-0.0.1-SNAPSHOT.jar "$stage/tomato.jar"
# The time in the jar must not decide whether it is copied, so the content is compared.
rsync --archive --checksum --compress "$stage/" "$server:$APP/"

# The present image stays as tomato:previous, for the way back.
# shellcheck disable=SC2029
ssh "$server" "cd $APP && (docker image tag tomato tomato:previous 2>/dev/null || true) \
    && docker compose up --detach --build --wait --remove-orphans && docker compose ps && docker image prune --force >/dev/null"
echo 'started. Now warm it up and check it: SIM_ORDERS=20 SIM_RIDERS=15 SIM_SILENT_RIDERS=2 SIM_SECONDS=2 SIM_SPEED=200 ./simulator.py https://NAME'
