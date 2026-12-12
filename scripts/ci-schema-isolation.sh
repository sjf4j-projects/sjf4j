#!/usr/bin/env bash
set -euo pipefail

# Exercise APT output with real runtime jars and no processor/compiler at execution.
# Run after the Gradle build (which produces the ordinary library jars).
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
library_jar() {
  local module=$1
  local jars=()
  while IFS= read -r file; do jars+=("$file"); done < <(
    find "$ROOT/$module/build/libs" -maxdepth 1 -type f -name "$module-*.jar" \
      ! -name '*-sources.jar' ! -name '*-javadoc.jar' ! -name '*-jmh.jar' | sort
  )
  if [[ ${#jars[@]} != 1 ]]; then
    echo "Expected exactly one ordinary jar for $module, got ${#jars[@]}" >&2
    return 1
  fi
  printf '%s\n' "${jars[0]}"
}
core=$(library_jar sjf4j-core)
schema=$(library_jar sjf4j-schema)
processor=$(library_jar sjf4j-processor)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/src/fixture" "$work/classes" "$work/generated" "$work/resources/schema"
cat > "$work/src/fixture/Direct.java" <<'JAVA'
package fixture;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;

@CompiledValidator(fallback=false)
public interface Direct {
    String SCHEMA = "{\"$defs\":{\"target\":{\"properties\":{\"a\":{\"type\":\"integer\"}}}},"
            + "\"$ref\":\"#/$defs/target\",\"allOf\":[{\"allOf\":[{\"patternProperties\":{\"^x\":true}}]}],"
            + "\"unevaluatedProperties\":false}";
    @ValidJsonSchema(SCHEMA) boolean valid(Object value);
    @ValidJsonSchema(SCHEMA) void requireValid(Object value);
}
JAVA
cat > "$work/src/fixture/Fallback.java" <<'JAVA'
package fixture;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationResult;

@CompiledValidator(fallback=true)
public interface Fallback {
    @ValidJsonSchema(ref="classpath:/schema/root.json")
    ValidationResult validate(Object value);
}
JAVA
cat > "$work/resources/schema/root.json" <<'JSON'
{"$ref":"child.json"}
JSON
cat > "$work/resources/schema/child.json" <<'JSON'
{"type":"integer","minimum":2}
JSON
cat > "$work/src/fixture/Check.java" <<'JAVA'
package fixture;
import java.util.Map;
import org.sjf4j.CompiledInstances;
import org.sjf4j.schema.ValidationException;

public final class Check {
    private static void absent(String name) throws Exception {
        try {
            Class.forName(name);
            throw new AssertionError("unexpected runtime dependency: " + name);
        } catch (ClassNotFoundException expected) { }
    }
    public static void main(String[] args) throws Exception {
        absent("org.sjf4j.processor.CodegenProcessor");
        absent("org.sjf4j.compiler.schema.SchemaCompiler");
        Direct direct = CompiledInstances.create(Direct.class);
        Map<String, Object> good = Map.of("a", 1, "x1", true);
        Map<String, Object> bad = Map.of("a", 1, "extra", true);
        if (!direct.valid(good) || direct.valid(bad) || direct.valid(Map.of("a", "bad")))
            throw new AssertionError("direct predicate mismatch");
        direct.requireValid(good);
        try {
            direct.requireValid(bad);
            throw new AssertionError("expected direct validation failure");
        } catch (ValidationException expected) { }
        Fallback fallback = CompiledInstances.create(Fallback.class);
        if (!fallback.validate(2).isValid() || fallback.validate(1).isValid())
            throw new AssertionError("fallback resource reconstruction mismatch");
        System.out.println("APT classpath isolation: direct and whole-method fallback passed");
    }
}
JAVA

runtime="$core:$schema:$work/resources"
javac -cp "$runtime" -processorpath "$processor:$core:$schema" \
  -processor org.sjf4j.processor.CodegenProcessor \
  -d "$work/classes" -s "$work/generated" "$work/src/fixture/"*.java
if grep -Eq 'SchemaPlan|SchemaRegistry|org\.sjf4j\.processor\.|org\.sjf4j\.compiler\.' \
  "$work/generated/fixture/Direct_Impl.java"; then
  echo 'Direct output leaked compilation metadata or runtime plan delegation' >&2
  exit 1
fi
grep -q 'SchemaPlan' "$work/generated/fixture/Fallback_Impl.java"
java -cp "$runtime:$work/classes" fixture.Check
