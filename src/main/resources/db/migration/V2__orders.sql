CREATE TABLE orders (
    id              uuid             PRIMARY KEY DEFAULT uuidv7(),
    customer_id     uuid             NOT NULL REFERENCES customers (id),
    restaurant_id   uuid             NOT NULL REFERENCES restaurants (id),
    rider_id        uuid             REFERENCES riders (id),
    status          text             NOT NULL DEFAULT 'PLACED' CHECK (status IN
                        ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED', 'DELIVERY_FAILED')),
    total           numeric(10, 2)   NOT NULL CHECK (total > 0),
    lat             double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng             double precision NOT NULL CHECK (lng BETWEEN -180 AND 180),
    idempotency_key text             NOT NULL,
    -- The whole body, unknown fields included. A repeated key is compared with it. May hold personal data.
    request         jsonb            NOT NULL,
    reason          text,
    refund_due      boolean          NOT NULL DEFAULT false,
    created_at      timestamptz      NOT NULL DEFAULT now(),
    updated_at      timestamptz      NOT NULL DEFAULT now(),
    CONSTRAINT one_order_per_key UNIQUE (customer_id, idempotency_key),
    CONSTRAINT carried_by_a_rider CHECK (
        rider_id IS NOT NULL OR status NOT IN ('PICKED_UP', 'DELIVERED', 'DELIVERY_FAILED')),
    CONSTRAINT reason_for_an_early_end CHECK (
        (reason IS NOT NULL) = (status IN ('CANCELLED', 'DELIVERY_FAILED'))),
    CONSTRAINT refund_only_after_an_early_end CHECK (NOT refund_due OR reason IS NOT NULL)
);

-- The legal changes of DOM-0001. The application decides who may make them; this table stops a wrong statement.
CREATE TABLE order_transitions (
    from_status text NOT NULL,
    to_status   text NOT NULL,
    PRIMARY KEY (from_status, to_status)
);

INSERT INTO order_transitions (from_status, to_status) VALUES
    ('PLACED', 'ACCEPTED'),
    ('ACCEPTED', 'READY'),
    ('READY', 'PICKED_UP'),
    ('PICKED_UP', 'DELIVERED'),
    ('PICKED_UP', 'DELIVERY_FAILED'),
    ('PLACED', 'CANCELLED'),
    ('ACCEPTED', 'CANCELLED'),
    ('READY', 'CANCELLED');

CREATE FUNCTION refuse_illegal_order_status() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'PLACED' THEN
            RAISE EXCEPTION 'a new order must be PLACED, not %', NEW.status USING ERRCODE = 'check_violation';
        END IF;
    ELSIF NEW.status <> OLD.status AND NOT EXISTS (
        SELECT FROM order_transitions WHERE from_status = OLD.status AND to_status = NEW.status
    ) THEN
        RAISE EXCEPTION 'illegal order status change from % to %', OLD.status, NEW.status
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER legal_order_status BEFORE INSERT OR UPDATE OF status ON orders
    FOR EACH ROW EXECUTE FUNCTION refuse_illegal_order_status();

CREATE TABLE order_events (
    number      bigint      GENERATED ALWAYS AS IDENTITY,
    order_id    uuid        NOT NULL REFERENCES orders (id),
    from_status text,
    to_status   text        NOT NULL,
    -- Empty when the system made the change, such as after a payment.
    actor_id    uuid        REFERENCES accounts (id),
    created_at  timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (order_id, number)
);
