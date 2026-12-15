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
OUT="build/performance/streaming-navigator/$BACKEND"
mkdir -p "$OUT"
{
  echo "Profile: $PROFILE"
  echo "Backend: $BACKEND"
  git rev-parse HEAD
  uname -a
  command -v lscpu >/dev/null && lscpu || true
  "$JAVA_BIN" -version 2>&1
} > "$OUT/runner.txt"
"$JAVA_BIN" -jar "$JAR" '^org\.sjf4j\.testbench\.path\.StreamingNavigatorBackends\.' \
  -p backend="$BACKEND" -t 1 "${ARGS[@]}" -foe true -rf json -rff "$OUT/results.json" \
  2>&1 | tee "$OUT/benchmark.log"

python3 - "$OUT/results.json" "$PROFILE" "$BACKEND" <<'PY' | tee "$OUT/report.md"
import json, math, sys
path, profile, backend = sys.argv[1:]
rows = json.load(open(path, encoding="utf-8"))
direct_queries = ("name", "users")
descendant_queries = ("descendant_names", "descendant_users")
raw_query = "descendant_raw"
direct_impls = ("raw_runtime", "streaming")
impls = ("raw_runtime", "raw_compiled", "partial_compiled", "typed_compiled", "streaming")
raw_impls = ("raw_runtime", "raw_compiled", "streaming")
methods = [f"{q}_{impl}" for q in direct_queries for impl in (*direct_impls, "early")]
methods += [f"{q}_{impl}" for q in descendant_queries for impl in (*impls, "early")]
methods += [f"{raw_query}_{impl}" for impl in (*raw_impls, "early")]
expected = {(m, s, p) for m in methods for s in ("10", "1024") for p in ("head", "tail")}
results = {}
for row in rows:
    params = row["params"]
    key = (row["benchmark"].rsplit(".", 1)[1], params["sizeKb"], params["position"])
    metric = row["primaryMetric"]
    assert params["backend"] == backend and key not in results
    assert metric["scoreUnit"] == "us/op" and math.isfinite(metric["score"]) and metric["score"] > 0
    if profile != "smoke":
        forks, iterations = (3, 5) if profile == "full" else (1, 2)
        assert len(metric["rawData"]) == forks and all(len(x) == iterations for x in metric["rawData"])
        alloc = row["secondaryMetrics"]["gc.alloc.rate.norm"]
        assert alloc["scoreUnit"] == "B/op" and math.isfinite(alloc["score"]) and alloc["score"] >= 0
    results[key] = row
assert results.keys() == expected, (expected - results.keys(), results.keys() - expected)
print(f"## Streaming Navigator {backend} / {profile}: {len(rows)} cases")
if profile == "smoke":
    print("Smoke validates setup and equivalence only; no timing report.")
    sys.exit()
def score(m,s,p):
    metric = results[m,s,p]["primaryMetric"]
    if profile != "full":
        return metric["score"]
    means = [sum(fork) / len(fork) for fork in metric["rawData"]]
    return sum(sorted(means)[:2]) / 2
def alloc(m,s,p):
    return results[m,s,p]["secondaryMetrics"]["gc.alloc.rate.norm"]["score"]
print(("Best 2 Mean (fastest two of three fork means)" if profile == "full" else "JMH mean (Quick diagnostic)") + " (µs/op); ratios = baseline / streaming, higher is better. Allocation uses untrimmed JMH B/op.")
print()
def table(qs, modes, labels):
    baselines = labels[:-1]
    header = ["KiB", "Position", "Query", *labels,
              *(f"{label} / Streaming" for label in baselines),
              *(f"{label} B/op" for label in labels)]
    print("| " + " | ".join(header) + " |")
    print("|---:|---|---|" + "---:|" * (len(header) - 3))
    for s in ("10","1024"):
        for p in ("head","tail"):
            for q in qs:
                m = [f"{q}_{mode}" for mode in modes]
                v = [score(i,s,p) for i in m]
                a = [alloc(i,s,p) for i in m]
                cells = [s, p, q, *(f"{x:.3f}" for x in v),
                         *(f"{x/v[-1]:.2f}x" for x in v[:-1]),
                         *(f"{x:.0f}" for x in a)]
                print("| " + " | ".join(cells) + " |")

print("### Direct Get / Find (representative main suite)")
table(direct_queries, direct_impls, ("Raw Runtime", "Streaming"))
print()
print("### Descendant typed results (same input; raw and partial baselines preserve unknown padding)")
print("Raw Runtime = raw Binder + Runtime Navigator; Raw Compiled = same raw Binder + Compiled Navigator and explicit result conversion; Partial Compiled = typed users, raw padding; Full Compiled = fully typed Binder + Compiled Navigator.")
table(descendant_queries, impls, ("Raw Runtime", "Raw Compiled", "Partial Compiled", "Full Compiled", "Streaming"))
print()
print("### Raw structural terminal ($..users)")
table((raw_query,), raw_impls, ("Raw Runtime", "Raw Compiled", "Streaming"))
print()
print("### Early completion vs full scan (different document-consumption contracts)")
print("| KiB | Position | Query | Full streaming µs/op | Early µs/op | Full / early | Full B/op | Early B/op |")
print("|---:|---|---|---:|---:|---:|---:|---:|")
for s in ("10","1024"):
    for p in ("head","tail"):
        for q in (*direct_queries, *descendant_queries, raw_query):
            fm,em=f"{q}_streaming",f"{q}_early"
            full,early=score(fm,s,p),score(em,s,p)
            print(f"| {s} | {p} | {q} | {full:.3f} | {early:.3f} | {full/early:.2f}x | {alloc(fm,s,p):.0f} | {alloc(em,s,p):.0f} |")
PY
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  cat "$OUT/report.md" >> "$GITHUB_STEP_SUMMARY"
fi
