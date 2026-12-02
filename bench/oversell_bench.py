#!/usr/bin/env python3
"""Fire N concurrent single-unit orders at one or more SmartStore instances.

Seeds a fresh product with --stock units directly in the database, sends
--orders POST /api/orders requests from --workers threads, spread round-robin
over the given instance URLs, then reads the final stock and order rows back
from the database. Prints one JSON line with correctness and latency figures.

Standard library only, apart from the MySQL CLI (`mysql` or `mariadb`) used
to seed and verify, so the numbers do not depend on the application's view.
"""
import argparse
import json
import shutil
import subprocess
import threading
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor


def sql(args, query):
    client = shutil.which("mariadb") or shutil.which("mysql")
    cmd = [client, "-h", args.db_host, "-P", str(args.db_port), "-u", args.db_user,
           f"-p{args.db_password}", "-N", "-B", args.db_name, "-e", query]
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout.strip()


def percentile(values, p):
    if not values:
        return None
    s = sorted(values)
    k = max(0, min(len(s) - 1, round(p / 100 * len(s) + 0.5) - 1))
    return s[k]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--urls", nargs="+", required=True, help="instance base URLs, e.g. http://127.0.0.1:8081")
    ap.add_argument("--orders", type=int, default=1000)
    ap.add_argument("--stock", type=int, default=100)
    ap.add_argument("--workers", type=int, default=100)
    ap.add_argument("--label", default="")
    ap.add_argument("--db-host", default="127.0.0.1")
    ap.add_argument("--db-port", type=int, default=3306)
    ap.add_argument("--db-user", default="store")
    ap.add_argument("--db-password", default="store")
    ap.add_argument("--db-name", default="store_bench")
    args = ap.parse_args()

    name = f"bench-{time.time_ns()}"
    sql(args, f"INSERT INTO products (name, category, brand, price, stock) VALUES ('{name}', 'Bench', 'Bench', 100, {args.stock})")
    product_id = int(sql(args, f"SELECT id FROM products WHERE name = '{name}'"))

    latencies, statuses, lock = [], {"OK": 0, "ERROR": 0, "HTTP_ERROR": 0}, threading.Lock()
    start = threading.Event()

    def one(i):
        url = args.urls[i % len(args.urls)] + "/api/orders"
        body = json.dumps({"customerId": 10_000 + i, "productId": product_id, "quantity": 1}).encode()
        req = urllib.request.Request(url, data=body, headers={"Content-Type": "application/json"}, method="POST")
        start.wait()
        t0 = time.perf_counter()
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                status = json.loads(r.read()).get("status", "ERROR")
        except Exception:
            status = "HTTP_ERROR"
        dt = (time.perf_counter() - t0) * 1000
        with lock:
            latencies.append(dt)
            statuses[status] = statuses.get(status, 0) + 1

    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = [pool.submit(one, i) for i in range(args.orders)]
        time.sleep(0.5)  # let every worker reach start.wait()
        t_start = time.perf_counter()
        start.set()
        for f in futures:
            f.result()
        wall = time.perf_counter() - t_start

    final_stock = int(sql(args, f"SELECT stock FROM products WHERE id = {product_id}"))
    order_rows = int(sql(args, f"SELECT COUNT(*) FROM orders WHERE product_id = {product_id}"))
    oversold = max(0, order_rows - args.stock)
    if statuses["HTTP_ERROR"]:
        raise SystemExit(f"{statuses['HTTP_ERROR']} requests failed at the HTTP level; "
                         "the run measures the setup, not the strategy, so it is not recorded")
    print(json.dumps({
        "label": args.label, "instances": len(args.urls), "orders": args.orders, "stock": args.stock,
        "accepted": statuses["OK"], "rejected": statuses["ERROR"], "http_errors": statuses["HTTP_ERROR"],
        "order_rows": order_rows, "final_stock": final_stock, "oversold": oversold,
        "consistent": order_rows == args.stock - final_stock,
        "throughput_rps": round(args.orders / wall, 1),
        "p50_ms": round(percentile(latencies, 50), 1), "p95_ms": round(percentile(latencies, 95), 1),
        "p99_ms": round(percentile(latencies, 99), 1),
    }))


if __name__ == "__main__":
    main()
