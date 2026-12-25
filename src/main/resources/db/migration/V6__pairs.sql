-- The order whose rider was chosen because of the route. NULL for every offer to the nearest rider.
ALTER TABLE offers ADD COLUMN paired_with uuid REFERENCES orders (id);

-- What riders carry or are about to collect. Few rows, however many orders there have been.
CREATE INDEX orders_on_the_way ON orders (rider_id)
    WHERE status IN ('READY', 'PICKED_UP') AND rider_id IS NOT NULL;
