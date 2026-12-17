# Schema Streaming Benchmark

Five datasets share the same six end-to-end parsing and validation methods.

| Dataset | Dialect | Documents |
|---|---|---:|
| Creek | Draft 2020-12 | 1 |
| StyleCop | Draft 7 | 100 |
| Gitpod | Draft 7 | 100 |
| Ansible Meta | Draft 7 | 100 |
| OpenAPI | Draft 2020-12 | 20 |

Creek uses the existing serialized model. The four additional domain-inspired
workloads are original synthetic schemas and documents, not official schemas
or sampled upstream instances. They occupy 1,714,848 bytes uncompressed and
are bundled as classpath resources; no fixture downloads are needed.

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
