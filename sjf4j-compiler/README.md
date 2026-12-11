# SJF4J Compiler

Optional runtime compilation on a JVM with the system Java compiler.
Ordinary Runtime and annotation-processed Compiled users do not need this module.

```kotlin
implementation("org.sjf4j:sjf4j-compiler:{version}")
```

```java
import org.sjf4j.compiler.schema.SchemaCompiler;
import org.sjf4j.compiler.schema.DynamicValidator;

DynamicValidator validator =
        SchemaCompiler.compile("{\"type\":\"integer\",\"minimum\":18}");
boolean valid = validator.isValid(21);
validator.requireValid(21);
```

The compiler invokes the existing CodegenProcessor in memory and loads the
generated classes in a compilation-local class loader. Compile once and reuse
the validator; no reflection is used in validation dispatch. Both `isValid`
and `requireValid` have compiled fail-fast implementations; `requireValid`
throws `ValidationException` with the first validation failure. The default is
direct-only, and unsupported schemas fail compilation. Use
`compile(schema, externalSchemasJson, true)` to explicitly allow runtime fallback.
To configure the default draft when a document has no explicit `$schema`:

```java
import org.sjf4j.schema.SchemaDialect;

DynamicValidator draft7 = SchemaCompiler.compile(schema, SchemaDialect.DRAFT_07);
DynamicValidator withFallback = SchemaCompiler.compile(
        schema, externalSchemasJson, SchemaDialect.DRAFT_2019_09, true);
```

The default remains Draft 2020-12; an explicit `$schema` takes precedence.
APT validators use `@CompiledValidator(defaultDialect = SchemaDialect.DRAFT_07)`.
Both schema annotations now belong to the `sjf4j-schema` artifact; their
Java package (`org.sjf4j.annotation.schema`) is unchanged. Applications
using these annotations must depend on `sjf4j-schema` and align module versions.

External schemas are a JSON object mapping absolute retrieval URIs to schema
documents. Each compilation owns its resource mapping. The root schema uses
a classpath retrieval URI; supply an absolute `$id` when resolving relative
references against a particular external URI.

Requires a JDK (Java 8+), or a runtime image containing the system javac
implementation, including the required JAR filesystem provider. Check
`SchemaCompiler.isAvailable()`. The first version supports normal JVM classpaths
and file-based URL class loaders; nested executable JARs, module-path-only
dependencies and Native Image dynamic compilation are not supported.
No implicit caching, automatic fallback or background compilation is provided.
Drop all references to the validator to allow its generated class loader to be
collected. JVM class unloading is not immediate or guaranteed.

Only applications explicitly depending on this module bring the processor into
their runtime classpath. Core, schema, backends and processor do not depend on
the compiler.

## Implementation stages

1. Optional module and in-memory javac integration.
2. Dynamic SchemaCompiler using the production annotation processor.
3. Reuse compilation infrastructure in the official compiled test suite (file-sized in-memory batches).
4. Verify official suite parity and JMH validation / separate compilation cost.
5. Integrate third-party evaluations with direct/fallback accounting.

Run the focused tests with `./gradlew :sjf4j-compiler:test`.

## Performance diagnostics

The isolated compiler JMH jar avoids pulling javac/processor into the existing
testbench Native Image benchmark. Validation compares Runtime, APT Compiled,
Dynamic Compiled (both direct-only with an identical `Object` method signature)
and NetworkNT on the same pre-parsed Jackson2 JsonNode, for valid and invalid
simple/nested instances. Setup is excluded. Single-shot preparation separately
measures parsing and formulating the runtime plan versus compiling and loading
a new dynamic validator; it is warm-JVM per-schema cost, not JVM startup.

```bash
./gradlew :sjf4j-compiler:jmhJar
java -jar sjf4j-compiler/build/libs/*-jmh.jar '.*DynamicValidationBenchmark.*' -f 1 -wi 3 -w 400ms -i 3 -r 400ms -prof gc
java -jar sjf4j-compiler/build/libs/*-jmh.jar '.*SchemaCompilationBenchmark.*' -f 1 -wi 3 -i 5 -prof gc
```

Use JDK 25 for comparisons. The dedicated Dynamic Schema Benchmark workflow
runs Quick on relevant PRs and supports Smoke/Quick/Full manually. Results
include raw measurements, allocation and runner metadata. Full uses the
per-method Best 2 Mean; Quick is diagnostic, not a release baseline.
