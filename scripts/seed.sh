#!/usr/bin/env bash
# Creates demo users and orders for local development through the API of the running application.
# Safe to repeat: existing users stay as they are. Settings: TOMATO_ADMIN_*, TOMATO_SEED_PASSWORD and
# TOMATO_PAYMENT_WEBHOOK_SECRET in .env.
set -euo pipefail
cd "$(dirname "$0")/.."

# Always this machine: users with a shared password must never reach a server by a mistyped address.
readonly API="http://localhost:${SERVER_PORT:-8080}/api"
readonly DUPLICATE=409

fail() {
    echo "Seeding stopped: $*" >&2
    exit 1
}

# Not `source .env`: a password may contain characters that the shell would interpret.
setting() {
    local value
    value=$(sed -n "s/^$1=//p" .env | tail -n 1)
    [[ -n $value ]] || fail "$1 is not set in .env"
    printf '%s' "$value"
}

# Prints the token, or nothing when the login is refused.
login() {
    jq -n --arg username "$1" --arg password "$2" '$ARGS.named' |
        curl -s "$API/auth/login" --json @- | jq -r '.token // empty'
}

# Usage: create ROLE USERNAME [JSON with further fields]
create() {
    local role=$1 username=$2 extra=${3:-"{}"} answer status result
    answer=$(jq -n --arg role "$role" --arg username "$username" --arg password "$seed_password" \
        --argjson extra "$extra" '$ARGS.named | del(.extra) + $extra' |
        curl -s -w '\n%{http_code}' "$API/users" -H "Authorization: Bearer $admin_token" --json @-)
    status=${answer##*$'\n'}
    case $status in
        201) result=created ;;
        "$DUPLICATE") result='already there' ;;
        *) fail "$username was refused with status $status: ${answer%$'\n'*}" ;;
    esac
    [[ -n $(login "$username" "$seed_password") ]] ||
        fail "$username exists with another password than TOMATO_SEED_PASSWORD"
    printf '%-12s %-12s %s\n' "$role" "$username" "$result"
}

[[ -f .env ]] || fail '.env is missing, copy .env.example'
admin_name=$(setting TOMATO_ADMIN_USERNAME)
admin_password=$(setting TOMATO_ADMIN_PASSWORD)
seed_password=$(setting TOMATO_SEED_PASSWORD)
webhook_secret=$(setting TOMATO_PAYMENT_WEBHOOK_SECRET)

curl -s -o /dev/null "$API/me" || fail "nothing answers at $API, start the application first"
admin_token=$(login "$admin_name" "$admin_password")
[[ -n $admin_token ]] || fail 'the admin login of .env was refused'

# Two of each, because many rules are about what one user may see or do with the data of another.
create CUSTOMER customer1 '{"location": {"lat": 12.9750, "lng": 77.6050}}'
create CUSTOMER customer2 '{"location": {"lat": 12.9660, "lng": 77.5870}}'
create RESTAURANT restaurant1 '{"location": {"lat": 12.9716, "lng": 77.5946}}'
create RESTAURANT restaurant2 '{"location": {"lat": 12.9790, "lng": 77.6000}}'
create RIDER rider1 '{"capacity": 2}'
create RIDER rider2 '{"capacity": 1}'

# Usage: order KEY JSON. Prints the order ID. The fixed key makes a second run find the same order.
order() {
    local answer status
    answer=$(curl -s -w '\n%{http_code}' "$API/orders" -H "Authorization: Bearer $customer_token" \
        -H "Idempotency-Key: $1" --json "$2")
    status=${answer##*$'\n'}
    [[ $status == 200 || $status == 201 ]] || fail "order $1 was refused with status $status: ${answer%$'\n'*}"
    jq -r '"\(.id) \(.status)"' <<<"${answer%$'\n'*}"
}

customer_token=$(login customer1 "$seed_password")
restaurant_id=$(curl -s "$API/me" -H "Authorization: Bearer $(login restaurant1 "$seed_password")" | jq -r .id)
placed=$(order seed-placed "{\"restaurant_id\": \"$restaurant_id\", \"total\": 250}")
printf '%-12s %s\n' ORDER "$placed"
cancelled=$(order seed-cancelled "{\"restaurant_id\": \"$restaurant_id\", \"total\": 120}")
if [[ $cancelled == *PLACED ]]; then
    cancelled=$(curl -s "$API/orders/${cancelled% *}/status" -H "Authorization: Bearer $customer_token" \
        --json '{"status": "CANCELLED", "reason": "CHANGED_MIND"}' | jq -r '"\(.id) \(.status)"')
fi
printf '%-12s %s\n' ORDER "$cancelled"

# Pays as the provider would. The event ID belongs to the order, so a second run finds the payment done.
pay() {
    local body time signature
    body="{\"id\": \"seed-$1\", \"type\": \"payment.succeeded\", \"data\": {\"order_id\": \"$1\", \"amount\": $2}}"
    time=$(date +%s)
    # The secret goes through standard input. As an argument, every process list would show it.
    signature=$(TIME=$time BODY=$body node -e '
        const secret = require("fs").readFileSync(0);
        const { TIME, BODY } = process.env;
        console.log(require("crypto").createHmac("sha256", secret).update(`${TIME}.${BODY}`).digest("hex"));
    ' < <(printf '%s' "$webhook_secret"))
    curl -s "$API/payments/webhook" -H "X-Signature: t=$time,v1=$signature" --json "$body" |
        jq -e .result >/dev/null || fail "the payment of order $1 was refused"
}

paid=$(order seed-paid "{\"restaurant_id\": \"$restaurant_id\", \"total\": 180}")
pay "${paid% *}" 180
curl -s "$API/orders/${paid% *}" -H "Authorization: Bearer $customer_token" |
    jq -r '"ORDER        \(.id) \(.status)"'
