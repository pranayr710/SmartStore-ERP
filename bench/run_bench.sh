#!/usr/bin/env bash
# Runs the oversell benchmark for every strategy with one and with two
# application instances sharing one database. Needs a built jar
# (mvn -f store3/pom.xml -DskipTests package) and a MySQL/MariaDB user that can
# create the store_bench database. Results are appended to bench/results.jsonl.
set -euo pipefail
cd "$(dirname "$0")/.."
JAR=$(ls store3/target/*.jar | grep -v original | head -1)
DB_URL=${DB_URL:-jdbc:mysql://127.0.0.1:3306/store_bench}
RUNS=${RUNS:-5}
WARMUP=${WARMUP:-2}   # unrecorded runs per configuration, so the JIT has compiled the hot paths
OUT=bench/results.jsonl

PIDS=()
port_free() { ! (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null; }
start_instance() {  # port strategy; runs in this shell so the JVM is our child
  port_free "$1" || { echo "port $1 is still in use" >&2; exit 1; }
  java -jar "$JAR" --server.port="$1" --inventory.strategy="$2" \
    --spring.datasource.url="$DB_URL" --spring.datasource.username=store --spring.datasource.password=store \
    > "bench/instance-$1.log" 2>&1 &
  PIDS+=($!)
  for _ in $(seq 1 60); do
    kill -0 "${PIDS[-1]}" 2>/dev/null || { echo "instance on $1 exited; see bench/instance-$1.log" >&2; exit 1; }
    curl -sf "http://127.0.0.1:$1/api/orders/today-sales" >/dev/null && return 0
    sleep 1
  done
  echo "instance on $1 did not start" >&2; exit 1
}
stop_instances() {
  kill "${PIDS[@]}" 2>/dev/null || true
  wait "${PIDS[@]}" 2>/dev/null || true
  PIDS=()
  for port in 8081 8082; do for _ in $(seq 1 30); do port_free "$port" && break; sleep 1; done; done
}
trap stop_instances EXIT

for strategy in ${STRATEGIES:-atomic pessimistic optimistic synchronized}; do
  for instances in 1 2; do
    start_instance 8081 "$strategy"
    urls=(http://127.0.0.1:8081)
    if [ "$instances" = 2 ]; then
      start_instance 8082 "$strategy"
      urls+=(http://127.0.0.1:8082)
    fi
    for _ in $(seq 1 "$WARMUP"); do
      python3 bench/oversell_bench.py --urls "${urls[@]}" --label warmup > /dev/null
    done
    for run in $(seq 1 "$RUNS"); do
      python3 bench/oversell_bench.py --urls "${urls[@]}" --label "$strategy/$instances/run$run" | tee -a "$OUT"
    done
    stop_instances
  done
done
