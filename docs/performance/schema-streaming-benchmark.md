# Schema Streaming Benchmark

Five datasets share the same six end-to-end parsing and validation methods.

| Dataset | Dialect | Documents |
|---|---|---:|
| Creek | Draft 2020-12 | 1 |
| StyleCop | Draft 7 | 100 |
| Gitpod | Draft 7 | 100 |
| Ansible Meta | Draft 7 | 100 |
| OpenAPI | Draft 2020-12 | 20 |

Creek uses the existing serialized model. StyleCop, Gitpod and Ansible Meta
remain original domain-inspired synthetic workloads.

OpenAPI uses the complete, unmodified schema and a fixed 20-document subset of the 107 instances from
[Sourcemeta JSON Schema Benchmark](https://github.com/sourcemeta-research/jsonschema-benchmark/tree/4e25ddef8a72527defc24eb939af0e2b5f362023/schemas/openapi)
(pinned revision `4e25ddef8a72527defc24eb939af0e2b5f362023`, OpenAPI 3.1 schema
2022-10-07). The subset retains size diversity and every root/component member
observed in the full corpus; original documents and ordering are preserved.
It occupies 2,651,199 bytes (2,684,480 bytes including the schema) uncompressed.
The Gradle task `downloadOpenApiBenchmarkFixtures` fetches and verifies both
original files, then selects the pinned line numbers, verifies the sample hash
and caches only the schema and sample under the testbench build directory. JMH resource
preparation invokes it automatically; ordinary tests do not need the corpus.
The first JMH build after a clean checkout needs network access. This replaces
the earlier simplified OpenAPI workload, so its timings are not comparable
with the earlier dataset.

Each operation parses and validates the entire selected dataset using identical
UTF-8 bytes. The six implementations are NetworkNT, Corvus Java 0.1.6,
SJF4J Runtime, Dynamic Compiled Node, Dynamic Compiled Streaming and APT
Compiled Streaming. Compilation and fixture verification are outside timing.
SJF4J compiled validators permit fallback.

Run from the repository root with JDK 25:

```bash
bash scripts/benchmark-schema-streaming.sh quick
bash scripts/benchmark-schema-streaming.sh full
```

Smoke verifies all 30 cases in one job. GitHub Actions Quick and Full run five dataset jobs in parallel, with six implementations serially on each runner. A final job aggregates all 30 results and preserves per-dataset runner metadata. Compare implementations within each dataset, not absolute timings across runners. Local runs default to all datasets; pass a second argument (e.g. `full openapi`) to select one dataset. Quick is diagnostic; Full uses the fastest two
of three fork means for latency and untrimmed allocation. Results are reported
per dataset in µs/op and B/op; an operation is a complete dataset pass.

Corvus uses its direct `Validator.isValid(byte[])` API, which reuses parsing buffers.

For diagnostic parsing and validation breakdown (not part of the regular workflow):

```bash
./gradlew :sjf4j-testbench:jmhJar
java -jar sjf4j-testbench/build/libs/*-jmh.jar '.*SchemaValidationBreakdownBenchmark.*' -p dataset=stylecop,openapi -prof gc
```

The diagnostic compares standalone parsing, pre-parsed validation, explicit
parse + validation, and direct byte validation. Each operation processes the
whole dataset. Pre-parsed documents are prepared outside measurement. Direct
Corvus parsing uses reusable buffers, so its cost cannot be inferred by simply
subtracting standalone parse timings.
