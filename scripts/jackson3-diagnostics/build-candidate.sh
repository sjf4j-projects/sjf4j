#!/usr/bin/env bash
set -euo pipefail

jmh_jar=${1:?Usage: bash scripts/jackson3-diagnostics/build-candidate.sh PATH_TO_JMH_JAR}
experiment=$(dirname "$0")
jar_dir=$(dirname "$jmh_jar")
work=$(mktemp -d "$jar_dir/.jackson3-candidate.XXXXXX")
version=3.2.4

if [[ -n ${JACKSON_CORE_SOURCES:-} ]]; then
  sources=$JACKSON_CORE_SOURCES
else
  sources="$work/jackson-core-$version-sources.jar"
  maven=https://repo.maven.apache.org/maven2/tools/jackson/core/jackson-core
  curl --fail --silent --show-error --location "$maven/$version/jackson-core-$version-sources.jar" -o "$sources"
fi
echo "bc4a044f6517b1b2a1b374fdd24ee4c02094c95e9aaa579bca8549e0ca9531ac  $sources" |
  shasum -a 256 -c -

generator=tools/jackson/core/json/UTF8JsonGenerator.java
mkdir -p "$work/source/$(dirname "$generator")" "$work/classes"
unzip -p "$sources" "$generator" > "$work/source/$generator"
patch -d "$work/source" -p1 < "$experiment/buffer-32.patch"
javac -proc:none --release 17 -cp "$jmh_jar" -d "$work/classes" "$work/source/$generator"
candidate="$jar_dir/jackson3-buffer-32.jar"
jar --create --file "$candidate" -C "$work/classes" .

java -cp "$jmh_jar" "$experiment/CheckStringOutput.java" > "$work/baseline.out"
java -cp "$candidate:$jmh_jar" "$experiment/CheckStringOutput.java" > "$work/candidate.out"
cmp "$work/baseline.out" "$work/candidate.out"
echo "Jackson Core baseline and buffer-32 produced identical JSON bytes"
