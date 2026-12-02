#!/usr/bin/env python3
"""Summarise bench/results.jsonl into a Markdown table (median over runs)."""
import json
import statistics
import sys
from collections import defaultdict

path = sys.argv[1] if len(sys.argv) > 1 else "bench/results.jsonl"
groups = defaultdict(list)
for line in open(path):
    r = json.loads(line)
    strategy, instances, _ = r["label"].split("/")
    groups[(strategy, int(instances))].append(r)

print("| Strategy | Instances | Runs | Accepted (of 1,000, stock 100) | Oversold | Consistent | Throughput req/s (median) | p50 ms | p95 ms | p99 ms |")
print("|---|---|---|---|---|---|---|---|---|---|")
for (strategy, instances), rs in sorted(groups.items(), key=lambda kv: (["atomic", "pessimistic", "optimistic", "synchronized"].index(kv[0][0]), kv[0][1])):
    med = lambda k: statistics.median(r[k] for r in rs)
    accepted = sorted({r["accepted"] for r in rs})
    oversold = sorted({r["oversold"] for r in rs})
    print(f"| {strategy} | {instances} | {len(rs)} | {'–'.join(map(str, [accepted[0], accepted[-1]])) if len(accepted) > 1 else accepted[0]} "
          f"| {'–'.join(map(str, [oversold[0], oversold[-1]])) if len(oversold) > 1 else oversold[0]} "
          f"| {'yes' if all(r['consistent'] for r in rs) else 'no'} | {med('throughput_rps'):.0f} | {med('p50_ms'):.0f} | {med('p95_ms'):.0f} | {med('p99_ms'):.0f} |")
