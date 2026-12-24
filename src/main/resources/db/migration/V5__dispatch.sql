-- How many places are in use: open offers and accepted orders that are not finished. A place that is
-- released twice breaks the constraint instead of silently leaving a wrong number.
ALTER TABLE riders
    ADD COLUMN load int NOT NULL DEFAULT 0,
    ADD CONSTRAINT load_within_capacity CHECK (load BETWEEN 0 AND capacity);

CREATE TABLE offers (
    id          uuid        PRIMARY KEY DEFAULT uuidv7(),
    order_id    uuid        NOT NULL REFERENCES orders (id),
    rider_id    uuid        NOT NULL REFERENCES riders (id),
    status      text        NOT NULL DEFAULT 'PENDING' CHECK (status IN
                    ('PENDING', 'ACCEPTED', 'EXPIRED', 'CANCELLED')),
    created_at  timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    accepted_at timestamptz,
    ended_at    timestamptz,
    CONSTRAINT ends_after_it_starts CHECK (expires_at > created_at),
    CONSTRAINT accepted_has_a_time CHECK (status <> 'ACCEPTED' OR accepted_at IS NOT NULL),
    CONSTRAINT ended_has_a_time CHECK ((ended_at IS NOT NULL) = (status IN ('EXPIRED', 'CANCELLED')))
);

-- Never two riders for one order, whatever the application does.
CREATE UNIQUE INDEX one_live_offer_per_order ON offers (order_id) WHERE status IN ('PENDING', 'ACCEPTED');
-- Who was asked before.
CREATE INDEX offers_of_an_order ON offers (order_id);
-- Riders ask for their open offers all the time.
CREATE INDEX open_offers_of_a_rider ON offers (rider_id) WHERE status = 'PENDING';

-- One row for each order that still needs a rider. See ADR-0004.
CREATE TABLE dispatch_jobs (
    order_id    uuid        PRIMARY KEY REFERENCES orders (id),
    ready_since timestamptz NOT NULL,
    due_at      timestamptz NOT NULL,
    -- Searches without a free rider since the last offer.
    tries       int         NOT NULL DEFAULT 0
);

CREATE INDEX due_jobs ON dispatch_jobs (due_at);

-- Orders that became ready before there was a dispatch.
INSERT INTO dispatch_jobs (order_id, ready_since, due_at)
SELECT id, updated_at, now() FROM orders WHERE status = 'READY' AND rider_id IS NULL;
