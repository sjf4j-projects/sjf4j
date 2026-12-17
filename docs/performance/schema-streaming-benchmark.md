# Schema Streaming Benchmark

End-to-end JSON Schema validation of the Creek model using Draft 2020-12.
This focused benchmark compares four implementations with the same
Jackson2-serialized input:

- **Jackson2 + NetworkNT**
- **Jackson2 + SJF4J Runtime**
- **Jackson2 + SJF4J Streaming**
- **Jackson2 + SJF4J Dynamic Streaming**

The benchmark reuses the existing Creek `TestModel`, `ModelState` and
`creek-2020-12.json` fixture from
[`CreekSchemaBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/CreekSchemaBenchmark.java).
It does not generate a synthetic document or alter the schema for the
Streaming implementation.

## Comparison

Each implementation receives the same JSON byte array, serialized once by
Jackson2 with `USE_BIG_DECIMAL_FOR_FLOATS`. Parsing and validation are both
inside the timed operation; schema planning and validator initialization are
outside timing.

| Implementation | End-to-end operation |
| --- | --- |
| Jackson2 + NetworkNT | Jackson2 `readTree(bytes)` → NetworkNT validation |
| Jackson2 + SJF4J Runtime | `Sjf4j.fromJson(bytes)` to `Object` → Runtime `SchemaPlan.isValid` |
| Jackson2 + SJF4J Streaming | Compiled Streaming Validator reads the original `byte[]` |
| Jackson2 + SJF4J Dynamic Streaming | Runtime-generated Streaming Validator reads the original `byte[]` |

The NetworkNT implementation validates a Jackson2 `JsonNode`. Runtime uses
SJF4J's Jackson2 binder to materialize the OBNT `Object` representation
(`Map`/`List`/scalars), then validates it with a prebuilt Runtime
`SchemaPlan`. Streaming validates the serialized input directly through the
Jackson2 streaming backend without building a complete OBNT tree.

The Runtime binder is explicitly configured with `Jackson2BinderProvider`
and `exactNumbers(true)`. The input bytes are serialized with exact decimal
handling, and setup verifies that the decimal value is preserved in both the
Jackson2 `JsonNode` and SJF4J OBNT representations.

The Creek schema contains polymorphic `oneOf` references and UUID formats.
The Streaming Validator therefore uses `fallback=true`; any localized
fallback required by those constraints is included in the measured Streaming
operation. Runtime uses non-strict format handling, matching the existing
Creek schema benchmark. Trial setup verifies that all four implementations
accept the same fixture before measurement.

## Code examples

The following snippets show the timed operations. Fixture bytes and validators
are prepared during trial setup.

**Jackson2 + NetworkNT**

```java
@Benchmark
public boolean jackson2_networknt() throws IOException {
    return networknt.validate(JACKSON.readTree(json), OutputFormat.BOOLEAN);
}
```

**Jackson2 + SJF4J Runtime**

```java
@Benchmark
public boolean jackson2_runtime() {
    return runtime.isValid(SJF4J.fromJson(json), false);
}
```

The SJF4J facade uses the Jackson2 binder and exact numeric handling:

```java
private static final Sjf4j SJF4J = Sjf4j.builder()
        .jsonProvider(new Jackson2BinderProvider())
        .exactNumbers(true)
        .build();
```

**Jackson2 + SJF4J Streaming**

```java
@CompiledValidator(backend = Backend.JACKSON2, fallback = true)
interface StreamingValidator {
    @ValidJsonSchema(ref = "classpath:/schema/creek-2020-12.json")
    boolean isValid(@Input byte[] json);
}

@Benchmark
public boolean jackson2_streaming() {
    return streaming.isValid(json);
}
```

**Jackson2 + SJF4J Dynamic Streaming**

```java
// Trial setup (not timed)
dynamicStreaming = DynamicCompiler.compileStreamingValidator(
        schema, null, SchemaDialect.DRAFT_2020_12, Backend.JACKSON2, true);

@Benchmark
public boolean jackson2_dynamic_streaming() {
    return dynamicStreaming.isValid(json);
}
```

## Workload and timing boundaries

- **Data:** the existing `ModelState.TEST_MODEL` Creek fixture.
- **Schema:** `classpath:/schema/creek-2020-12.json`, Draft 2020-12.
- **Serialization:** Jackson2 with `USE_BIG_DECIMAL_FOR_FLOATS`; one byte array is
  created during trial setup and reused by all four methods.
- **NetworkNT parsing:** Jackson2 `readTree(bytes)` is timed together with
  NetworkNT validation.
- **Runtime parsing:** `Sjf4j.fromJson(byte[])` to `Object` is timed together
  with Runtime `SchemaPlan.isValid`.
- **Streaming:** parser traversal, validation and any localized fallback are
  timed; no complete OBNT tree is materialized.
- **Excluded:** fixture serialization, schema loading/planning, NetworkNT
  validator initialization, APT and dynamic validator generation and correctness
  checks.
- **Correctness:** setup checks the four validation results and exact decimal
  preservation before JMH measurement.

## JVM — Temurin JDK 25

### Results — 2026-12-16

Historical three-method baseline; Dynamic Streaming was added after this run.

**JDK 25.0.5.1 · JMH 1.37 · Ubuntu 24.04 GitHub-hosted runner · 3 forks ·
5 × 1s warmup / 5 × 1s measurement · Best 2 Mean.**

#### Latency (µs/op, lower is better)

| Workload | NetworkNT | SJF4J Runtime | SJF4J Streaming | NetworkNT / Runtime | NetworkNT / Streaming |
| --- | ---: | ---: | ---: | ---: | ---: |
| Creek | 13.103 | 5.624 | 3.187 | 2.33x | 4.11x |

#### Allocation (B/op, lower is better)

| Workload | NetworkNT | SJF4J Runtime | SJF4J Streaming | NetworkNT / Runtime | NetworkNT / Streaming |
| --- | ---: | ---: | ---: | ---: | ---: |
| Creek | 31,861 | 7,328 | 3,797 | 4.35x | 8.39x |

Both tables use NetworkNT as the reference. Ratios above 1x mean lower
latency or fewer allocated bytes per operation than NetworkNT. Allocation
uses the untrimmed JMH `gc.alloc.rate.norm` score across all forks, not
the latency-selected forks.

**Key results:**

- SJF4J Runtime is **2.33× faster** than Jackson2 + NetworkNT for this
  end-to-end Creek workload.
- Streaming is another **1.76× faster** than SJF4J Runtime, and **4.11× faster**
  than NetworkNT.
- Runtime allocates about **7.3 KB/op**; Streaming reduces this to about
  **3.8 KB/op**. NetworkNT allocates about **31.9 KB/op**.

The Streaming result includes parsing and validation, not just validator
execution. Its improvement over Runtime reflects avoiding full OBNT
materialization for this input, while still accounting for any local fallback
needed by the Creek schema.

### JMH profile and aggregation

| Setting | Full |
| --- | --- |
| Forks | 3 |
| Warmup | 5 × 1s per fork |
| Measurement | 5 × 1s per fork |
| Threads | 1 |
| Mode | AverageTime |
| GC profiler | Enabled |

**Best 2 Mean** is calculated independently for every benchmark method:
average the five measurement iterations within each fork, discard that
method's slowest fork mean, then average the remaining two. The JMH allocation
score (`gc.alloc.rate.norm`) is reported untrimmed across the run; it does not
use the latency-selected forks. Best 2 Mean is not a confidence interval.

All three implementations ran in the same JMH process and GitHub-hosted job,
using the same fixture bytes and JVM. This avoids cross-runner differences
between implementations. The result is still an exploratory hosted-runner
measurement, not a hardware-independent performance guarantee.

**[GitHub Actions Full run #49760964512](https://github.com/sjf4j-projects/sjf4j/actions/runs/49760964512)** ·
[Benchmark source](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/SchemaStreamingBenchmark.java)

## Execute

JDK 25 is required.

```bash
./scripts/benchmark-schema-streaming.sh smoke
./scripts/benchmark-schema-streaming.sh quick
./scripts/benchmark-schema-streaming.sh full
```

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| GC profiler | No | Yes | Yes |

Smoke validates fixture equivalence and benchmark wiring; it is not a
performance baseline. Quick is diagnostic. Full is the accepted comparison
profile. The
[GitHub Actions workflow](../../.github/workflows/schema-streaming-benchmark.yml)
runs the four methods in one job and retains the raw JMH JSON, log, generated
report and runner metadata as an artifact.

## Baseline policy

- Compare only the implementations in this benchmark; do not mix these
  results with the multi-backend Schema Streaming Backends workload.
- Preserve the exact Creek fixture, Draft 2020-12 schema, Jackson2
  serialization configuration and byte array.
- Keep parsing inside the timed operation for every implementation that
  parses. Do not compare pre-parsed NetworkNT/Runtime validation against
  end-to-end Streaming.
- Keep schema planning and validator initialization outside timing.
- Interpret the results as end-to-end parse-and-validate cost, not isolated
  evaluator throughput.
- For regression claims, rerun baseline and candidate with the same fixture,
  JDK, JMH profile and comparable hardware; inspect per-fork latency and
  allocation as well as the aggregate score.


## Real-world datasets

The same `SchemaStreamingBenchmark` also includes four real-world datasets from
[sourcemeta-research/jsonschema-benchmark](https://github.com/sourcemeta-research/jsonschema-benchmark/tree/4e25ddef8a72527defc24eb939af0e2b5f362023/schemas).
The preparation script pins that revision and caches the original schema and
JSONL files under `build/performance/schema-fixtures`. The data is not
redistributed in this repository. No fixture download occurs inside JMH.

| Dataset | Dialect |
|---|---|
| stylecop | Draft 7 |
| gitpod-configuration | Draft 7 |
| ansible-meta | Draft 7 |
| openapi | Draft 2020-12 |

Run `bash scripts/benchmark-schema-streaming.sh quick` from the repository
root (JDK 25). The script prepares the fixtures and runs the existing four
Creek cases plus 20 real-world cases. For direct JMH invocation, first run
`bash scripts/prepare-schema-fixtures.sh`.

Real-world methods compare NetworkNT, Corvus Java 0.1.6, SJF4J Runtime,
Dynamic Compiled Node, and Dynamic Compiled Streaming. All consume the same
UTF-8 bytes, and each operation parses and validates every instance in the
selected dataset. Schema compilation and fixture verification are outside
measurement. Both dynamic SJF4J validators permit fallback. The existing
Creek APT comparison is retained unchanged; the external datasets use
runtime compilation to avoid requiring external fixtures during ordinary builds.
Results are reported separately per dataset, not compared across datasets.
