#!/usr/bin/env bash
# Sends every request of the Postman collection to the running application and checks the answers.
# Needs Node.js, jq and the demo users of scripts/seed.sh. Usage: scripts/run-postman.sh [FOLDER]
# A folder other than Auth needs tokens, so Auth always runs first.
set -euo pipefail
cd "$(dirname "$0")/.."

readonly NEWMAN=newman@6.2.3
readonly COLLECTION=postman/tomato-live-api.postman_collection.json
readonly ENVIRONMENT=postman/local.postman_environment.json

setting() {
    local value
    value=$(sed -n "s/^$1=//p" .env | tail -n 1)
    [[ -n $value ]] || { echo "$1 is not set in .env" >&2; exit 1; }
    printf '%s' "$value"
}

# The passwords go through a private temporary file. As arguments, every process list would show them.
umask 077
filled=$(mktemp --suffix=.json)
trap 'rm -f "$filled"' EXIT
seed_password=$(setting TOMATO_SEED_PASSWORD)
admin_password=$(setting TOMATO_ADMIN_PASSWORD)
SEED=$seed_password ADMIN=$admin_password jq --arg url "http://localhost:${SERVER_PORT:-8080}" '
    {base_url: $url, seed_password: env.SEED, admin_password: env.ADMIN} as $local
    | .values |= map(.value = ($local[.key] // .value))' "$ENVIRONMENT" >"$filled"

folders=()
if [[ $# -gt 0 ]]; then
    folders=(--folder Auth --folder "$1")
fi
npx --yes "$NEWMAN" run "$COLLECTION" --environment "$filled" --reporters cli --reporter-cli-no-banner "${folders[@]}"
