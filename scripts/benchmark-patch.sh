#!/usr/bin/env bash
set -euo pipefail

PROFILE="${1:-smoke}"
GROUP="${2:-all}"
OUT_ROOT="${3:-build/performance/patch}"
case "$PROFILE" in
  smoke) ARGS=(-f 0 -wi 0 -i 1 -r 50ms) ;;
  quick) ARGS=(-f 1 -wi 2 -i 2 -w 200ms -r 200ms -prof gc) ;;
  full) ARGS=(-f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc) ;;
  *) echo "Usage: $0 <smoke|quick|full> [all|diff|apply] [output-directory]" >&2; exit 2 ;;
esac
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"
VERSION="$("$JAVA_BIN" -version 2>&1 | head -n 1)"
if ! [[ "$VERSION" =~ \"25([.\"]|$) ]]; then
  echo "JDK 25 required; found: $VERSION" >&2
  exit 1
fi

if [[ "$GROUP" == all ]]; then
  if [[ "${PATCH_SKIP_BUILD:-0}" != 1 ]]; then
    ./gradlew :sjf4j-testbench:jmhJar
  fi
  for group in apply diff; do
    PATCH_SKIP_BUILD=1 bash "$0" "$PROFILE" "$group" "$OUT_ROOT/$group"
  done
  exit 0
fi

case "$GROUP" in
  diff)
    SELECTOR='^org\.sjf4j\.testbench\.patch\.FabienPatchDiffComparisonBenchmark\..*$'
    PARAMS=()
    ;;
  apply)
    SELECTOR='^org\.sjf4j\.testbench\.patch\.FabienPatchApplyComparisonBenchmark\..*$'
    PARAMS=()
    ;;
  *) echo "Unknown group: $GROUP" >&2; exit 2 ;;
esac
if [[ "${PATCH_SKIP_BUILD:-0}" != 1 ]]; then
  ./gradlew :sjf4j-testbench:jmhJar
fi
JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -type f -name '*-jmh.jar' -print | sort | head -n 1)"
[[ -n "$JAR" ]] || { echo "JMH jar not found" >&2; exit 1; }
mkdir -p "$OUT_ROOT"
RESULT="$OUT_ROOT/patch-$GROUP.json"
LOG="$OUT_ROOT/patch-$GROUP.log"
rm -f "$RESULT"
{
  echo "Suite version: 2 (Fabien Users)"
  echo "Group: $GROUP"
  echo "Profile: $PROFILE"
  echo "Git: $(git rev-parse HEAD)"
  echo "Run: ${GITHUB_RUN_ID:-local} (attempt ${GITHUB_RUN_ATTEMPT:-local})"
  echo "UTC: $(date -u +'%Y-%m-%dT%H:%M:%SZ')"
  echo "zjsonpatch: io.github.vishwakarma:zjsonpatch:0.6.4"
  echo "Jackson2: benchmark dependency resolution (see Gradle dependency report)"
  uname -a
  "$JAVA_BIN" -version 2>&1
  if command -v lscpu >/dev/null 2>&1; then lscpu; fi
  if [[ -r /proc/self/status ]]; then grep Cpus_allowed_list /proc/self/status || true; fi
  if command -v free >/dev/null 2>&1; then free -h; fi
  if command -v sysctl >/dev/null 2>&1; then sysctl -n machdep.cpu.brand_string 2>/dev/null || true; fi
  echo "Working tree clean: $(if [[ -z "$(git status --porcelain)" ]]; then echo yes; else echo no; fi)"
} > "$OUT_ROOT/runner.txt"

"$JAVA_BIN" -jar "$JAR" "$SELECTOR" "${PARAMS[@]}" -t 1 -foe true "${ARGS[@]}" \
  -rf json -rff "$RESULT" 2>&1 | tee "$LOG"

python3 scripts/analyze-patch-benchmark.py "$PROFILE" "$GROUP" "$RESULT" "$LOG" \
  --output "$OUT_ROOT/report.md"
