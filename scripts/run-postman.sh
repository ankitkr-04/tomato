#!/usr/bin/env bash
# Sends every request of the Postman collections to the running application and checks the answers.
# Needs Node.js, jq and the demo users of scripts/seed.sh. Usage: scripts/run-postman.sh [FOLDER]
# FOLDER is one of Tomato Live API. It needs tokens, so Auth always runs first.
set -euo pipefail
cd "$(dirname "$0")/.."

readonly NEWMAN=newman@6.2.3
readonly API=postman/tomato-live-api.postman_collection.json
readonly SCENARIOS=postman/tomato-live-scenarios.postman_collection.json
readonly ENVIRONMENT=postman/local.postman_environment.json

setting() {
    local value
    value=$(sed -n "s/^$1=//p" .env | tail -n 1)
    [[ -n $value ]] || { echo "$1 is not set in .env" >&2; exit 1; }
    printf '%s' "$value"
}

# The secrets go through a private temporary file. As arguments, every process list would show them.
umask 077
filled=$(mktemp --suffix=.json)
trap 'rm -f "$filled"' EXIT
seed_password=$(setting TOMATO_SEED_PASSWORD)
admin_password=$(setting TOMATO_ADMIN_PASSWORD)
webhook_secret=$(setting TOMATO_PAYMENT_WEBHOOK_SECRET)
SEED=$seed_password ADMIN=$admin_password WEBHOOK=$webhook_secret jq --arg url "http://localhost:${SERVER_PORT:-8080}" '
    {base_url: $url, seed_password: env.SEED, admin_password: env.ADMIN, payment_webhook_secret: env.WEBHOOK} as $local
    | .values |= map(.value = ($local[.key] // .value))' "$ENVIRONMENT" >"$filled"

# Usage: run COLLECTION [newman options]
run() {
    npx --yes "$NEWMAN" run "$@" --environment "$filled" --reporters cli --reporter-cli-no-banner
}

if [[ $# -gt 0 ]]; then
    run "$API" --folder Auth --folder "$1"
else
    run "$API"
    run "$SCENARIOS"
fi
