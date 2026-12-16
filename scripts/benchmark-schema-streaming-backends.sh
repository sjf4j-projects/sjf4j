#!/usr/bin/env bash
set -euo pipefail

PROFILE="${1:-quick}"
BACKEND="${2:-JACKSON2}"
case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
  full) ARGS=(-f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc) ;;
  *) echo "Usage: $0 <smoke|quick|full> <BACKEND>" >&2; exit 2 ;;
esac
case "$BACKEND" in
  JACKSON2|JACKSON3|FASTJSON2|GSON|JSONP|SIMPLE) ;;
  *) echo "Unsupported backend: $BACKEND" >&2; exit 2 ;;
esac
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
if [[ "$("$JAVA_BIN" -version 2>&1 | head -n 1)" != *'"25'* ]]; then
  echo "JDK 25 required" >&2; exit 1
fi
if [[ "${STREAMING_SKIP_BUILD:-0}" != 1 ]]; then
  ./gradlew :sjf4j-testbench:jmhJar
fi
JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -name '*-jmh.jar' -print | sort | head -n 1)"
test -f "$JAR"
OUT="build/performance/schema-streaming-backends/$BACKEND"
mkdir -p "$OUT"
{
  echo "Profile: $PROFILE"
  echo "Backend: $BACKEND"
  echo "Run: ${GITHUB_RUN_ID:-local} (attempt ${GITHUB_RUN_ATTEMPT:-local})"
  git rev-parse HEAD
  uname -a
  command -v lscpu >/dev/null && lscpu || true
  "$JAVA_BIN" -version 2>&1
} > "$OUT/runner.txt"
"$JAVA_BIN" -jar "$JAR" '^org\.sjf4j\.testbench\.schema\.SchemaStreamingBackends\.' \
  -p backend="$BACKEND" -t 1 "${ARGS[@]}" -foe true -rf json -rff "$OUT/results.json" \
  2>&1 | tee "$OUT/benchmark.log"

python3 - "$OUT/results.json" "$PROFILE" "$BACKEND" <<'PY' | tee "$OUT/report.md"
import json, math, sys
path, profile, backend = sys.argv[1:]
rows = json.load(open(path, encoding="utf-8"))
methods = ("raw_runtime", "raw_compiled", "streaming")
sizes = ("10", "1024")
workloads = ("direct", "hybrid", "invalid_head")
expected = {(m, s, w) for m in methods for s in sizes for w in workloads}
results = {}
for row in rows:
    p = row["params"]
    key = (row["benchmark"].rsplit(".", 1)[1], p["sizeKb"], p["workload"])
    metric = row["primaryMetric"]
    assert p["backend"] == backend and key not in results
    assert metric["scoreUnit"] == "us/op" and math.isfinite(metric["score"]) and metric["score"] > 0
    if profile != "smoke":
        forks, iterations = (3, 5) if profile == "full" else (1, 2)
        assert len(metric["rawData"]) == forks and all(len(f) == iterations for f in metric["rawData"])
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        assert alloc["scoreUnit"] == "B/op" and math.isfinite(alloc["score"]) and alloc["score"] >= 0
    results[key] = row
assert results.keys() == expected, (expected - results.keys(), results.keys() - expected)
print(f"## Streaming Validator {backend} / {profile}: {len(rows)} cases")
if profile == "smoke":
    print("Smoke validates setup and equivalence only; no timing report.")
    sys.exit()
def latency(m, s, w):
    metric = results[m,s,w]["primaryMetric"]
    if profile != "full":
        return metric["score"]
    means = [sum(fork) / len(fork) for fork in metric["rawData"]]
    return sum(sorted(means)[:2]) / 2
def allocation(m, s, w):
    return results[m,s,w]["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
print(("Best 2 Mean (fastest two of three fork means)" if profile == "full" else "JMH mean (Quick diagnostic)") + " (µs/op); allocation uses untrimmed JMH B/op.")
print("All versions use the same serialized bytes and exact numbers; raw variants parse the complete OBNT before validation.")
for title, cases in (("Valid documents (complete scan)", ("direct", "hybrid")),
                     ("Invalid first record (Streaming can stop early)", ("invalid_head",))):
    print(f"\n### {title}")
    print("| KiB | Workload | Raw + Runtime | Raw + Compiled | Streaming | Runtime / Streaming | Compiled / Streaming | Runtime B/op | Compiled B/op | Streaming B/op |")
    print("|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    for s in sizes:
        for w in cases:
            r,c,t = [latency(m,s,w) for m in methods]
            ra,ca,ta = [allocation(m,s,w) for m in methods]
            print(f"| {s} | {w} | {r:.3f} | {c:.3f} | {t:.3f} | {r/t:.2f}x | {c/t:.2f}x | {ra:.0f} | {ca:.0f} | {ta:.0f} |")
PY
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  cat "$OUT/report.md" >> "$GITHUB_STEP_SUMMARY"
fi
