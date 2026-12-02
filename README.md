# SmartStore ERP

A Spring Boot backend for a small store: products, orders, suppliers, production
orders, reports and exports, with dashboards for admin, staff and customers.

The interesting part is not the CRUD. It is making sure the store **cannot sell
stock it does not have**, even when many customers order at once and the
application runs on more than one server.

## The hard part

Placing an order means "check there is enough stock, then take it". Done as two
steps, two customers can both see the last unit and both buy it. The original
`placeOrder` did exactly that: read stock, check, insert the order, write
`stock - quantity`, with no transaction.

A test that sends 100 simultaneous single-unit orders for a product with 10 in
stock **accepted 85, 67 and 100 orders** in three runs against MariaDB
(commit `08227d4`). After the fix, **20 of 20 runs accept exactly 10**.

The obvious fixes are not all equal:

| Approach | One server | Two servers | Why |
|---|---|---|---|
| `synchronized` in Java | correct | **oversells** | The lock lives in one JVM's memory; the other server never sees it |
| Optimistic (version column, retry) | correct | correct | Needs READ COMMITTED: under MySQL's default REPEATABLE READ the retry re-reads a stale snapshot and never succeeds (verified: 100 attempts exhausted) |
| Pessimistic (`SELECT … FOR UPDATE`) | correct | correct | Buyers of one product queue on the row lock until commit |
| **Atomic SQL** (default) | correct | correct | `UPDATE products SET stock = stock - ? WHERE id = ? AND stock >= ?` checks and takes in one statement |

All four are implemented behind one interface (`inventory/`) and selectable with
`inventory.strategy`, so they can be compared on the same code path.

## Results

1,000 customers order one unit each of a product with 100 in stock, against one
server and against two servers sharing the database (5 measured runs per row,
after 2 warm-up runs; MariaDB 10.11, Java 21, one 4-core machine):

| Strategy | Instances | Runs | Accepted (of 1,000, stock 100) | Oversold | Consistent | Throughput req/s (median) | p50 ms | p95 ms | p99 ms |
|---|---|---|---|---|---|---|---|---|---|
| atomic | 1 | 5 | 100 | 0 | yes | 769 | 113 | 264 | 347 |
| atomic | 2 | 5 | 100 | 0 | yes | 933 | 95 | 222 | 292 |
| pessimistic | 1 | 5 | 100 | 0 | yes | 1080 | 79 | 203 | 262 |
| pessimistic | 2 | 5 | 100 | 0 | yes | 944 | 93 | 225 | 288 |
| optimistic | 1 | 5 | 100 | 0 | yes | 1188 | 67 | 239 | 309 |
| optimistic | 2 | 5 | 100 | 0 | yes | 878 | 78 | 338 | 461 |
| synchronized | 1 | 5 | 100 | 0 | yes | 838 | 108 | 252 | 316 |
| synchronized | 2 | 5 | 124–138 | 24–38 | no | 795 | 112 | 285 | 326 |

**Correctness is the result; speed is not ranked.** Load generator, two JVMs and
the database shared one 4-core machine, and differences between the correct
strategies are within run-to-run noise. Details and raw data: [`bench/`](bench/).

## Payment without holding locks

