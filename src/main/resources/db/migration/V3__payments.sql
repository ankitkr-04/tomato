CREATE TABLE payment_events (
    -- Chosen by the provider. The primary key is what makes a repeated event harmless.
    event_id    text           PRIMARY KEY CHECK (length(event_id) BETWEEN 1 AND 200),
    order_id    uuid           NOT NULL REFERENCES orders (id),
    amount      numeric(10, 2) NOT NULL CHECK (amount > 0),
    result      text           NOT NULL CHECK (result IN ('ACCEPTED', 'REFUND_DUE', 'ALREADY_PAID')),
    -- Tells a copy of the request from a repeat that the provider signed anew, see SPEC-0006.
    signature   text           NOT NULL CHECK (signature ~ '^[0-9a-f]{64}$'),
    received_at timestamptz    NOT NULL DEFAULT clock_timestamp()
);

-- The primary key does not stop two different events from paying the same order.
CREATE UNIQUE INDEX one_payment_per_order ON payment_events (order_id) WHERE result IN ('ACCEPTED', 'REFUND_DUE');
