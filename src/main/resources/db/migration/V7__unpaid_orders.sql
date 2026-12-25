-- Finds the few unpaid orders among all finished ones. An order leaves this index when it is paid.
CREATE INDEX orders_unpaid ON orders (created_at) WHERE status = 'PLACED';
