# Streaming Validating Benchmark

End-to-end JSON Schema validation of the existing Creek fixture, comparing
Jackson2 + NetworkNT, Jackson2 + SJF4J Runtime and Jackson2 + SJF4J Streaming.

The benchmark deliberately reuses the exact Draft 2020-12 schema,
`TestModel`, and `ModelState` fixture from
[`CreekSchemaBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/CreekSchemaBenchmark.java).
It does not generate a synthetic document or change the Creek data to suit
Streaming.

## Comparison

All three methods consume the same JSON bytes serialized once by the same
Jackson2 `ObjectMapper` configured with
`USE_BIG_DECIMAL_FOR_FLOATS`. Parsing and validation are both inside the
timed operation; schema and validator initialization are outside timing.

| Implementation | Timed operation |
| --- | --- |
| Jackson2 + NetworkNT | Jackson2 `readTree(bytes)` + NetworkNT validation |
| Jackson2 + SJF4J Runtime | Jackson2 `readTree(bytes)` + Runtime `SchemaPlan.isValid` |
| Jackson2 + SJF4J Streaming | Compiled Streaming Validator reads the original `byte[]` |

The Runtime and NetworkNT paths validate a Jackson2 `JsonNode`; the Streaming
path validates the same serialized representation directly through the
Jackson2 streaming backend. This isolates the end-to-end benefit of avoiding
the complete `JsonNode` materialization while keeping the parser backend,
serialized input, schema and validation result aligned.

The Streaming Validator uses `fallback=true` for Creek's existing schema,
which includes polymorphic `oneOf` references and UUID formats. Any localized
fallback required by those constraints is part of the measured Streaming
operation. The Runtime path uses non-strict format handling, matching the
existing Creek benchmark; fixture setup verifies all three implementations
accept the same input before measurement. Exact decimal preservation is also
checked during setup.

## Workload and timing boundaries

- **Data:** the single existing `ModelState.TEST_MODEL` Creek fixture.
- **Schema:** `classpath:/schema/creek-2020-12.json`, Draft 2020-12.
- **Serialization:** Jackson2, `USE_BIG_DECIMAL_FOR_FLOATS`; bytes are created once
  in trial setup and reused by all methods.
- **Timed:** Jackson2 parsing (where applicable), schema evaluation and
  Streaming parser traversal/fallback.
- **Excluded:** schema loading/planning, NetworkNT schema initialization,
  generated validator construction, fixture serialization and correctness checks.
- **JMH:** one thread; Full uses three forks, five 1s warmups and five 1s
  measurements, with GC profiling. Latency is reported as Best 2 Mean; allocation
  uses the untrimmed `gc.alloc.rate.norm` B/op.

## Example

```java
// Jackson2 + NetworkNT
boolean networkntValid = networknt.validate(
        JACKSON.readTree(json), OutputFormat.BOOLEAN);

// Jackson2 + SJF4J Runtime
boolean runtimeValid = plan.isValid(JACKSON.readTree(json), false);

// Jackson2 + SJF4J Streaming
boolean streamingValid = streamingValidator.isValid(json);
```

## Running

JDK 25 is required.

```bash
./scripts/benchmark-streaming-validating.sh smoke
./scripts/benchmark-streaming-validating.sh quick
./scripts/benchmark-streaming-validating.sh full
```

The dedicated
[GitHub Actions workflow](../../.github/workflows/streaming-validating-benchmark.yml)
runs all three methods in the same job and retains the raw JMH JSON, log,
generated report and runner metadata as an artifact.

## Results

The first accepted Full run will be recorded here. Smoke and Quick runs are
correctness/diagnostic runs and are not performance baselines.

## Baseline policy

- Compare only the three implementations in this benchmark; do not compare
  these timings with the multi-backend synthetic Streaming Validator workload.
- Preserve the exact Creek fixture, schema, Jackson2 configuration and bytes.
- Keep parsing inside the timed operation for all methods that parse. Do not
  compare pre-parsed NetworkNT/Runtime validation against end-to-end Streaming.
- Keep schema planning and validator construction outside timing.
- Interpret ratios as end-to-end validation cost, not isolated evaluator cost.
