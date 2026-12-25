-- Counts what must never happen after a run of orders. All numbers must be 0. See DOM-0003.
SELECT 'orders with two live offers: ' || count(*) FROM (
    SELECT FROM offers WHERE status IN ('PENDING', 'ACCEPTED') GROUP BY order_id HAVING count(*) > 1)
UNION ALL SELECT 'orders offered to two riders at the same time: ' || count(*) FROM offers a JOIN offers b
    ON a.order_id = b.order_id AND a.id < b.id
    AND tstzrange(a.created_at, a.ended_at) && tstzrange(b.created_at, b.ended_at)
UNION ALL SELECT 'orders accepted twice: ' || count(*) FROM (
    SELECT FROM offers WHERE accepted_at IS NOT NULL GROUP BY order_id HAVING count(*) > 1)
UNION ALL SELECT 'orders whose rider did not accept: ' || count(*) FROM orders WHERE rider_id IS NOT NULL
    AND NOT EXISTS (SELECT FROM offers WHERE order_id = orders.id AND rider_id = orders.rider_id AND status = 'ACCEPTED')
UNION ALL SELECT 'accepted after the end: ' || count(*) FROM offers WHERE accepted_at >= expires_at
UNION ALL SELECT 'riders above their capacity at any moment: ' || count(DISTINCT rider_id) FROM (
    SELECT rider_id, sum(change) OVER (PARTITION BY rider_id ORDER BY at, change) AS places FROM (
            SELECT rider_id, created_at AS at, 1 AS change FROM offers
            UNION ALL SELECT rider_id, ended_at, -1 FROM offers WHERE ended_at IS NOT NULL
            UNION ALL SELECT offers.rider_id, event.created_at, -1 FROM offers
                JOIN order_events event ON event.order_id = offers.order_id AND to_status = 'DELIVERED'
                WHERE status = 'ACCEPTED'))
    JOIN riders ON riders.id = rider_id WHERE places > capacity
UNION ALL SELECT 'riders with a wrong load: ' || count(*) FROM riders WHERE load <> (
    SELECT count(*) FROM offers JOIN orders ON orders.id = order_id WHERE offers.rider_id = riders.id
    AND (offers.status = 'PENDING' OR offers.status = 'ACCEPTED' AND orders.status IN ('READY', 'PICKED_UP')));
