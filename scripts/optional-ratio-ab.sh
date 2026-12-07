#!/usr/bin/env bash
set -euo pipefail

GROUP="$1"
ROOT="$(pwd)"
OUT="$ROOT/optional-ratio-results"
mkdir -p "$OUT"
# Exact historical pre-Optional and Runtime-only revisions, then current main.
LABELS=(before runtime current)
SHAS=(6cd63d2f15161b49241b6c78113dd9f431009449 c3bf71bf1219abdb794341924392575ad59804ff 83f74e678c07a3c74e536d26be09954a946f70b1)
WORK="$(mktemp -d)"
trap 'for label in "${LABELS[@]}"; do git worktree remove --force "$WORK/$label" 2>/dev/null || true; done; rm -rf "$WORK"' EXIT
{
  lscpu
  java -version 2>&1
  if [[ "$GROUP" == native-* ]]; then native-image --version; fi
  for i in "${!LABELS[@]}"; do echo "${LABELS[$i]} ${SHAS[$i]}"; done
} > "$OUT/environment.txt"

# Build all versions before timing so compilation does not overlap measurements.
for i in "${!LABELS[@]}"; do
  label="${LABELS[$i]}"
  sha="${SHAS[$i]}"
  git cat-file -e "$sha^{commit}" 2>/dev/null || git fetch origin "$sha"
  git worktree add --detach "$WORK/$label" "$sha"
  (
    cd "$WORK/$label"
    if [[ "$GROUP" == native-* ]]; then
      ./gradlew :sjf4j-testbench:nativeCompile -PbindingNativeImage=true \
        '-PnativeBenchmark=org.sjf4j.testbench.binding.fabien.Fabien(ReadBenchmark.read|WriteBenchmark.write)'
    else
      ./gradlew :sjf4j-testbench:jmhJar
    fi
    ./gradlew --stop
  ) 2>&1 | tee "$OUT/$label-build.log"
done

ARGS=(-t 1 -f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc -rf json -foe true)
PARAMS=()
case "$GROUP" in
  schema)
    SELECTOR='CreekSchemaBenchmark\.(jsonNode_isValid_(networknt|runtime)|map_isValid_(runtime|compiled)|pojo_isValid_(runtime|compiled)|roundtrip_(jackson|compiled|isValid_runtime|isValid_compiled))$'
    ;;
  map|jsonnode)
    SELECTOR="PathFullBenchmark\.${GROUP}_(direct|wildcard|descendant|filter|slice)_(jayway|runtime|compiled)$"
    PARAMS=(-p sizeKb=1,10,100)
    ;;
  pojo)
    SELECTOR='PathFullBenchmark\.pojo_(direct|wildcard|descendant|filter|slice)_(runtime|compiled)$'
    PARAMS=(-p sizeKb=1,100)
    ;;
  parse)
    SELECTOR='PathFullBenchmark\.parse_(sjf4j|jayway)$'
    ;;
  gson-write)
    SELECTOR='FabienWriteBenchmark\.write$'
    PARAMS=(-p backend=gson -p implementation=native,runtime,compiled -p model=users,clients -p shape=pojo,map -p sizeKb=1,100 -p seed=12345)
    ;;
  native-jackson2-write)
    SELECTOR='FabienWriteBenchmark\.write$'
    PARAMS=(-p backend=jackson2 -p implementation=native,runtime,compiled -p model=users,clients -p shape=pojo -p sizeKb=1,100 -p seed=12345)
    ;;
  *) exit 2 ;;
esac

for label in "${LABELS[@]}"; do
  (
    cd "$WORK/$label"
    if [[ "$GROUP" == native-* ]]; then
      IMAGE=sjf4j-testbench/build/native/nativeCompile/sjf4j-benchmark-native
      for run in 1 2 3; do
        "$IMAGE" "$SELECTOR" -t 1 -f 0 -wi 5 -i 5 -w 1s -r 1s -rf json -foe true \
          "${PARAMS[@]}" -rff "$OUT/$label-$run.json" 2>&1 | tee "$OUT/$label-$run.log"
      done
    else
      JAR="$(find sjf4j-testbench/build/libs -maxdepth 1 -name '*-jmh.jar' -print -quit)"
      test -n "$JAR"
      java -jar "$JAR" "$SELECTOR" "${ARGS[@]}" "${PARAMS[@]}" \
        -rff "$OUT/$label.json" 2>&1 | tee "$OUT/$label.log"
    fi
  )
done
