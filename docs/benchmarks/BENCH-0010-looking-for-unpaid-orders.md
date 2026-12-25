---
id: BENCH-0010
title: What looking for unpaid orders costs
type: benchmark
status: draft
visibility: public
summary: One search among a million finished orders with and without an index, the size of that index, and what it costs when an order is created.
code: [src/main/resources/db/migration/V7__unpaid_orders.sql, src/main/java/com/indiaai/tomato/orders/OrderRepository.java]
tests: []
related: [ADR-0016]
supersedes: []
superseded_by: []
---

# Question

The application looks once a minute for orders that nobody has paid (ADR-0016). Is that expensive when there are very many orders, and does the index for it slow down new ones?

# Expectation

Not written down before the run, which is a mistake in the method. What was said before: "hardly any cost".

# Setup

25 December 2026, laptop with 2 cores (4 threads). PostgreSQL 19 in a container with 700 MB and `shared_buffers` 256 MB, all migrations up to V6. 1,000,000 delivered orders over 20 days (20 days at 50,000 orders a day), 1,000 unpaid young ones and 100 unpaid old ones.

# Results

| | Without the index | With it |
|---|---|---|
| Search that finds 100 old orders | 121 ms, 26,000 pages of 8 kB | 0.08 ms, 22 pages for the index scan |
| Search that finds nothing | not measured; it reads the whole table as well | 0.02 ms, 2 pages |
| Size | none | 168 kB. The table has 207 MB |
| New orders, 4 clients for 8 seconds, two runs each | 368 and 360 a second | 426 and 399 a second |

The first search without the index took 1.9 seconds, because the data was new and PostgreSQL had to tidy up the pages.

# What it means

- **The search costs nothing that can be noticed,** because the index holds only orders that wait for a payment. It does not grow with the number of finished orders.
- **Without the index it would still work:** 0.12 seconds a minute for a million orders. The index is there so that it stays small with ten million.
- **The faster inserts with the index are noise,** not a gain. The runs were short and one after the other. They only show that there is no large loss.

# What was not measured

The payment of an order takes it out of the index. That is one more small write for each payment, and was not measured alone.

# Repeat it

In an empty database with the migrations, after filling `orders`:

```sql
EXPLAIN (ANALYZE, BUFFERS)
SELECT id FROM orders WHERE status = 'PLACED' AND created_at < now() - interval '1 hour'
ORDER BY created_at LIMIT 100 FOR NO KEY UPDATE SKIP LOCKED;
```

Once with the index `orders_unpaid`, and once after `DROP INDEX orders_unpaid`. Never on the server.

# History

- 2026-12-25: measured before the decision, written down after it.
