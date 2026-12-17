#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
PROFILE="${1:-quick}"
DATASET="${2:-all}"
case "$DATASET" in
  all) DATASET_ARGS=() ;;
  creek|stylecop|gitpod-configuration|ansible-meta|openapi) DATASET_ARGS=(-p "dataset=$DATASET") ;;
  *) echo "Unknown dataset: $DATASET" >&2; exit 2 ;;
esac
case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
  full)  ARGS=(-f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc) ;;
  *) echo "Usage: $0 <smoke|quick|full> [dataset|all]" >&2; exit 2 ;;
esac

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if [[ "$("$JAVA_BIN" -version 2>&1 | head -n 1)" != *'"25'* ]]; then
  echo "JDK 25 required" >&2; exit 1
fi
if [[ "${STREAMING_VALIDATING_SKIP_BUILD:-0}" != 1 ]]; then
  ./gradlew :sjf4j-testbench:jmhJar
fi
JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -name '*-jmh.jar' -print | sort | head -n 1)"
test -f "$JAR"

OUT="build/performance/schema-streaming"
mkdir -p "$OUT"
{
  echo "Profile: $PROFILE"
  echo "Dataset: $DATASET"
  echo "Run: ${GITHUB_RUN_ID:-local} (attempt ${GITHUB_RUN_ATTEMPT:-local})"
  echo "Commit: $(git rev-parse HEAD)"
  uname -a
  command -v lscpu >/dev/null && lscpu || true
  "$JAVA_BIN" -version 2>&1
} > "$OUT/runner.txt"

"$JAVA_BIN" -jar "$JAR" '^org\.sjf4j\.testbench\.schema\.SchemaStreamingBenchmark\.' -t 1 "${ARGS[@]}" "${DATASET_ARGS[@]}" -foe true -rf json -rff "$OUT/results.json" 2>&1 | tee "$OUT/benchmark.log"

python3 - "$OUT/results.json" "$PROFILE" "$DATASET" <<'PY' | tee "$OUT/report.md"
import json, math, sys
rows = json.load(open(sys.argv[1], encoding="utf-8"))
profile = sys.argv[2]
datasets = ("creek", "stylecop", "gitpod-configuration", "ansible-meta", "openapi")
if sys.argv[3] != "all":
    assert sys.argv[3] in datasets
    datasets = (sys.argv[3],)
names = ("networknt", "corvus", "runtime", "dynamic_node", "dynamic_streaming", "compiled_streaming")
results = {}
for row in rows:
    name = row["benchmark"].rsplit(".", 1)[1]
    dataset = row["params"]["dataset"]
    key = (dataset, name)
    assert dataset in datasets and name in names and key not in results
    metric = row["primaryMetric"]
    assert metric["scoreUnit"] == "us/op" and math.isfinite(metric["score"]) and metric["score"] > 0
    if profile != "smoke":
        forks, iterations = (3, 5) if profile == "full" else (1, 2)
        assert len(metric["rawData"]) == forks and all(len(f) == iterations for f in metric["rawData"])
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        assert alloc["scoreUnit"] == "B/op" and math.isfinite(alloc["score"]) and alloc["score"] >= 0
    results[key] = row
assert set(results) == {(d, n) for d in datasets for n in names}
print(f"\n## Schema streaming / {profile}: {len(results)} cases")
if profile == "smoke":
    print("Smoke validates selected fixtures and benchmark wiring only.")
    sys.exit()
def latency(row):
    metric = row["primaryMetric"]
    if profile != "full":
        return metric["score"]
    means = [sum(fork) / len(fork) for fork in metric["rawData"]]
    return sum(sorted(means)[:2]) / 2
print("One operation is a full dataset pass; parsing and validation are timed.")
for dataset in datasets:
    print("\n### " + dataset)
    print("| Implementation | Latency (µs/op) | NetworkNT / implementation | Corvus / implementation | APT Streaming / implementation | Allocation (B/op) |")
    print("|---|---:|---:|---:|---:|---:|")
    for name in names:
        row = results[dataset, name]
        score = latency(row)
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
        print(f"| {name} | {score:.3f} | {latency(results[dataset, 'networknt'])/score:.2f}x | {latency(results[dataset, 'corvus'])/score:.2f}x | {latency(results[dataset, 'compiled_streaming'])/score:.2f}x | {alloc:.0f} |")
PY

if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  cat "$OUT/report.md" >> "$GITHUB_STEP_SUMMARY"
fi
