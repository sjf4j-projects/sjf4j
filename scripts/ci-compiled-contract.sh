#!/usr/bin/env bash
# APT/Runtime isolation and representative D/Y/F/E execution-boundary checks.
set -euo pipefail
cd "$(dirname "$0")/.."

# Use only actual published module JARs, never Gradle's combined test classpath.
module_jar() {
  local module="$1" jar
  local -a jars=()
  while IFS= read -r jar; do jars+=("$jar"); done < <(
    find "$module/build/libs" -maxdepth 1 -type f -name "$module-*.jar" \
      ! -name '*-sources.jar' ! -name '*-javadoc.jar' ! -name '*-jmh.jar')
  if [[ ${#jars[@]} != 1 ]]; then
    echo "Expected exactly one $module binary JAR; build the module first" >&2
    return 1
  fi
  printf '%s\n' "${jars[0]}"
}

core=$(module_jar sjf4j-core)
schema=$(module_jar sjf4j-schema)
processor=$(module_jar sjf4j-processor)
runtime="$core:$schema"
processorpath="$processor:$runtime"
fixture=scripts/fixtures/compiled-contract
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes/contract" "$work/generated" "$work/rejected"

# Resources are visible during APT and subsequently from the defining runtime
# loader; the fallback must resolve both the root and its referenced resource.
cp "$fixture/root.json" "$fixture/name.json" "$work/classes/contract/"
javac --release 8 -classpath "$runtime:$work/classes" \
  -processorpath "$processorpath" -processor org.sjf4j.processor.CodegenProcessor \
  -s "$work/generated" -d "$work/classes" "$fixture/Fixture.java"

# Each positive case is a dedicated generated interface. Assert both the
# intended execution evidence and, where applicable, the forbidden boundary.
# These are fixture-specific assertions, not a generic source classifier.
expect() {
  local source="$1" token="$2"
  if ! grep -Fq -- "$token" "$source"; then
    echo "Missing execution evidence '$token' in $source" >&2
    cat "$source" >&2
    exit 1
  fi
}

reject() {
  local source="$1" token="$2"
  if grep -Fq -- "$token" "$source"; then
    echo "Unexpected execution boundary '$token' in $source" >&2
    cat "$source" >&2
    exit 1
  fi
}

report() {
  printf '%-12s %-12s %-4s %s\n' "$1" "$2" "$3" "$4"
}

source_file() {
  printf '%s/generated/contract/Fixture$%s_Impl.java\n' "$work" "$1"
}

# Execute before reporting source evidence; a mode alone cannot establish semantics.
java -cp "$runtime:$work/classes" contract.Fixture
printf '%-12s %-12s %-4s %s\n' API ROW MODE BOUNDARY

src=$(source_file Binding)
expect "$src" '.name ='
reject "$src" 'StreamingIO.readNode('
reject "$src" 'StreamingIO.writeNode('
report Binder N02 D 'typed read/write'
src=$(source_file DynamicBinding)
expect "$src" 'StreamingIO.writeNode('
report Binder N13 F 'whole root write'

src=$(source_file Mapping)
expect "$src" '.name'
reject "$src" 'NodeMapper.'
report Mapper N02 D 'typed member copy'
src=$(source_file DynamicMapping)
expect "$src" 'NodeMapper.toString('
reject "$src" 'NodeMapper.to('
report Mapper N13 Y 'dynamic scalar conversion'
src=$(source_file ChoiceMapping)
expect "$src" 'NodeMapper.to('
report Mapper X06 F 'OneOf value conversion'

src=$(source_file Jdbc)
expect "$src" '.getInt('
expect "$src" '.getString('
reject "$src" 'NodeMapper.'
report JdbcMapper N02 D 'typed column reads'
src=$(source_file DynamicJdbc)
expect "$src" '.getObject('
reject "$src" 'NodeMapper.'
report JdbcMapper N13 Y 'dynamic column'

src=$(source_file DirectPaths)
expect "$src" '.id'
expect "$src" '.name'
reject "$src" '.evalTruth('
reject "$src" '.find('
report Navigator N02/N10 D 'typed filter and suffix'
src=$(source_file Descendants)
expect "$src" 'TravAccess'
expect "$src" '.visit('
reject "$src" '.find('
reject "$src" '.evalTruth('
report Navigator N13 Y 'generated recursive traversal'
src=$(source_file PredicateFallback)
expect "$src" '.evalTruth('
expect "$src" 'for ('
reject "$src" '.find('
report Navigator Filter F 'predicate only, generated traversal'

src=$(source_file DirectCheck)
expect "$src" '.name'
expect "$src" '.codePointCount('
reject "$src" '.ROOT.'
report Validator N02 D 'typed property and referenced scalar constraint'
src=$(source_file DynamicCheck)
expect "$src" 'NodeWalker.accessForValueRawInObject('
reject "$src" '.ROOT.'
report Validator N13 Y 'dynamic member projection'
src=$(source_file FallbackCheck)
expect "$src" '.ROOT.validate('
expect "$src" 'SchemaLoader.Local('
expect "$src" '.class.getClassLoader()'
report Validator X14 F 'whole diagnostic method, referenced resources'

# Compile known rejected declarations together, then check each diagnostic
# and the absence of implementation files. An unrelated javac error is not E.
if javac --release 8 -classpath "$runtime:$work/classes" \
    -processorpath "$processorpath" -processor org.sjf4j.processor.CodegenProcessor \
    -proc:only -s "$work/rejected" -d "$work/classes" "$fixture/Rejected.java" \
    > "$work/rejected.log" 2>&1; then
  echo 'Invalid Compiled declarations unexpectedly compiled' >&2
  exit 1
fi
expect "$work/rejected.log" 'ARRAY_JAJO'
report Binder N08 E 'unsupported JAJO read'
expect "$work/rejected.log" '@CompiledMapper interface cannot declare type parameters'
report Mapper Generic E 'unresolved generic root'
expect "$work/rejected.log" 'Map<String, Object>'
report JdbcMapper N09 E 'unsupported typed Map row'
expect "$work/rejected.log" 'cannot compile'
expect "$work/rejected.log" 'missing'
report Navigator N02 E 'invalid static path even with fallback enabled'
expect "$work/rejected.log" 'ValidationResult methods require @CompiledValidator(fallback=true)'
report Validator Result E 'diagnostic result requires explicit fallback'
if find "$work/rejected" -name '*_Impl.java' -print | grep -q .; then
  echo 'Rejected declarations generated implementation files' >&2
  exit 1
fi
