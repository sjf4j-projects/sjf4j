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
