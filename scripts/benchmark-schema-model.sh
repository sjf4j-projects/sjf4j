#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
PROFILE="${1:-quick}"
DATASET="${2:-creek}"
case "$DATASET" in
  creek|ansible-meta-full) METHODS='(validate|bytes)_(generated|raw_compiled|networknt|corvus|streaming|handwritten)' ;;
  openapi) METHODS='(validate|bytes)_(generated|raw_compiled|networknt|corvus|streaming)' ;;
  *) echo "Usage: $0 <smoke|quick|full> <creek|ansible-meta-full|openapi>" >&2; exit 2 ;;
esac
case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
  full) ARGS=(-f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc) ;;
  *) echo "Unknown profile: $PROFILE" >&2; exit 2 ;;
esac
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if [[ "$("$JAVA_BIN" -version 2>&1 | head -n 1)" != *'"25'* ]]; then
  echo "JDK 25 required" >&2; exit 1
fi
./gradlew :sjf4j-testbench:jmhJar
JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -name '*-jmh.jar' -print -quit)"
test -f "$JAR"
OUT="$PWD/build/performance/schema-model/$DATASET"
mkdir -p "$OUT/generated"
{
  echo "Profile: $PROFILE"
  echo "Dataset: $DATASET"
  echo "Commit: $(git rev-parse HEAD)"
  lscpu || true
  "$JAVA_BIN" -version 2>&1
} > "$OUT/runner.txt"

# Export generated sources for comparison with handwritten models. Compilation is
# in JMH Level.Trial setup, never part of a measured operation.
if [[ "$PROFILE" == smoke ]]; then
  EXPORT=(-Dsjf4j.compiler.sourceDir="$OUT/generated")
  FORK_EXPORT=()
else
  EXPORT=()
  FORK_EXPORT=(-jvmArgsAppend "-Dsjf4j.compiler.sourceDir=$OUT/generated")
fi
"$JAVA_BIN" "${EXPORT[@]}" -jar "$JAR" "^org\\.sjf4j\\.testbench\\.schema\\.SchemaModelBenchmark\\.$METHODS$" \
    -p "dataset=$DATASET" -t 1 "${ARGS[@]}" "${FORK_EXPORT[@]}" -foe true -rf json -rff "$OUT/results.json" \
    2>&1 | tee "$OUT/benchmark.log"

python3 - "$OUT" "$PROFILE" "$DATASET" <<'PY' | tee "$OUT/report.md"
import json, math, re, sys
from pathlib import Path
out, profile, dataset = Path(sys.argv[1]), sys.argv[2], sys.argv[3]
rows = json.loads((out / "results.json").read_text())
methods = {"validate": ["generated", "raw_compiled", "networknt", "corvus"],
           "bytes": ["generated", "raw_compiled", "networknt", "corvus", "streaming"]}
if dataset != "openapi":
    for names in methods.values():
        names.append("handwritten")
expected = {f"{group}_{name}" for group, names in methods.items() for name in names}
results = {r["benchmark"].rsplit(".", 1)[1]: r for r in rows}
assert set(results) == expected and len(rows) == len(expected)
for row in rows:
    assert row["params"]["dataset"] == dataset
    metric = row["primaryMetric"]
    assert metric["scoreUnit"] == "us/op" and math.isfinite(metric["score"]) and metric["score"] > 0
    if profile != "smoke":
        forks, iterations = (3, 5) if profile == "full" else (1, 2)
        assert len(metric["rawData"]) == forks and all(len(f) == iterations for f in metric["rawData"])
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        assert alloc["scoreUnit"] == "B/op" and math.isfinite(alloc["score"]) and alloc["score"] >= 0
print(f"## Schema model / {dataset} / {profile}: {len(rows)} cases")
models = sorted(set(re.findall(r"MODEL dataset=[^\\r\\n]+", (out / "benchmark.log").read_text())))
assert len(models) == 1, models
print()
print(models[0])
if "pojos=0 jojos=0" in models[0]:
    print("\nNo specialized class emitted: generated is a raw/ generic representation, not a typed-model result.")
if profile == "smoke":
    print("\nSmoke verifies fixtures and wiring only.")
    sys.exit()

def latency(name):
    metric = results[name]["primaryMetric"]
    if profile != "full":
        return metric["score"]
    means = sorted(sum(f) / len(f) for f in metric["rawData"])
    return sum(means[:2]) / 2

print("\nOne operation validates the whole dataset; generated sources/compilation are outside timing.")
for group, names in methods.items():
    print("\n### " + ("Validate only" if group == "validate" else "Parse + Validate"))
    print("| Implementation | Latency (µs/op) | Implementation / generated | Allocation (B/op) |")
    print("|---|---:|---:|---:|")
    base = latency(group + "_generated")
    for name in names:
        key = group + "_" + name
        print(f"| {name} | {latency(key):.3f} | {latency(key)/base:.2f}x | "
              f"{results[key]['secondaryMetrics']['gc.alloc.rate.norm']['score']:.0f} |")
PY
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  cat "$OUT/report.md" >> "$GITHUB_STEP_SUMMARY"
fi
