# Using the API

Every endpoint in one table, and one order from the kitchen to the door with commands to copy. The interactive page is <https://tomato.ankitkr.dev/docs>. What each endpoint does in every case stands in its [specification](README.md#specifications).

## All endpoints

| Endpoint | Who | What it does | Details |
|---|---|---|---|
| `POST /api/auth/login` | Everybody | Name and password in, token out (24 hours) | [SPEC-0001](specs/SPEC-0001-auth-and-roles.md) |
| `GET /api/me` | Every user | Who the token belongs to | [SPEC-0001](specs/SPEC-0001-auth-and-roles.md) |
| `POST /api/users` | Admin | Creates a customer, restaurant or rider | [SPEC-0001](specs/SPEC-0001-auth-and-roles.md) |
| `POST /api/orders` | Customer | Places an order. Needs the header `Idempotency-Key` | [SPEC-0002](specs/SPEC-0002-orders.md) |
| `GET /api/orders/{id}` | Those who take part, admin | Reads an order | [SPEC-0002](specs/SPEC-0002-orders.md) |
| `POST /api/orders/{id}/status` | Restaurant, its rider, customer, admin | Moves an order to its next status, or cancels it | [DOM-0001](domain/DOM-0001-order-state-machine.md) |
| `GET /api/orders/{id}/track` | Customer, restaurant, admin | Live view as server-sent events | [SPEC-0005](specs/SPEC-0005-live-tracking.md) |
| `POST /api/payments/webhook` | Payment provider, by signature | Confirms a payment | [SPEC-0006](specs/SPEC-0006-payment-webhook.md) |
| `POST /api/riders/{id}/location` | That rider | Sends the position, every 5 seconds | [SPEC-0003](specs/SPEC-0003-rider-locations.md) |
| `GET /api/riders/{id}/offers` | That rider, admin | Lists open offers | [SPEC-0004](specs/SPEC-0004-dispatch.md) |
| `POST /api/riders/{id}/offers/{offerId}/accept` | That rider | Accepts an offer within 30 seconds | [SPEC-0004](specs/SPEC-0004-dispatch.md) |
| `POST /api/support/ask` | Every user | Answers a question about an order | [SPEC-0007](specs/SPEC-0007-ai-support.md) |
| `GET /api/support/delays` | Admin | Orders that are held up, with the reason | [SPEC-0007](specs/SPEC-0007-ai-support.md) |
| `GET /api/dispatch/surge` | Admin | Where more orders wait than riders are free | [SPEC-0010](specs/SPEC-0010-pairs-and-surge.md) |
| `POST /api/eval/actors` | Everybody, only when switched on | Creates test users with tokens | [SPEC-0008](specs/SPEC-0008-evaluation-hooks.md) |
| `GET /actuator/health` | Everybody | `UP` or `DOWN`, nothing else | [RUN-0004](runbooks/RUN-0004-deployment.md) |

## One order from start to end

For bash or zsh, with `curl` and `jq`. Paste the blocks one after the other.

**1. People.** The hook returns a customer, a restaurant and a rider, each with a token.

```sh
URL=https://tomato.ankitkr.dev
PEOPLE=$(curl -s $URL/api/eval/actors --json '{"riders": 1, "restaurants": 1, "customers": 1, "near": {"lat": 28.61, "lng": 77.20}, "rider_capacity": 2}')
CUSTOMER=$(echo "$PEOPLE" | jq -r '.customers[0].token')
RESTAURANT=$(echo "$PEOPLE" | jq -r '.restaurants[0].token')
RESTAURANT_ID=$(echo "$PEOPLE" | jq -r '.restaurants[0].id')
RIDER=$(echo "$PEOPLE" | jq -r '.riders[0].token')
RIDER_ID=$(echo "$PEOPLE" | jq -r '.riders[0].id')
```

**2. The customer orders.** The same key a second time returns the same order and creates no other.

```sh
ORDER=$(curl -s $URL/api/orders -H "Authorization: Bearer $CUSTOMER" -H "Idempotency-Key: try-$(date +%s)" \
  --json "{\"restaurant_id\": \"$RESTAURANT_ID\", \"total\": 250}" | jq -r .id)
curl -s $URL/api/orders/$ORDER -H "Authorization: Bearer $CUSTOMER" | jq '{id, status, total}'
```

