# Oversell benchmark

1,000 customers each order one unit of a product that has 100 in stock, all at
once. A correct system accepts exactly 100 orders, ends with stock 0, and has
exactly 100 order rows. The same test runs with one application instance and
with two instances sharing one database, for each reservation strategy
(`inventory.strategy`, see `store3/src/main/java/com/smartstore/inventory/`).

## Results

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

5 measured runs per row after 2 unrecorded warm-up runs. Raw data: `results.jsonl`.

**What this shows.** Atomic SQL, pessimistic row locking and optimistic
versioning never oversold, with one instance or two. A JVM `synchronized` lock
is correct with one instance and oversold by 24–38 units with two, because each
JVM has its own lock and the database knows about neither.

**What it does not show.** A throughput ranking. Everything (load generator, two
JVMs, database) shared one 4-core machine, and the medians differ by less than
the run-to-run spread. Telling the strategies apart on speed needs separate
machines and more contention than one hot row with 100 units.

## Setup

- MariaDB 10.11 (MySQL protocol, InnoDB), default configuration
- Spring Boot 3.3 on OpenJDK 21, default Tomcat and HikariCP pool sizes
- Order transaction at READ COMMITTED (required by the optimistic strategy; see `OrderService`)
- Load: `oversell_bench.py`, 100 client threads, requests spread round-robin across instances.
  Stock and order rows are read back from the database, not from the API.
- A run with any HTTP-level error is rejected, not recorded.

## Reproduce

```bash
mvn -f store3/pom.xml -DskipTests package
mysql -uroot -e "CREATE DATABASE store_bench; CREATE USER 'store'@'%' IDENTIFIED BY 'store'; GRANT ALL ON store_bench.* TO 'store'@'%';"
bench/run_bench.sh          # RUNS=5 WARMUP=2 by default; appends to bench/results.jsonl
python3 bench/summarize.py  # prints the table above
```
