---
id: DOM-0002
title: Offer lifecycle
type: domain
status: approved
visibility: public
summary: States of a rider offer, the 30-second acceptance window, and what a late or repeated accept returns.
code: [src/main/java/com/indiaai/tomato/dispatch/OfferStatus.java, src/main/java/com/indiaai/tomato/dispatch/OfferRepository.java, src/main/java/com/indiaai/tomato/dispatch/OfferService.java, src/main/java/com/indiaai/tomato/dispatch/Dispatcher.java, src/main/resources/db/migration/V5__dispatch.sql]
tests: [src/test/java/com/indiaai/tomato/dispatch/OfferTests.java, src/test/java/com/indiaai/tomato/dispatch/DispatchRaceTests.java]
related: [ADR-0011, ADR-0004, ADR-0005, DOM-0001, DOM-0003, SPEC-0004]
supersedes: []
superseded_by: []
---

# Definitions

- **Offer:** one order proposed to one rider.
- **PENDING:** waiting for the rider. **ACCEPTED:** the rider took the order.
- **DECLINED**, **EXPIRED**, **CANCELLED:** ended without this rider taking the order.
- **Live:** PENDING or ACCEPTED. **Open:** PENDING and not past `expires_at`.

# Rules

1. An offer starts PENDING with `expires_at` 30 seconds after creation, by database time.
2. Legal transitions: PENDING to ACCEPTED, DECLINED, EXPIRED or CANCELLED; ACCEPTED to CANCELLED when the order is cancelled.
3. Accept succeeds only for the offered rider, while PENDING and before `expires_at`.
4. An accept after `expires_at` fails with 409, even if the expiry job has not run yet.
5. The same rider repeating a successful accept gets 200 with the same result.
6. A rider whose offer for an order was declined or expired is not offered that order again while another eligible rider exists. When none is left, a rider becomes eligible again once 30 seconds have passed since that offer ended. The wait is a setting (SPEC-0004).
7. The rider's offer list shows only open offers.

# Enforcement

| Rule | Database | Transaction or lock | Application | Verifying test |
|---|---|---|---|---|
| 2 | Status check constraint | Conditional update on PENDING | None | `DispatchRaceTests`: accept against expiry and against cancellation, both orders |
| 3, 4 | None | Conditional update comparing `expires_at` with `clock_timestamp()`, run after the order and offer locks are held | Rider taken from the token | `OfferTests`: accept after the end, before and after the expiry step. `DispatchRaceTests`: accept that waits for the order or the offer until after the end |
| 5 | None | Read the offer when the update matches nothing | None | `OfferTests` in sequence, `DispatchRaceTests` in parallel |
| 6 | None | Excluded in the rider query | None | `OfferTests`: skipped while another is free, asked again when none is and the wait is over |

# Failure and concurrency considerations

- `now()` is fixed at transaction start. An accept that waited for a lock would be judged by an old time, so the check uses `clock_timestamp()`.
- A single conditional update is not enough. If it waits for a lock whose holder changes nothing, PostgreSQL does not evaluate the condition again: in a test on 19.0 such an update accepted an offer after its expiry. Locking first and updating in a second statement rejected it. The accept flow must therefore lock the order **and the offer** before the statement that checks `expires_at`.
- Accept and expiry can meet at the 30-second mark. Both need the offer to be PENDING, so only one succeeds.

# Open questions

None.

# History

- 2026-12-22: proposed. Not approved.
- 2026-12-24: the owner agreed that there is no decline endpoint in version 1, so DECLINED is not reached yet, and that the list shows only open offers.
- 2026-12-24: the wait before asking the same rider again is a setting, as the owner asked; 30 seconds by default. Approved by the owner on 2026-12-24.
- 2026-12-24: implemented with SPEC-0004, without DECLINED. The rules are unchanged.
