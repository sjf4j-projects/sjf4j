#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
PROFILE="${1:-quick}"
case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
  full)  ARGS=(-f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc) ;;
  *) echo "Usage: $0 <smoke|quick|full>" >&2; exit 2 ;;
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
  echo "Run: ${GITHUB_RUN_ID:-local} (attempt ${GITHUB_RUN_ATTEMPT:-local})"
  echo "Commit: $(git rev-parse HEAD)"
  uname -a
  command -v lscpu >/dev/null && lscpu || true
  "$JAVA_BIN" -version 2>&1
} > "$OUT/runner.txt"

"$JAVA_BIN" -jar "$JAR" '^org\.sjf4j\.testbench\.schema\.SchemaStreamingBenchmark\.jackson2_' \
  -t 1 "${ARGS[@]}" -foe true -rf json -rff "$OUT/results.json" \
  2>&1 | tee "$OUT/benchmark.log"

python3 - "$OUT/results.json" "$PROFILE" <<'PY' | tee "$OUT/report.md"
import json, math, sys
path, profile = sys.argv[1:]
rows = json.load(open(path, encoding="utf-8"))
expected = {"jackson2_networknt", "jackson2_runtime", "jackson2_streaming", "jackson2_dynamic_streaming"}
prefix = "org.sjf4j.testbench.schema.SchemaStreamingBenchmark."
assert len(rows) == 4
results = {}
for row in rows:
    name = row["benchmark"].removeprefix(prefix)
    metric = row["primaryMetric"]
    assert name in expected and name not in results
    assert metric["scoreUnit"] == "us/op" and math.isfinite(metric["score"]) and metric["score"] > 0
    if profile != "smoke":
        forks, iterations = (3, 5) if profile == "full" else (1, 2)
        assert len(metric["rawData"]) == forks and all(len(f) == iterations for f in metric["rawData"])
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        assert alloc["scoreUnit"] == "B/op" and math.isfinite(alloc["score"]) and alloc["score"] >= 0
    results[name] = row
assert results.keys() == expected, expected - results.keys()

print(f"## Streaming Validating / {profile}: 4 Creek cases")
if profile == "smoke":
    print("Smoke validates fixture equivalence and benchmark wiring only; no timing report.")
    sys.exit()

def latency(name):
    metric = results[name]["primaryMetric"]
    if profile != "full":
        return metric["score"]
    means = [sum(fork) / len(fork) for fork in metric["rawData"]]
    return sum(sorted(means)[:2]) / 2

def allocation(name):
    return results[name]["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]

names = ("jackson2_networknt", "jackson2_runtime", "jackson2_streaming", "jackson2_dynamic_streaming")
scores = {name: latency(name) for name in names}
allocs = {name: allocation(name) for name in names}
print(("Best 2 Mean (fastest two of three fork means)" if profile == "full" else "JMH mean (Quick diagnostic)") + " (µs/op); allocation is untrimmed B/op.")
print("| Implementation | Latency (µs/op) | NetworkNT / implementation | Runtime / implementation | APT Streaming / implementation | Allocation (B/op) |")
print("|---|---:|---:|---:|---:|---:|")
for name, label in zip(names, ("Jackson2 + NetworkNT", "Jackson2 + SJF4J Runtime", "Jackson2 + SJF4J Streaming", "Jackson2 + SJF4J Dynamic Streaming")):
    print(f"| {label} | {scores[name]:.3f} | {scores['jackson2_networknt']/scores[name]:.2f}x | {scores['jackson2_runtime']/scores[name]:.2f}x | {scores['jackson2_streaming']/scores[name]:.2f}x | {allocs[name]:.0f} |")
print("\nAll methods consume the same Jackson2-serialized Creek byte array. Parsing and validation are timed; schema/validator initialization is not.")
PY

# Prepare once outside JMH; subsequent runs reuse the pinned local files.
bash scripts/prepare-schema-fixtures.sh
"$JAVA_BIN" -jar "$JAR" '^org\.sjf4j\.testbench\.schema\.SchemaStreamingBenchmark\.realworld_' -t 1 "${ARGS[@]}" -foe true -rf json -rff "$OUT/realworld-results.json" 2>&1 | tee "$OUT/realworld-benchmark.log"

python3 - "$OUT/realworld-results.json" "$PROFILE" <<'PY' | tee -a "$OUT/report.md"
import json, math, sys
rows = json.load(open(sys.argv[1], encoding="utf-8"))
profile = sys.argv[2]
datasets = ("stylecop", "gitpod-configuration", "ansible-meta", "openapi")
names = ("networknt", "corvus", "runtime", "compiled", "streaming")
results = {}
for row in rows:
    name = row["benchmark"].rsplit(".realworld_", 1)[1]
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
print("\n## Real-world schema streaming / " + profile + ": 20 cases")
if profile == "smoke":
    print("Smoke validates all fixtures and benchmark wiring only.")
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
    print("| Implementation | Latency (µs/op) | NetworkNT / implementation | Corvus / implementation | Allocation (B/op) |")
    print("|---|---:|---:|---:|---:|")
    for name in names:
        row = results[dataset, name]
        score = latency(row)
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
        print(f"| {name} | {score:.3f} | {latency(results[dataset, 'networknt'])/score:.2f}x | {latency(results[dataset, 'corvus'])/score:.2f}x | {alloc:.0f} |")
PY

if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  cat "$OUT/report.md" >> "$GITHUB_STEP_SUMMARY"
fi