**3. The payment arrives.** Only this signed event accepts an order. The secret is the one the organisers prescribe for this demo server.

```sh
BODY="{\"id\": \"evt-$ORDER\", \"type\": \"payment.succeeded\", \"data\": {\"order_id\": \"$ORDER\", \"amount\": 250}}"
TIME=$(date +%s)
SIGNATURE=$(printf '%s.%s' "$TIME" "$BODY" | openssl dgst -sha256 -hmac whsec_aiopen_r2_test | sed 's/.* //')
curl -s $URL/api/payments/webhook -H "X-Signature: t=$TIME,v1=$SIGNATURE" --json "$BODY" | jq
```

**4. The rider goes online, and the food is ready.** A rider who is silent for 60 seconds is offline and gets no offer.

```sh
curl -s $URL/api/riders/$RIDER_ID/location -H "Authorization: Bearer $RIDER" --json '{"lat": 28.61, "lng": 77.20}' | jq
curl -s $URL/api/orders/$ORDER/status -H "Authorization: Bearer $RESTAURANT" --json '{"status": "READY"}' | jq .status
```

**5. The rider gets the offer and accepts it.** Dispatch works in the background, so the offer appears after a moment.

```sh
sleep 2
OFFER=$(curl -s $URL/api/riders/$RIDER_ID/offers -H "Authorization: Bearer $RIDER" | jq -r '.offers[0].offer_id')
curl -s -X POST $URL/api/riders/$RIDER_ID/offers/$OFFER/accept -H "Authorization: Bearer $RIDER" | jq
```

**6. On the way.** The live view shows the status, the position of the rider and the arrival time. Here it is closed after 4 seconds; a real client keeps it open, and the server ends it after the delivery.

```sh
curl -s $URL/api/orders/$ORDER/status -H "Authorization: Bearer $RIDER" --json '{"status": "PICKED_UP"}' | jq .status
curl -sN --max-time 4 $URL/api/orders/$ORDER/track -H "Authorization: Bearer $CUSTOMER"
```

**7. A question, then the delivery.**

```sh
curl -s $URL/api/support/ask -H "Authorization: Bearer $CUSTOMER" --json "{\"order_id\": \"$ORDER\", \"question\": \"where is my order?\"}" | jq '{answer, answered_by}'
curl -s $URL/api/orders/$ORDER/status -H "Authorization: Bearer $RIDER" --json '{"status": "DELIVERED"}' | jq .status
```

## Errors

Every error has the same form ([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)). Programs should look at `code`; `detail` is for people.

```json
{"type": "about:blank", "title": "Conflict", "status": 409, "detail": "…", "code": "OFFER_EXPIRED"}
```

| Status | Codes | Meaning |
|---|---|---|
| 400 | `MALFORMED_REQUEST`, `VALIDATION_FAILED` | The request cannot be read, or a value is not allowed |
| 401 | `UNAUTHENTICATED`, `INVALID_CREDENTIALS`, `INVALID_SIGNATURE` | No valid token, wrong login, or a forged payment event |
| 403 | `FORBIDDEN` | The role may not do this |
| 404 | `NOT_FOUND` | Does not exist, **or belongs to somebody else**. The answer does not say which |
| 409 | `ILLEGAL_TRANSITION`, `ORDER_NOT_PAID`, `OFFER_EXPIRED`, `OFFER_UNAVAILABLE`, `EVENT_REPLAYED`, `EVENT_ID_REUSED`, `USERNAME_TAKEN` | The request is fine, but not in the present state |
| 422 | `IDEMPOTENCY_KEY_REUSED`, `AMOUNT_MISMATCH` | The key was used for another order, or the amount is not that of the order |
| 429 | `TOO_MANY_REQUESTS`, `TOO_MANY_STREAMS` | Wait as long as `Retry-After` says |
| 503 | `BUSY`, `AI_UNAVAILABLE` | Nothing was changed. Try the same request again shortly |

## Limits

600 requests at once and then 300 a second for each user, 60 questions at once and then 30 a minute, 300 open live views for each user ([SPEC-0009](specs/SPEC-0009-rate-limits.md), [SPEC-0005](specs/SPEC-0005-live-tracking.md)).
