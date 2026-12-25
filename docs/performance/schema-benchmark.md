# Schema performance baseline

SJF4J **Runtime** and **CompiledValidator** versus **NetworkNT** and **Corvus Java** for JSON Schema
validation of the Creek model using Draft 2020-12. The suite also measures
separate serialization/deserialization roundtrips with optional validation.
The primary workload is
[`CreekSchemaBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/CreekSchemaBenchmark.java).

## Comparison dependency versions

**SJF4J version:** `v1.5.5` (release-series label; measured source declares `1.5.6-SNAPSHOT`).

Declared versions for the [Full benchmark commit](https://github.com/sjf4j-projects/sjf4j/commit/df20bf6b8989b694774738424bc76edf5b6cc7b3):

| Component | Version | Role |
| --- | --- | --- |
| Jackson2 Databind | `2.23.1` | JsonNode validation input and roundtrip comparison |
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

### Results — v1.5.5 (2026-12-25)

**Full JMH · 3 independent forks · Best 2 Mean · 5 × 1s warmup / 5 × 1s measurement · 1 thread.**
All **12** cases completed in [GitHub Actions run #51708888145](https://github.com/sjf4j-projects/sjf4j/actions/runs/51708888145) at commit `df20bf6b8989`. Ubuntu 24.04 x86_64, Temurin **25.0.5.1+2-LTS**.

**Runner CPUs:** Validation: Intel Xeon Platinum 8573C; Roundtrip: Intel Xeon 6975P-C. These are separate GitHub-hosted runners; compare methods **within the same group**, not absolute times across groups or historical releases.

#### Validation

Only validation of **prebuilt inputs** is timed. The POJO, Map, Jackson2 JsonNode, and Corvus JsonDocument cases use different input representations; only compare equivalent cases.

**Latency (µs/op, lower is better).** Ratios divide the left implementation by the right using unrounded Best 2 means; above 1× favors the right.

| Input | NetworkNT | Corvus | Runtime | NetworkNT / Runtime | Compiled | Runtime / Compiled |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| POJO | — | — | 2.961 | — | **0.056** | **52.99×** |
| Map | — | — | 2.144 | — | **0.373** | **5.74×** |
| Jackson2 JsonNode | 9.873 | — | **3.954** | **2.50×** | — | — |
| Corvus JsonDocument | — | **0.159** | — | — | — | — |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`.

| Input | NetworkNT | Corvus | Runtime | Compiled |
| --- | ---: | ---: | ---: | ---: |
| POJO | — | — | 2,173 | 0 |
| Map | — | — | 840 | 64 |
| Jackson2 JsonNode | 23,768 | — | 861 | — |
| Corvus JsonDocument | — | 0 | — | — |

#### Roundtrip

Each method serializes the **same Creek POJO** to fresh JSON bytes and deserializes the bytes back to a POJO. NetworkNT parses a JsonNode from the serialized bytes and validates it **before** Jackson2 deserialization; Corvus directly validates the bytes before Jackson2 deserialization. CompiledBinder + CompiledValidator validates the POJO **after** compiled deserialization. The first two implementations do not validate.

| Implementation | µs/op | B/op |
| --- | ---: | ---: |
| Jackson2 (without validation) | 4.365 | 8,080 |
| CompiledBinder (without validation) | 3.588 | 6,760 |
| Jackson2 + NetworkNT | 14.594 | 40,120 |
| Jackson2 + Corvus | 5.643 | 7,888 |
| **CompiledBinder + CompiledValidator** | **3.652** | **6,760** |

**Key result:** CompiledBinder + CompiledValidator completes the roundtrip **with validation** at **1.20×** Jackson2 without validation, **1.55×** the Jackson2 + Corvus pipeline, and **4.00×** the Jackson2 + NetworkNT pipeline. These are complete roundtrip comparisons, not isolated validation speedups. Its allocation equals CompiledBinder without validation in this workload.

**[Full report with per-fork measurements](schema/2026-12-25-v1.5.5.md)** · **[Raw JMH JSON and runner metadata](https://github.com/sjf4j-projects/sjf4j/actions/runs/51708888145/artifacts/17817828703)**. The previous [v1.5.5-SNAPSHOT report](schema/2026-12-18-v1.5.5-snapshot.md) and [v1.5.0 report](schema/2026-11-09-v1.5.0.md) remain available as historical data; the JMH timing protocol and dependencies differ.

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

The current Full results come from [Actions run #51708888145](https://github.com/sjf4j-projects/sjf4j/actions/runs/51708888145). Validation and Roundtrip used separate CPU models; interpret direct comparisons within the same group. The [historical v1.5.0 run](https://github.com/sjf4j-projects/sjf4j/actions/runs/42543397629) is retained for reference.

## Maintaining history in the repository

1. Run both Full groups at a fixed source commit and record the exact JDK, OS, CPU and JMH configuration.
2. Keep the original raw JMH JSON, fork measurements and environment metadata with the run artifacts. Publish a dated, versioned report under `docs/performance/schema/` without overwriting older results.
3. Update the release index with the source SHA, JDK and report link. Note whether the report uses original JMH mean or Best 2 Mean.
4. For a suspected regression, rerun baseline and candidate with matching profiles and data on equivalent hardware; inspect allocation and per-fork variability as well as latency.

## Release index

| Release | Commit | JDK | Metric | Results |
| --- | --- | --- | --- | --- |
| v1.5.5 (2026-12-25; GitHub Actions, exploratory) | [`df20bf6b8989`](https://github.com/sjf4j-projects/sjf4j/commit/df20bf6b8989b694774738424bc76edf5b6cc7b3) | 25.0.5.1+2 | Best 2 Mean, 1s | [Creek Full report](schema/2026-12-25-v1.5.5.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/51708888145) |
| v1.5.5-SNAPSHOT (2026-12-18; GitHub Actions, exploratory) | [`8c67754e2f3c`](https://github.com/sjf4j-projects/sjf4j/commit/8c67754e2f3c1cc460e24574bf53a98dd438946a) | 25.0.5.1+2 | Best 2 Mean, 1s | [Creek Full report](schema/2026-12-18-v1.5.5-snapshot.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/50344353621) |
| v1.5.0 (GitHub Actions; exploratory) | [`c1d380c6327a`](https://github.com/sjf4j-projects/sjf4j/commit/c1d380c6327a32d8302d16738cb63dbd5fd2be5f) | 25.0.5 | Original 3-fork JMH mean, 400ms | [Creek Full report](schema/2026-11-09-v1.5.0.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/42543397629) |

## Reporting and ranking results

- **Current Full metric: Best 2 Mean**, calculated independently for every exact benchmark method. Average the five measurement iterations **within each fork**, discard that method's slowest fork, then average the remaining two. Do not share excluded forks across methods or implementations.
- The **historical v1.5.0 report uses the original 3-fork JMH mean**, not Best 2. Preserve its published numbers and aggregation label.
- Report AverageTime in **µs/op** (lower is better). Ratios use unrounded baseline / candidate latency; above 1× indicates a faster candidate. Use a dash when no equivalent result was measured.
- Preserve all three fork means, original JMH score and score error. The JMH error is **not** a Best 2 Mean confidence interval.
- Report **B/op** using the untrimmed `gc.alloc.rate.norm` score, not allocation values selected by the latency fork ranking.

## Interpreting changes

- Treat Validation and Roundtrip as separate workloads, and do not compare different input representations as equivalent.
- Comparisons against the two binding-only controls include validation on only one side; they do not isolate validator overhead.
- For a controlled regression claim, match hardware, JDK build, source fixture, benchmark protocol and statistical aggregation. Shared GitHub runners are diagnostic, not a hardware-independent performance guarantee.
