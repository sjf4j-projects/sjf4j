#!/usr/bin/env bash
set -euo pipefail

usage() {
  cat <<EOF
Usage: bash $0 <smoke|quick> [output-directory]

  smoke  Run one short, no-fork pass to validate every equality/hash case.
  quick  One fork, two warmups and two measurements for diagnostic performance.

The benchmark compares Map, Jackson2, Jackson3, Gson and JSON-P on the same
fixture sizes. Results default to build/performance/external-equality/<profile>/.
EXTERNAL_EQUALITY_SKIP_BUILD=1 reuses the existing testbench JMH jar.
EOF
}

if [[ $# -eq 1 && ( "$1" == "-h" || "$1" == "--help" ) ]]; then
  usage
  exit 0
fi
if [[ $# -lt 1 || $# -gt 2 ]] ||
   [[ "$1" != "smoke" && "$1" != "quick" ]]; then
  usage >&2
  exit 2
fi

PROFILE="$1"
OUT_DIR="${2:-build/performance/external-equality/$PROFILE}"
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
VERSION="$("$JAVA_BIN" -version 2>&1 | head -n 1)"
if ! [[ "$VERSION" =~ \"25([.\"]|$) ]]; then
  echo "JDK 25 required; found: $VERSION" >&2
  exit 1
fi

if [[ "${EXTERNAL_EQUALITY_SKIP_BUILD:-0}" != "1" ]]; then
  ./gradlew :sjf4j-testbench:jmhJar
fi
JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -type f -name '*-jmh.jar' -print | sort | head -n 1)"
if [[ -z "$JAR" ]]; then
  echo "JMH jar not found under sjf4j-testbench/build/libs" >&2
  exit 1
fi

case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
esac

mkdir -p "$OUT_DIR"
RESULT="$OUT_DIR/external-equality.json"
LOG="$OUT_DIR/external-equality.log"
META="$OUT_DIR/external-equality.meta.md"
rm -f "$RESULT"

cat > "$META" <<EOF
# External Equality Benchmark

- Source: org.sjf4j.testbench.node.ExternalEqualityBenchmark
- Git SHA: $(git rev-parse HEAD)
- Date (UTC): $(date -u +'%Y-%m-%dT%H:%M:%SZ')
- Java: $VERSION
- OS / architecture: $(uname -s) / $(uname -m)
- Hardware: $(uname -a)
- Profile: $PROFILE
- Backends: Map, Jackson2, Jackson3, Gson, JSON-P
- Fixture sizes: 32 / 256 array elements; nested object members
- Workloads: equal, different, hash, uniqueItems, duplicateItems
- Expected JMH cases: 50
- Quick results are diagnostic only, not a release performance baseline.
EOF

SELECTOR='^org\\.sjf4j\\.testbench\\.node\\.ExternalEqualityBenchmark\\.(equal|different|hash|unique|duplicate)$'
echo "External Equality $PROFILE: 50 JMH cases"
"$JAVA_BIN" -jar "$JAR" "$SELECTOR" -t 1 \
  -p backend=map,jackson2,jackson3,gson,jsonp -p size=32,256 \
  "${ARGS[@]}" -rf json -rff "$RESULT" 2>&1 | tee "$LOG"

python3 - "$RESULT" "$PROFILE" <<'PY'
import json
import math
import sys

path, profile = sys.argv[1], sys.argv[2]
backends = ("map", "jackson2", "jackson3", "gson", "jsonp")
sizes = ("32", "256")
methods = ("equal", "different", "hash", "unique", "duplicate")
with open(path, encoding="utf-8") as fp:
    rows = json.load(fp)

expected = {(method, backend, size)
            for method in methods for backend in backends for size in sizes}
actual = set()
for row in rows:
    name = row["benchmark"].rsplit(".", 1)[-1]
    params = row["params"]
    key = (name, params["backend"], params["size"])
    if key in actual:
        raise SystemExit(f"Duplicate JMH case: {key}")
    actual.add(key)
    metric = row["primaryMetric"]
    if metric["scoreUnit"] != "ns/op" or not math.isfinite(metric["score"]) or metric["score"] <= 0:
        raise SystemExit(f"Invalid latency metric: {key}")
    if profile == "quick":
        raw = metric.get("rawData", [])
        if len(raw) != 1 or len(raw[0]) != 2:
            raise SystemExit(f"Missing Quick fork samples: {key}")
        allocation = row.get("secondaryMetrics", {}).get("gc.alloc.rate.norm")
        if allocation is None or allocation.get("scoreUnit") != "B/op":
            raise SystemExit(f"Missing allocation metric: {key}")
if actual != expected:
    raise SystemExit(f"Expected {len(expected)} cases, got {len(actual)} "
                     f"(missing={expected - actual}, extra={actual - expected})")

print(f"Verified {len(rows)} External Equality JMH cases.")
print()
print("| Workload | Backend | Size | ns/op | B/op |")
print("| --- | --- | ---: | ---: | ---: |")
for row in sorted(rows, key=lambda r: (
        r["benchmark"].rsplit(".", 1)[-1],
        r["params"]["size"], r["params"]["backend"])):
    metric = row["primaryMetric"]
    alloc = row.get("secondaryMetrics", {}).get("gc.alloc.rate.norm", {}).get("score")
    alloc_text = f"{alloc:.1f}" if alloc is not None else "n/a"
    print(f"| {row['benchmark'].rsplit('.', 1)[-1]} | {row['params']['backend']} | "
          f"{row['params']['size']} | {metric['score']:.1f} | {alloc_text} |")
PY

echo "Results and metadata: $OUT_DIR"
