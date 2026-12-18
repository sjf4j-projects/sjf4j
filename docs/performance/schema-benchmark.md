# Schema performance baseline

SJF4J **Runtime** and **CompiledValidator** versus **NetworkNT** and **Corvus Java** for JSON Schema
validation of the Creek model using Draft 2020-12. The suite also measures
separate serialization/deserialization roundtrips with optional validation.
The primary workload is
[`CreekSchemaBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/CreekSchemaBenchmark.java).

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

Declared versions for the upcoming Full benchmark:

| Component | Version | Role |
| --- | --- | --- |
| Jackson2 Databind | `2.22.4` | JsonNode validation input and roundtrip comparison |
| NetworkNT JSON Schema Validator | `2.0.5` | External JSON Schema validation comparison |
| Corvus Java (`corvus-json-schema`) | `0.1.6` | JsonDocument and direct byte validation |
| JMH | `1.37` | Benchmark harness |

## Code examples

Core validation calls from the Creek benchmark (imports and fixture setup
omitted). Schemas, validators, and inputs are prepared outside timed methods.

**NetworkNT**

```java
ObjectMapper jackson = new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
Schema validator = SchemaRegistry
        .withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        .getSchema(jackson.readTree(schema));
validator.initializeValidators();
boolean valid = validator.validate(jsonNode, OutputFormat.BOOLEAN);
```

**Corvus Java**

```java
Validator validator = Validator.compile(schema);
JsonDocument document = JsonDocument.parse(bytes);
boolean valid = validator.isValid(document);
```

**SJF4J Runtime**

```java
SchemaPlan plan = JsonSchema.fromJson(schema)
        .formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
boolean valid = plan.isValid(jsonNode, false);
```

**SJF4J Compiled**
```java
@CompiledValidator(fallback = true)
interface CreekValidator {
    CreekValidator INSTANCE = CompiledInstances.create(CreekValidator.class);
    
    @ValidJsonSchema(ref = "classpath:/schema/creek-2020-12.json")
    boolean isValid(TestModel value);
}

boolean valid = CreekValidator.INSTANCE.isValid(model);
```

The compiled POJO example uses a different input representation from the
NetworkNT/Runtime `JsonNode` comparison. See
[`CreekSchemaBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/CreekSchemaBenchmark.java)
for the exact benchmark methods and setup.

