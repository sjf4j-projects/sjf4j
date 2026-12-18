# Schema Streaming performance baseline

SJF4J **Runtime**, **Dynamic Compiled Node** and **Dynamic Compiled Streaming**
versus **Corvus Java** and **NetworkNT** for end-to-end JSON Schema validation.
Every timed operation parses and validates the same serialized JSON input.
The primary workload is
[`SchemaStreamingBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/SchemaStreamingBenchmark.java).

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

| Component | Version | Role |
| --- | --- | --- |
| Jackson2 Databind | `2.22.4` | Shared tree parser and SJF4J backend |
| NetworkNT JSON Schema Validator | `2.0.5` | Jackson JsonNode-based validation |
| Corvus Java (`corvus-json-schema`) | `0.1.6` | Direct byte-array parsing and validation |
| JMH | `1.37` | Benchmark harness |

Versions are declared in [`sjf4j-testbench/build.gradle.kts`](../../sjf4j-testbench/build.gradle.kts)
at the measured [source commit](https://github.com/sjf4j-projects/sjf4j/commit/4b6330bb429b3f2331a559ea31abc00d1b55746c).

## Code examples

Representative validation calls (imports and fixture setup omitted).
Schemas and validators are prepared outside the timed methods. All methods
receive the same UTF-8 `byte[]` input.

**Corvus Java**

```java
Validator validator = Validator.compile(schema);
boolean valid = validator.isValid(bytes);
```

**NetworkNT**

```java
boolean valid = validator.validate(jackson.readTree(bytes), OutputFormat.BOOLEAN);
```

**SJF4J Runtime**

```java
boolean valid = plan.isValid(sjf4j.fromJson(bytes), false);
```

**SJF4J Dynamic Compiled Node**

```java
DynamicValidator validator = DynamicCompiler.compileValidator(schema, "", dialect, true);
boolean valid = validator.isValid(sjf4j.fromJson(bytes));
```

**SJF4J Dynamic Compiled Streaming**

```java
DynamicStreamingValidator validator = DynamicCompiler.compileStreamingValidator(
        schema, "", dialect, Backend.JACKSON2, true);
boolean valid = validator.isValid(bytes);
```

The compile calls above occur during setup, not measurement.
NetworkNT, Runtime and Dynamic Node parse into a node representation; Corvus
and Dynamic Streaming accept serialized input directly. Corvus reuses parsing buffers.

## Workloads

| Dataset | Dialect | Documents |
| --- | --- | ---: |
| Creek | Draft 2020-12 | 1 |
| StyleCop | Draft 7 | 100 |
| Gitpod Configuration | Draft 7 | 100 |
| Ansible Meta | Draft 7 | 100 |
| OpenAPI | Draft 2020-12 | 20 |

Creek uses the Draft 2020-12 schema and `TestModel` from the
[Creek Service JSON Schema Validation Comparison](https://github.com/creek-service/json-schema-validation-comparison)
(Apache License 2.0). The benchmark serializes the local `ModelState` fixture
with Jackson2 during setup and uses the resulting UTF-8 bytes for all implementations.
StyleCop, Gitpod and Ansible Meta use original domain-inspired synthetic workloads.

OpenAPI uses the complete, unmodified OpenAPI 3.1 schema (2022-10-07) and a
fixed 20-document subset of the 107 instances from
[Sourcemeta JSON Schema Benchmark](https://github.com/sourcemeta-research/jsonschema-benchmark/tree/4e25ddef8a72527defc24eb939af0e2b5f362023/schemas/openapi)
at revision `4e25ddef8a72527defc24eb939af0e2b5f362023`. The subset retains
size diversity and every observed root/component member, preserving original
documents and ordering. It occupies 2,651,199 bytes (2,684,480 bytes including
the schema). All resources are bundled locally; no fixture downloads are
needed. Earlier simplified OpenAPI results are not comparable.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-18)

**Full JMH · 3 independent forks · Best 2 Mean.**
[GitHub Actions run #50330588746](https://github.com/sjf4j-projects/sjf4j/actions/runs/50330588746).

**Latency (µs/op, lower is better).** Each operation processes the complete
dataset. Both ratios use Dynamic Compiled Streaming as the denominator
(`Dynamic Streaming` in the tables). Above 1× means Dynamic Streaming is faster. Ratios use
unrounded Best 2 means.

| Dataset | Corvus | NetworkNT | Runtime | Dynamic Node | Dynamic Streaming | Corvus / Dynamic Streaming | NetworkNT / Dynamic Streaming |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Creek | 0.865 | 8.490 | 3.134 | 2.032 | 1.488 | 0.58× | 5.71× |
| StyleCop | 108.235 | 467.524 | 250.996 | 219.795 | 164.444 | 0.66× | 2.84× |
| Gitpod Configuration | 71.428 | 417.161 | 221.224 | 170.167 | 98.466 | 0.73× | 4.24× |
| Ansible Meta | 58.523 | 431.167 | 199.524 | 144.403 | 89.723 | 0.65× | 4.81× |
| OpenAPI | 6,131.808 | 27,880.745 | 11,308.335 | 9,557.531 | 9,201.851 | 0.67× | 3.03× |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`
across all three forks.

| Dataset | Corvus | NetworkNT | Runtime | Dynamic Node | Dynamic Streaming |
| --- | ---: | ---: | ---: | ---: | ---: |
| Creek | 0 | 35,176 | 7,328 | 6,349 | 1,736 |
| StyleCop | 1 | 1,510,643 | 643,106 | 597,772 | 368,401 |
| Gitpod Configuration | 1 | 1,193,059 | 497,239 | 425,084 | 83,201 |
| Ansible Meta | 0 | 1,598,579 | 527,049 | 447,177 | 133,105 |
| OpenAPI | 44 | 42,456,835 | 15,584,696 | 13,407,067 | 11,728,778 |

The comparison includes all parsing and validation work, not only validation
of pre-parsed nodes. Corvus has the lowest latency and near-zero measured
allocation across these datasets. Dynamic Streaming avoids materializing a complete
node representation on supported paths.

**[Full results, fork means and CPU metadata](schema-streaming/2026-12-18-v1.5.5-snapshot.md)** ·
**[Original GitHub Actions run and artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/50330588746)**.
The full report preserves all 30 measured cases, including the additional
APT Streaming control.

## Baseline policy

- All implementations receive identical UTF-8 bytes and validate every fixture
  successfully during trial setup. Compilation, schema loading, and correctness
  checks are outside measurement.
- SJF4J uses Jackson2 with exact numeric parsing; compiled validators permit
  fallback. NetworkNT uses Jackson with exact decimal parsing.
- Full latency averages the two fastest of three fork means independently per
  case. Allocation is untrimmed.
- Each dataset uses an independent runner; comparisons are meaningful within
  the dataset, not across runners. See the dated report for exact CPU models.
- Smoke is a correctness check; Quick is diagnostic. Only matching Full
  results qualify as rolling CPU-specific baselines.

## Execute

JDK 25 is required. Local runs default to all five datasets.

```bash
bash scripts/benchmark-schema-streaming.sh smoke
bash scripts/benchmark-schema-streaming.sh quick
bash scripts/benchmark-schema-streaming.sh full
bash scripts/benchmark-schema-streaming.sh full openapi
```

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| Threads | 1 | 1 | 1 |
| GC profiler | No | Yes | Yes |

[Schema Streaming Benchmark (JDK 25)](../../.github/workflows/schema-streaming-benchmark.yml)
runs Smoke in one job and Quick/Full in five parallel dataset jobs, with six
implementations serially on each runner. An aggregate job publishes all 30
results and per-dataset metadata. The local output directory is
`build/performance/schema-streaming/`.

For diagnostic parsing and validation breakdown (not part of the regular workflow):

```bash
./gradlew :sjf4j-testbench:jmhJar
java -jar sjf4j-testbench/build/libs/*-jmh.jar '.*SchemaValidationBreakdownBenchmark.*' -p dataset=stylecop,openapi -prof gc
```

The diagnostic compares standalone parsing, pre-parsed validation, explicit
parse + validation and direct byte validation. Pre-parsed documents are
prepared outside measurement. Since Corvus reuses parsing buffers, its direct
byte-validation cost cannot be inferred by subtracting standalone parse timings.