Payments came from a separate repo, [E-Commerce-System](https://github.com/pranayr710/E-Commerce-System)
(strategy interface, factory, card / PayPal / bank-transfer processors). Merged
naively, the charge would run inside the order transaction and keep the product
row locked while waiting on a payment provider. Instead an order is three steps:

```
1. transaction     claim idempotency key · reserve stock · insert order PENDING
2. no transaction  charge the payment method
3. transaction     COMPLETED  — or —  CANCELLED and stock returned
```

| What goes wrong | What happens |
|---|---|
| Payment declined, or the provider throws | Order cancelled, stock returned |
| The app dies between steps 1 and 3 | A sweep cancels orders PENDING for over 10 min (`orders.pending-timeout`) and returns their stock |
| Payment succeeds after the sweep already cancelled the order | The charge is refunded; stock is not returned twice |
| A retry arrives while the first attempt is still paying | `409 IN_PROGRESS`; once it finishes, retries get the stored result |

Every cancellation is a conditional update on `status = 'PENDING'`, so stock is
returned at most once however these interleave. Reports count only `COMPLETED`
orders. The providers are simulated (approve up to a configurable limit, decline
above it); there is no real payment integration.

## What else changed

- **Idempotent orders.** An optional `Idempotency-Key` header makes retries safe:
  the same key and body return the first response and place no second order;
  the same key with a different body gets 422; concurrent duplicates place one
  order. The key is stored in the same transaction as the order.
- **Authorization.** Previously no endpoint checked the caller: anyone could set
  stock, create staff accounts, or order as any customer (the customer id came
  from the request body). Now: server-side sessions with Spring Security, per-role
  rules on every endpoint (deny by default), the buyer taken from the session,
  CSRF tokens, no wildcard CORS, and an HttpOnly SameSite session cookie.
- **Transactions.** The stock reservation and the order row commit or roll back
  together; a failed insert gives the units back.
- **Dashboard figures were fake.** The admin summary's weekly sales chart was a
  hardcoded list of numbers, and "best seller" was the first product in the table.
  Both are now computed from completed orders.
- **Data fix.** Sales no longer reset `last_stock_in`, which had made every sale
  look like a restock in the inventory-aging report.

## Access rules

| Role | Can |
|---|---|
| Anonymous | pages, sign up as customer, log in |
| Customer | browse products, place orders (as themselves), read their own orders |
| Staff | browse, restock, see all orders, production orders, alerts, read suppliers |
| Admin | everything above, product and supplier management, reports, exports, create staff |

## Tests

31 test methods (34 test cases), all against a real MySQL-compatible database
because locking and isolation are what they exercise:

| Test | Checks |
|---|---|
| `OversellTest` | 100 buyers, 10 units, every strategy: exactly 10 orders, stock 0 |
| `OrderRollbackTest` | a failing order insert leaves stock unchanged |
| `IdempotencyTest` | retry, conflicting reuse (422), replayed errors, 20 concurrent duplicates |
| `AuthorizationTest` | role rules, own-orders only, buyer from session, CSRF, login/logout |
| `OrderPoolExhaustionTest` | 20 concurrent orders over HTTP with a 3-connection pool do not deadlock (regression for an open-session-in-view bug the benchmark found) |
| `PaymentFlowTest` | approve, decline, provider failure, crash recovery, refund after expiry, in-flight duplicate, reports |
| `AuthServiceTest` | BCrypt hashing and legacy password migration |

CI runs them against MySQL 8.0 (`.github/workflows/ci.yml`).

## Run it

```bash
# MySQL or MariaDB with a database and user
mysql -uroot -e "CREATE DATABASE store_db; CREATE USER 'store'@'%' IDENTIFIED BY 'store'; GRANT ALL ON store_db.* TO 'store'@'%';"
cd store3
DB_USERNAME=store DB_PASSWORD=store mvn spring-boot:run
# http://localhost:8080  (demo logins: admin/admin123, staff1/staff123; customers sign up)
```

Tests need a database too (defaults: `store_test` on localhost, user `store`/`store`;
override with `IT_DB_URL`, `IT_DB_USERNAME`, `IT_DB_PASSWORD`):

```bash
mvn -f store3/pom.xml verify
```

Upgrading an existing database (new tables are created automatically):

```sql
ALTER TABLE products ADD COLUMN version INT NOT NULL DEFAULT 0;
ALTER TABLE orders ADD COLUMN payment_method VARCHAR(20), ADD COLUMN payment_reference VARCHAR(64),
  ADD INDEX idx_orders_status_date (status, date);
-- only if idempotency_keys was created by an earlier version of this branch:
ALTER TABLE idempotency_keys ADD COLUMN order_id INT;
```

## Stack

Java 21 · Spring Boot 3.3 · Spring Security · JdbcTemplate (plus Spring Data JPA
for the entity model) · MySQL 8 / MariaDB 10.11 · JUnit 5 · static HTML dashboards
(Tailwind, Chart.js).

## Limitations

- Benchmarks ran on one machine; they demonstrate correctness, not production capacity.
- Sessions are in each server's memory, so with two servers a user must log in to
  each (a sticky load balancer or a shared session store would remove this).
- Idempotency keys are never expired; a real deployment would delete old ones.
- Payment providers are simulated; a real one would also need webhooks for
  asynchronous outcomes and reconciliation of charges the app never heard back about.
- One product per order; multi-item orders would need to reserve rows in a fixed
  order to avoid deadlocks.
- The dashboards load Tailwind from its CDN play script, which is meant for
  development, not production.
