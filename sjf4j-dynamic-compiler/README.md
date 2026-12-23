# SJF4J Dynamic Compiler

Optional runtime compilation on a JVM with the system Java compiler,
primarily intended for testing, benchmarking and evaluation.
Ordinary Runtime and annotation-processed Compiled users do not need this module.

```kotlin
implementation("org.sjf4j:sjf4j-dynamic-compiler:{version}")
```

```java
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicValidator;

DynamicValidator validator =
        DynamicCompiler.compileValidator("{\"type\":\"integer\",\"minimum\":18}");
boolean valid = validator.isValid(21);

DynamicValidator requiring =
        DynamicCompiler.compileRequireValidator("{\"type\":\"integer\",\"minimum\":18}");
requiring.requireValid(21);
```

The compiler invokes the existing CodegenProcessor in memory and loads the
generated classes in a compilation-local class loader. Compile once and reuse
the validator; no reflection is used in validation dispatch. `DynamicValidator`
exposes both `isValid` and `requireValid`, but each compilation generates only
the requested operation: `compileValidator` generates `isValid`, while
`compileRequireValidator` generates `requireValid`. Calling the uncompiled
operation throws `UnsupportedOperationException`. The latter throws `ValidationException` with the first validation
failure. Both default to direct-only compilation; unsupported schemas fail
compilation. Runtime fallback is explicit.
To configure the default draft when a document has no explicit `$schema`:

```java
import org.sjf4j.schema.SchemaDialect;

DynamicValidator draft7 = DynamicCompiler.compileValidator(schema, SchemaDialect.DRAFT_07);
DynamicValidator withFallback = DynamicCompiler.compileValidator(
        schema, externalSchemasJson, SchemaDialect.DRAFT_2019_09, true);
```

The default remains Draft 2020-12; an explicit `$schema` takes precedence.

Streaming validation uses a separate API and generates only the selected operation:

```java
import org.sjf4j.annotation.Backend;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;

DynamicStreamingValidator streaming =
        DynamicCompiler.compileStreamingValidator(schema, Backend.JACKSON2);
boolean valid = streaming.isValid(jsonBytes);
```

Use `compileStreamingRequireValidator` when invalid input should throw
`ValidationException`. It returns the same `DynamicStreamingValidator` type,
with only `requireValid` generated; calling `isValid` on that instance throws
`UnsupportedOperationException`. Streaming validators accept `String`,
`byte[]`, `Reader` and `InputStream`; the serialized-input parser is selected
by `Backend`. Node and Streaming APIs are separate interfaces because they
have different input and execution models.

APT validators use `@CompiledValidator(defaultDialect = SchemaDialect.DRAFT_07)`.
Both schema annotations now belong to the `sjf4j-schema` artifact; their
Java package (`org.sjf4j.annotation.schema`) is unchanged. Applications
using these annotations must depend on `sjf4j-schema` and align module versions.

External schemas are a JSON object mapping absolute retrieval URIs to schema
documents. Each compilation owns its resource mapping. The root schema uses
a classpath retrieval URI; supply an absolute `$id` when resolving relative
references against a particular external URI.

Requires a JDK (Java 8+), or a runtime image containing the system javac
implementation, including the required JAR filesystem provider. Compilation
reports an error when javac is unavailable. The first version supports normal JVM classpaths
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
2. Dynamic validator compilation using the production annotation processor.
3. Reuse compilation infrastructure in the official compiled test suite (file-sized in-memory batches).
4. Verify official suite parity and JMH validation / separate compilation cost.
5. Integrate third-party evaluations with direct/fallback accounting.

Run the focused tests with `./gradlew :sjf4j-dynamic-compiler:test`.

## Inspecting generated Java source

By default compilation stays entirely in memory. Set the JVM system property
below to export both the submitted Java source and all processor-generated
Java sources, as UTF-8 files under their package directories:

```text
-Dsjf4j.compiler.sourceDir=build/generated/dynamic
```

To print a representative streaming validator interface and implementation
while running the focused test:

```bash
./gradlew :sjf4j-dynamic-compiler:test \
  --tests '*DynamicCompilerTest.printsGeneratedStreamingValidatorSources' \
  -Dsjf4j.compiler.sourceDir=build/generated/dynamic
```

The test uses a temporary directory when the property is absent. When the
property is supplied, it exports and reads the sources from that directory.

For a programmatic JMH launch with forks, pass it to the forked JVMs:

```java
"-jvmArgsAppend", "-Dsjf4j.compiler.sourceDir=build/generated/dynamic"
```

A dynamic validator's implementation can be located by its class name.
For example, `validator.getClass().getName()` identifies its exported
`_Impl.java` file. The input interface is exported alongside it. This also
exports any sources produced before an ordinary compilation diagnostic failure.
Class files and schema resource documents are not exported. Existing source files
with the same binary name are overwritten; dynamic validator names are unique
per compilation. The property is read at compilation time; unset or blank
disables export. An unwritable destination fails compilation with a diagnostic.
Use a trusted output directory; generated source may contain schema literals.
Disable this option when measuring compilation performance. Validator execution
does not consult the property or access the exported files.

## Performance diagnostics

The isolated compiler JMH jar avoids pulling javac/processor into the existing
testbench Native Image benchmark. Validation compares Runtime, APT Compiled,
Dynamic Compiled (both direct-only with an identical `Object` method signature)
and NetworkNT on the same pre-parsed Jackson2 JsonNode, for valid and invalid
simple/nested instances. Setup is excluded. Single-shot preparation separately
measures parsing and formulating the runtime plan versus compiling and loading
a new dynamic validator; it is warm-JVM per-schema cost, not JVM startup.

```bash
./gradlew :sjf4j-dynamic-compiler:jmhJar
java -jar sjf4j-dynamic-compiler/build/libs/*-jmh.jar '.*DynamicValidationBenchmark.*' -f 1 -wi 3 -w 400ms -i 3 -r 400ms -prof gc
java -jar sjf4j-dynamic-compiler/build/libs/*-jmh.jar '.*SchemaCompilationBenchmark.*' -f 1 -wi 3 -i 5 -prof gc
```

Use JDK 25 for comparisons. The dedicated Dynamic Compiler Benchmark workflow
runs Quick on relevant PRs and supports Smoke/Quick/Full manually. Results
include raw measurements, allocation and runner metadata. Full uses the
per-method Best 2 Mean; Quick is diagnostic, not a release baseline.