The Creek schema and TestModel originate from
[Creek Service JSON Schema Validation Comparison](https://github.com/creek-service/json-schema-validation-comparison)
(Apache License 2.0). All representations are derived from the same local model fixture.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (pending Full)

**JDK 25 · JMH · 3 forks · Best 2 Mean · µs/op (lower is better)**

#### Validation

Only validation of prebuilt inputs is timed.

| Input | NetworkNT | Corvus | Runtime | NetworkNT / Runtime | Compiled | Runtime / Compiled |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| POJO | — | — | TBD | — | TBD | TBD |
| Map | — | — | TBD | — | TBD | TBD |
| Jackson2 JsonNode | TBD | — | TBD | TBD | — | — |
| Corvus JsonDocument | — | TBD | — | — | — | — |

TBD indicates a pending Full measurement; a dash indicates an unmeasured combination.
Ratios compare equivalent input representations only.

#### Roundtrip

Each method serializes the same Creek POJO to JSON bytes and deserializes
those bytes back to a POJO. NetworkNT validates a Jackson2 JsonNode parsed
from the serialized bytes before Jackson2 deserialization. Corvus validates
the serialized bytes directly before Jackson2 deserialization.
CompiledBinder + CompiledValidator validates the deserialized POJO.
The first two methods perform no validation.

| Implementation | µs/op | B/op |
| --- | ---: | ---: |
| Jackson2 (without validation) | TBD | TBD |
| CompiledBinder (without validation) | TBD | TBD |
| Jackson2 + NetworkNT | TBD | TBD |
| Jackson2 + Corvus | TBD | TBD |
| CompiledBinder + CompiledValidator | TBD | TBD |

The new Full results are pending. Historical measurements remain in the
[original v1.5.0 report](schema/2026-11-09-v1.5.0.md).

## Baseline policy

- **Validation inputs:** use the prebuilt Creek fixture and Draft 2020-12 schema; the NetworkNT and SJF4J Runtime JsonNode results validate the same pre-parsed Jackson2 JsonNode. Corvus validates a pre-parsed JsonDocument. NetworkNT does not have a directly comparable POJO/Map result in this matrix.
- **Current numeric policy:** generic Map and JsonNode fixtures use exact numeric parsing (BigDecimal decimals, lossless integers), and NetworkNT receives the exact schema tree. Typed POJO fields retain their declared Java types; roundtrip uses the same exact Jackson2 configuration and `@CompiledBinder(exactNumbers = true)`. The published v1.5.0 results predate this change and must not be treated as a controlled comparison with the new numeric policy.
- **Compiled validator:** `fallback=true`; validation uses known-valid inputs with non-strict SJF4J `format` handling. POJO/Map compiled results must not be compared against NetworkNT JsonNode as equivalent representations.
- **Roundtrip boundary:** serialize a Creek POJO to a new JSON `byte[]` and deserialize it; NetworkNT and Corvus validate serialized JSON before deserialization; CompiledValidator validates the deserialized POJO. The Jackson2-only baseline does **not** perform validation.
- **Historical v1.5.0 profile:** 3 JMH forks, 5 × 400ms warmup and 5 × 400ms measurement, original untrimmed JMH mean. **Do not relabel these published values as Best 2 Mean.**
- New Full runs use 3 forks with 5 × 1s warmup and 5 × 1s measurement and are reported using Best 2 Mean. A direct v1.5.0-to-new-Full comparison changes the timing protocol and is not a controlled A/B test.
- Smoke is a correctness check, Quick is diagnostic, and GitHub-hosted Full is exploratory rather than a controlled, same-machine release baseline.

## Execute

JDK 25 is required. The script runs both Validation (seven methods) and Roundtrip (five methods) by default and builds the testbench JMH jar once.

```bash
./scripts/benchmark-schema.sh smoke
./scripts/benchmark-schema.sh quick
./scripts/benchmark-schema.sh full
# Optional focused groups:
./scripts/benchmark-schema.sh full validation
./scripts/benchmark-schema.sh full roundtrip
```

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| Methods | All 12 by default | All 12 by default | All 12 by default |
| GC profiler | No | Yes | Yes |

Quick and Full save per-group JMH JSON, logs and metadata under `build/performance/schema/<group>/`. Set `SCHEMA_SKIP_BUILD=1` to reuse an existing JMH jar when running an individual group.

## GitHub Actions Full (exploratory)

[Schema Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/schema-benchmark.yml) → **Run workflow**.

The workflow builds a shared JMH jar, runs Validation and Roundtrip Full in independent GitHub-hosted Ubuntu 24.04 jobs, and publishes both per-group raw artifacts and a combined report. Pull requests run Smoke checks only.

The published v1.5.0 results are from [Actions run #42543397629](https://github.com/sjf4j-projects/sjf4j/actions/runs/42543397629). Validation and Roundtrip used separate runner jobs; interpret direct comparisons within the same group.

## Maintaining history in the repository

1. Run both Full groups at a fixed source commit and record the exact JDK, OS, CPU and JMH configuration.
2. Keep the original raw JMH JSON, fork measurements and environment metadata with the run artifacts. Publish a dated, versioned report under `docs/performance/schema/` without overwriting older results.
3. Update the release index with the source SHA, JDK and report link. Note whether the report uses original JMH mean or Best 2 Mean.
4. For a suspected regression, rerun baseline and candidate with matching profiles and data on equivalent hardware; inspect allocation and per-fork variability as well as latency.

## Release index

| Release | Commit | JDK | Metric | Results |
| --- | --- | --- | --- | --- |
| v1.5.0 (GitHub Actions; exploratory) | [`c1d380c6327a`](https://github.com/sjf4j-projects/sjf4j/commit/c1d380c6327a32d8302d16738cb63dbd5fd2be5f) | 25.0.5 | Original 3-fork JMH mean, 400ms | [Creek Full report](schema/2026-11-09-v1.5.0.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/42543397629) |

## Reporting and ranking results

- **Current Full metric: Best 2 Mean**, calculated independently for every exact benchmark method. Average the five measurement iterations **within each fork**, discard that method's slowest fork, then average the remaining two. Do not share excluded forks across methods or implementations.
- The **historical v1.5.0 report use original 3-fork JMH mean**, not Best 2. Preserve their published numbers and aggregation label.
- Report AverageTime in **µs/op** (lower is better). Ratios use unrounded baseline / candidate latency; above 1× indicates a faster candidate. Use a dash when no equivalent result was measured.
- Preserve all three fork means, original JMH score and score error. The JMH error is **not** a Best 2 Mean confidence interval.
- Report **B/op** using the untrimmed `gc.alloc.rate.norm` score, not allocation values selected by the latency fork ranking.

## Interpreting changes

- Treat Validation and Roundtrip as separate workloads, and do not compare different input representations as equivalent.
- Comparisons against the two binding-only controls include validation on only one side; they do not isolate validator overhead.
- For a controlled regression claim, match hardware, JDK build, source fixture, benchmark protocol and statistical aggregation. Shared GitHub runners are diagnostic, not a hardware-independent performance guarantee.
