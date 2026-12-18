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
Both files are bundled as classpath resources; no fixture downloads are needed.
This replaces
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

## Full baseline — 2026-12-18

[Detailed Full report](schema-streaming/2026-12-18-v1.5.5-snapshot.md) · [GitHub Actions #50330588746](https://github.com/sjf4j-projects/sjf4j/actions/runs/50330588746)

| Dataset | CPU | NetworkNT / APT Streaming | Corvus / APT Streaming |
| --- | --- | ---: | ---: |
| Creek | AMD EPYC 9V45 | 5.68x | 0.58x |
| StyleCop | Intel Xeon 6975P-C | 2.78x | 0.64x |
| Gitpod Configuration | AMD EPYC 9V74 | 4.15x | 0.71x |
| Ansible Meta | AMD EPYC 9V45 | 4.57x | 0.62x |
| OpenAPI | AMD EPYC 7763 | 3.18x | 0.70x |

Higher is better for SJF4J. The detailed report retains all six implementations,
fork means, latency and allocation for all 30 cases. Each dataset establishes
its own CPU-specific rolling baseline; these are not cross-CPU comparisons.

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
