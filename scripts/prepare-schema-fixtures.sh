#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
REV=4e25ddef8a72527defc24eb939af0e2b5f362023
ROOT=build/performance/schema-fixtures
BASE="https://raw.githubusercontent.com/sourcemeta-research/jsonschema-benchmark/$REV/schemas"
mkdir -p "$ROOT"
for dataset in stylecop gitpod-configuration ansible-meta openapi; do
  dir="$ROOT/$dataset"
  mkdir -p "$dir"
  for file in schema.json instances.jsonl; do
    if [[ -s "$dir/$file" && -f "$dir/$file.revision" && "$(cat "$dir/$file.revision")" == "$REV" ]]; then
      continue
    fi
    curl --fail --location --retry 3 --connect-timeout 30 --max-time 300 \
      "$BASE/$dataset/$file" -o "$dir/$file.tmp"
    mv "$dir/$file.tmp" "$dir/$file"
    printf '%s\n' "$REV" > "$dir/$file.revision"
  done
done
