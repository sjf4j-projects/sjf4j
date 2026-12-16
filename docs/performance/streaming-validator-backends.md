# Streaming Validator Backends

End-to-end boolean JSON Schema validation from serialized `byte[]`, using
the same backend and `NodeConfig.EXACT_NUMBERS` for each comparison.

| Method | Measured operation |
| --- | --- |
| Raw + Runtime | Parse the complete document as OBNT (Map/List/scalars), then validate with a prebuilt SchemaPlan |
| Raw + Compiled | Parse the same complete document as OBNT, then invoke an already generated Compiled Node Validator |
| Streaming | Invoke the generated Compiled Streaming Validator directly on the serialized input |

The [JMH workload](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/schema/StreamingValidatorBackends.java)
uses approximately 10 KiB and 1 MiB arrays of user records, with scalar,
required-property, object and array constraints. `direct` uses
`fallback=false`. `hybrid` adds `uniqueItems` to each record's small tags
array and permits local materialization. Both valid workloads require complete
document consumption. `invalid_head` violates the first record's numeric
constraint; Streaming can return immediately, while the raw baselines must
first construct the complete tree. Report that case separately.

Fixture generation, schema planning, annotation processing and validator
construction are outside timing. Every trial verifies all three methods agree
with the expected result and verifies the uniqueItems constraint independently.
All six JSON backends are supported; each backend's three methods run on one
runner. Cross-backend absolute scores may come from different CPUs and cannot
establish a backend ranking.

## Run

```bash
bash scripts/benchmark-streaming-validator.sh quick JACKSON2
```

The [GitHub Actions workflow](../../.github/workflows/streaming-validator-backends.yml)
runs the six backends in parallel, compiling the benchmark jar once. Each
backend has 18 cases (2 sizes × 3 workloads × 3 methods). The report includes
latency (µs/op), Runtime / Streaming and Compiled / Streaming latency ratios,
and allocations (B/op) for every method. Higher latency ratios favor Streaming.

Smoke checks fixture correctness; Quick is a focused diagnostic;
Full uses three forks and Best 2 Mean latency (untrimmed allocation), following
[the performance policy](PERFORMANCE.md). Raw results, runner metadata and
fork measurements remain in Actions artifacts. No Full baseline has yet been
accepted.
