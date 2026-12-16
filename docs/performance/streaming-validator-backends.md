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
fork measurements remain in Actions artifacts. The Full baseline was accepted on December 16, 2026. The table below
shows the 1 MiB workloads. Latency is Best 2 Mean of three independent JMH
forks (µs/op); allocation is untrimmed JMH B/op. The run used Temurin
25.0.5.1 / JDK 25 on hosted GitHub Actions runners. Cross-backend absolute
scores are not a backend ranking because jobs may run on different CPUs.

## Accepted Full Results — 1 MiB (December 16, 2026)

| KiB | Backend | Workload | Raw + Runtime | Raw + Compiled | Streaming | Runtime / Streaming | Compiled / Streaming | Runtime B/op | Compiled B/op | Streaming B/op |
|---:|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 1024 | JSONP | direct | 10150.672 | 8435.569 | 7017.739 | 1.45x | 1.20x | 12442555 | 11042762 | 7025788 |
| 1024 | JSONP | hybrid | 10510.635 | 8927.042 | 7887.240 | 1.33x | 1.13x | 13915839 | 12810794 | 9162051 |
| 1024 | JSONP | invalid_head | 6984.063 | 7100.199 | 1.141 | 6120.78x | 6222.57x | 10674696 | 10674408 | 8896 |
| 1024 | SIMPLE | direct | 7026.056 | 5892.160 | 5169.042 | 1.36x | 1.14x | 10536746 | 9136954 | 5119988 |
| 1024 | SIMPLE | hybrid | 7301.679 | 6291.987 | 5623.461 | 1.30x | 1.12x | 12010027 | 10904925 | 7329912 |
| 1024 | SIMPLE | invalid_head | 4905.694 | 5054.072 | 2.461 | 1993.76x | 2054.06x | 8769399 | 8769111 | 25344 |
| 1024 | JACKSON2 | direct | 4456.220 | 3208.372 | 2456.538 | 1.81x | 1.31x | 8288455 | 6888655 | 2871690 |
| 1024 | JACKSON2 | hybrid | 4630.089 | 3525.383 | 2977.053 | 1.56x | 1.18x | 9761738 | 8656625 | 5081613 |
| 1024 | JACKSON2 | invalid_head | 2388.135 | 2436.705 | 0.093 | 25700.89x | 26223.61x | 6520651 | 6520361 | 709 |
| 1024 | FASTJSON2 | direct | 3848.350 | 2733.474 | 1671.173 | 2.30x | 1.64x | 8287779 | 6887987 | 2871020 |
| 1024 | FASTJSON2 | hybrid | 4066.804 | 3131.726 | 2117.728 | 1.92x | 1.48x | 9761061 | 8655958 | 5080943 |
| 1024 | FASTJSON2 | invalid_head | 1783.175 | 1767.160 | 22.297 | 79.97x | 79.25x | 6519983 | 6519693 | 128 |
| 1024 | GSON | direct | 8437.425 | 6853.272 | 5691.143 | 1.48x | 1.20x | 11807900 | 10408105 | 6391136 |
| 1024 | GSON | hybrid | 8849.553 | 7470.559 | 6799.047 | 1.30x | 1.10x | 13281183 | 12176077 | 8601064 |
| 1024 | GSON | invalid_head | 5450.512 | 5660.417 | 1.096 | 4974.44x | 5166.01x | 10040042 | 10039755 | 11136 |
| 1024 | JACKSON3 | direct | 4407.788 | 3318.025 | 2594.797 | 1.70x | 1.28x | 8288485 | 6888688 | 2871722 |
| 1024 | JACKSON3 | hybrid | 4645.847 | 3631.214 | 3000.739 | 1.55x | 1.21x | 9761768 | 8656658 | 5081645 |
| 1024 | JACKSON3 | invalid_head | 2438.925 | 2363.928 | 0.124 | 19638.73x | 19034.84x | 6520683 | 6520393 | 739 |

Streaming is faster and allocates less than both raw baselines for every
valid complete-scan workload. For `invalid_head`, the first record violates
a numeric constraint; Streaming can stop there, while both raw baselines
first materialize the complete OBNT tree. These early-termination ratios are
therefore reported separately and are not comparable to full-document scans.

[GitHub Actions run #49729464624](https://github.com/sjf4j-projects/sjf4j/actions/runs/49729464624) · All seven jobs succeeded; raw JMH results and fork measurements are retained in the workflow artifacts.
