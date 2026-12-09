# Path performance baseline

SJF4J **Runtime** and **CompiledNavigator** versus **Jayway JsonPath** for
read-only JSONPath queries on prebuilt Bookstore fixtures; path compilation is
excluded from query latency and benchmarked separately. The primary workload is
[`PathFullBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/path/PathFullBenchmark.java);
`JsonPathBenchmark` is a separate exploratory suite.

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

Declared versions for the published benchmark (from the [benchmark source commit](https://github.com/sjf4j-projects/sjf4j/commit/f44911b79972453958b7090c66ba5d2a6c0620f8)):

| Component | Version | Role |
| --- | --- | --- |
| Jayway JsonPath | `3.0.0` | External JSONPath comparison |
| Jackson2 Databind | `2.22.4` | JsonNode input for the Jackson2 JsonNode group |
| JMH | `1.37` | Benchmark harness |

## Code examples

Representative **Map / List direct lookup** for `$.store.book[1].price`
(imports and fixture setup omitted). The parsed paths, compiled navigator and
input Map are prepared outside query measurements.

**Jayway JsonPath**

```java
JsonPath path = JsonPath.compile("$.store.book[1].price");
Object price = path.read(map, Configuration.defaultConfiguration());
```

**SJF4J Runtime**
```java
JsonPath path = JsonPath.parse("$.store.book[1].price");
Object price = path.getNode(map);
```

**SJF4J Compiled**
```java
@CompiledNavigator
interface MapPaths {
    MapPaths INSTANCE = CompiledInstances.create(MapPaths.class);
    
    @GetByPath("$.store.book[1].price")
    Object direct(Map<String, Object> root);
}

Object price = MapPaths.INSTANCE.direct(map);
```

JSONPath expression parsing is measured separately; the query latency
benchmarks reuse pre-parsed paths. See
[`PathFullBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/path/PathFullBenchmark.java)
for wildcard, filter, descendant, slice and other input representations.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-09)
**JDK 25.0.5.1 · JMH · 3 forks · Best 2 Mean · ns/op (lower is better)**

The figures below are measured query latency on pre-parsed data and precompiled paths. Each latency cell reports one absolute value. Speedup columns are ratios of the indicated baseline to the candidate (>1× is faster).

#### Map / List

| Query | JSONPath | Size | Jayway | Runtime | Compiled | Jayway / Runtime | Jayway / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Direct | `$.store.book[1].price` | 1KB | 191.37 | 29.99 | 8.14 | 6.38× | 23.52× |
| Direct | `$.store.book[1].price` | 10KB | 197.72 | 31.33 | 8.06 | 6.31× | 24.53× |
| Direct | `$.store.book[1].price` | 100KB | 203.87 | 32.14 | 8.08 | 6.34× | 25.24× |
| Wildcard | `$.store.book[*].author` | 1KB | 1,172.92 | 215.13 | 107.35 | 5.45× | 10.93× |
| Wildcard | `$.store.book[*].author` | 10KB | 12,291.99 | 2,043.75 | 924.60 | 6.01× | 13.29× |
| Wildcard | `$.store.book[*].author` | 100KB | 128,213.57 | 21,533.80 | 11,971.24 | 5.95× | 10.71× |
| Filter | `$.store.book[?(@.price > 10)].title` | 1KB | 2,338.34 | 332.82 | 176.81 | 7.03× | 13.22× |
| Filter | `$.store.book[?(@.price > 10)].title` | 10KB | 22,145.72 | 3,651.75 | 2,318.78 | 6.06× | 9.55× |
| Filter | `$.store.book[?(@.price > 10)].title` | 100KB | 219,937.69 | 36,457.93 | 24,620.56 | 6.03× | 8.93× |
| Descendant | `$..price` | 1KB | 1,771.10 | 357.25 | 252.64 | 4.96× | 7.01× |
| Descendant | `$..price` | 10KB | 19,536.92 | 3,835.98 | 2,796.95 | 5.09× | 6.99× |
| Descendant | `$..price` | 100KB | 199,161.16 | 37,238.90 | 28,650.22 | 5.35× | 6.95× |
| Slice | `$.store.book[1:4].title` | 1KB | 447.16 | 87.39 | 36.24 | 5.12× | 12.34× |
| Slice | `$.store.book[1:4].title` | 10KB | 451.87 | 94.09 | 38.20 | 4.80× | 11.83× |
| Slice | `$.store.book[1:4].title` | 100KB | 476.05 | 91.73 | 37.76 | 5.19× | 12.61× |

#### Jackson2 JsonNode

| Query | JSONPath | Size | Jayway | Runtime | Compiled | Jayway / Runtime | Jayway / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Direct | `$.store.book[1].price` | 1KB | 249.21 | 60.48 | 28.79 | 4.12× | 8.66× |
| Direct | `$.store.book[1].price` | 10KB | 246.32 | 63.35 | 30.37 | 3.89× | 8.11× |
| Direct | `$.store.book[1].price` | 100KB | 273.17 | 61.73 | 30.71 | 4.43× | 8.89× |
| Wildcard | `$.store.book[*].author` | 1KB | 1,717.71 | 346.28 | 186.98 | 4.96× | 9.19× |
| Wildcard | `$.store.book[*].author` | 10KB | 18,497.97 | 3,191.64 | 2,298.21 | 5.80× | 8.05× |
| Wildcard | `$.store.book[*].author` | 100KB | 186,303.50 | 32,523.61 | 22,423.08 | 5.73× | 8.31× |
| Filter | `$.store.book[?(@.price > 10)].title` | 1KB | 3,080.50 | 689.26 | 681.12 | 4.47× | 4.52× |
| Filter | `$.store.book[?(@.price > 10)].title` | 10KB | 31,169.21 | 7,569.41 | 8,940.46 | 4.12× | 3.49× |
| Filter | `$.store.book[?(@.price > 10)].title` | 100KB | 326,372.58 | 78,031.89 | 91,489.29 | 4.18× | 3.57× |
| Descendant | `$..price` | 1KB | 2,673.72 | 1,431.71 | 1,243.53 | 1.87× | 2.15× |
| Descendant | `$..price` | 10KB | 27,761.80 | 14,549.68 | 13,267.45 | 1.91× | 2.09× |
| Descendant | `$..price` | 100KB | 303,389.30 | 142,973.32 | 131,100.79 | 2.12× | 2.31× |
| Slice | `$.store.book[1:4].title` | 1KB | 613.25 | 130.63 | 69.64 | 4.69× | 8.81× |
| Slice | `$.store.book[1:4].title` | 10KB | 605.95 | 146.87 | 96.61 | 4.13× | 6.27× |
| Slice | `$.store.book[1:4].title` | 100KB | 660.60 | 140.11 | 87.43 | 4.71× | 7.56× |

#### POJO (Jayway does not support this input)

| Query | JSONPath | Size | Runtime | Compiled | Runtime / Compiled |
| --- | --- | ---: | ---: | ---: | ---: |
| Direct | `$.store.book[1].price` | 1KB | 69.66 | 1.83 | 38.03× |
| Direct | `$.store.book[1].price` | 10KB | 70.59 | 1.84 | 38.41× |
| Direct | `$.store.book[1].price` | 100KB | 71.34 | 1.84 | 38.83× |
| Wildcard | `$.store.book[*].author` | 1KB | 410.11 | 46.59 | 8.80× |
| Wildcard | `$.store.book[*].author` | 10KB | 3,649.89 | 376.26 | 9.70× |
| Wildcard | `$.store.book[*].author` | 100KB | 35,105.56 | 4,401.17 | 7.98× |
| Filter | `$.store.book[?(@.price > 10)].title` | 1KB | 598.03 | 39.48 | 15.15× |
| Filter | `$.store.book[?(@.price > 10)].title` | 10KB | 5,449.09 | 916.88 | 5.94× |
| Filter | `$.store.book[?(@.price > 10)].title` | 100KB | 53,435.85 | 10,253.84 | 5.21× |
| Descendant | `$..price` | 1KB | 760.47 | 697.00 | 1.09× |
| Descendant | `$..price` | 10KB | 7,094.54 | 6,385.95 | 1.11× |
| Descendant | `$..price` | 100KB | 68,362.54 | 62,403.70 | 1.10× |
| Slice | `$.store.book[1:4].title` | 1KB | 146.23 | 15.52 | 9.42× |
| Slice | `$.store.book[1:4].title` | 10KB | 149.53 | 15.54 | 9.62× |
| Slice | `$.store.book[1:4].title` | 100KB | 149.71 | 15.41 | 9.72× |

#### JSONPath Parsing

Measures parsing JSONPath expressions into reusable query objects: `JsonPath.parse()` for SJF4J and `JsonPath.compile()` for Jayway. This excludes document parsing and query execution.

| JSONPath | Jayway | SJF4J | Jayway / SJF4J |
| --- | --- | ---: | ---: |
| `$.store.book[1].price` | 156.36 | 67.35 | 2.32× |
| `$.store.bicycle.color` | 110.74 | 60.94 | 1.82× |
| `$.store.book[*].author` | 126.29 | 65.04 | 1.94× |
| `$..price` | 47.99 | 30.06 | 1.60× |
| `$.store.book[?(@.price > 10)].title` | 568.43 | 202.64 | 2.81× |
| `$.store.book[0,2].title` | 223.90 | 97.82 | 2.29× |
| `$.store.book[1:4].title` | 176.36 | 78.46 | 2.25× |

#### Allocation — selected 100KB queries

**B/op**, from the original, untrimmed JMH `gc.alloc.rate.norm` metric (lower is better). Each ratio is baseline allocation divided by candidate allocation (>1× means less allocation for the candidate).

| Input | Query | Jayway | Runtime | Compiled | Jayway / Runtime | Jayway / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Map / List | Wildcard | 579,465 | 15,120 | 15,072 | 38.32× | 38.45× |
| Map / List | Filter | 1,000,346 | 6,864 | 6,808 | 145.73× | 146.93× |
| Map / List | Descendant | 951,361 | 15,128 | 15,096 | 62.89× | 63.02× |
| Jackson2 JsonNode | Wildcard | 1,130,105 | 15,120 | 15,064 | 74.74× | 75.02× |
| Jackson2 JsonNode | Filter | 1,881,522 | 6,876 | 6,809 | 273.63× | 276.34× |
| Jackson2 JsonNode | Descendant | 1,757,954 | 15,292 | 15,257 | 114.96× | 115.22× |

POJO (Jayway does not support this input):

| Query | Runtime | Compiled | Runtime / Compiled |
| --- | --- | ---: | ---: |
| Wildcard | 15,120 | 15,024 | 1.01× |
| Filter | 6,867 | 6,760 | 1.02× |
| Descendant | 15,257 | 15,216 | 1.00× |

#### Summary

At the tested 1/10/100KB sizes, SJF4J Runtime and CompiledNavigator each were faster than Jayway in **30 of 30** comparable Map and JsonNode query cases. CompiledNavigator was faster than Runtime in **43 of 45** comparable Map, JsonNode, and POJO query cases. Runtime was faster in the 10KB and 100KB JsonNode Filter cases. SJF4J expression parsing was faster than Jayway in **7 of 7** cases.

All **134 JMH cases** completed: 45 Map, 45 JsonNode, 30 POJO and 14 Parse. All five query types have CompiledNavigator implementations for all three data representations. Supported Filter predicates compile directly; Descendant traversal is generated without full-path runtime fallback. The Filter workload is numeric (`@.price > 10`); this run does not measure regex function execution.

All four groups used Intel Xeon 6975P-C in separate GitHub-hosted runner jobs. These are exploratory measurements; compare implementations within the same input type and runner job. Map 1KB compiled Filter, Map 1KB Jayway Slice, JsonNode 10KB compiled Descendant, JsonNode 10KB Jayway Slice and SJF4J Filter Parsing exhibit fork variation; see the full measurements.

**[Full versioned report and methodology](path/2026-12-09-v1.5.5-snapshot.md)** · **[GitHub Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/48198092210)**

## Baseline policy

- Deterministic Bookstore fixture; actual JSON sizes: **1,021 / 10,267 / 102,395 bytes** (12 / 123 / 1,229 books), nominal 1/10/100KB; approximately 30% of records satisfy the Filter predicate.
- All data instances and query expressions are created outside timed query operations, with result-equivalence validation before measurement.
- GitHub-hosted Ubuntu 24.04 x86-64 runners with Temurin OpenJDK 25.0.5.1+2: all four groups used Intel Xeon 6975P-C. Shared runners are exploratory, not a hardware-independent performance guarantee.
- Source commit: [`f44911b79972`](https://github.com/sjf4j-projects/sjf4j/commit/f44911b79972453958b7090c66ba5d2a6c0620f8).

- **Measured boundary:** query execution uses pre-parsed data and precompiled paths; the Parse group measures expression compilation only.
- **Comparable inputs:** Use Jayway as the common baseline for Map / List and Jackson2 JsonNode; use Runtime as the baseline for POJO, where Jayway is unavailable.
- Smoke validates setup and equivalence, Quick is diagnostic, and Full is the benchmark profile. Neither Smoke nor GitHub-hosted timings constitute a controlled release baseline.

## Execute

JDK 25 is required. Without a group argument, the script runs all four groups (Map, JsonNode, POJO and Parse) and builds the JMH jar once.

```bash
./scripts/benchmark-path.sh smoke
./scripts/benchmark-path.sh quick
./scripts/benchmark-path.sh full
# Optional focused groups:
./scripts/benchmark-path.sh full map
./scripts/benchmark-path.sh full jsonnode
./scripts/benchmark-path.sh full pojo
./scripts/benchmark-path.sh full parse
```

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| Input groups | All by default | All by default | All by default |
| GC profiler | No | Yes | Yes |

Quick/Full outputs are under `build/performance/path/<group>/`, with a JMH JSON file and metadata for each group. Set `PATH_SKIP_BUILD=1` to reuse the built JMH jar for a focused run. A complete run covers 45 Map + 45 JsonNode + 30 POJO + 14 Parse = **134 cases**.

## GitHub Actions Full (exploratory)

[Path Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/path-benchmark.yml) → **Run workflow**.

The workflow builds the JMH jar once, runs Map / JsonNode / POJO / Parse in separate GitHub-hosted Ubuntu 24.04 jobs, and uploads raw per-group artifacts plus a combined report. Pull requests run Smoke checks, not Full JMH measurements.

See the CPU baseline index for matching group/CPU results. Shared runner scheduling is not controlled.

## Maintaining history in the repository

1. Run the complete Full suite with a fixed source commit and record the precise JDK, OS and CPU models.
2. Save a dated, versioned report under `docs/performance/path/`, including source SHA, workflow link, JMH settings and input sizes. Preserve the original raw JMH JSON and environment metadata with the run artifacts.
3. Update the release index below. Never replace the previous performance snapshot with newer measurements.
4. For a regression investigation, compare matching queries and input shapes on equivalent hardware, and inspect all fork means and allocation alongside Best 2 Mean.

## CPU baseline index

| Group | CPU | Latest accepted report |
| --- | --- | --- |
| Map / Parse | AMD EPYC 7763 | [2026-11-11](path/2026-11-11-v1.5.0.md) |
| POJO | AMD EPYC 7763 | [2026-11-28](path/2026-11-28-v1.5.3-snapshot.md) |
| JsonNode | AMD EPYC 9V74 | [2026-11-11](path/2026-11-11-v1.5.0.md) |
| Map / JsonNode / POJO / Parse | Intel Xeon 6975P-C | [2026-12-09](path/2026-12-09-v1.5.5-snapshot.md) |

## Release index

| Release | Commit | JDK | Results |
| --- | --- | --- | --- |
| v1.5.5-SNAPSHOT (GitHub Actions; exploratory) | [`f44911b79972`](https://github.com/sjf4j-projects/sjf4j/commit/f44911b79972453958b7090c66ba5d2a6c0620f8) | 25.0.5.1+2 | [Full 1/10/100KB report](path/2026-12-09-v1.5.5-snapshot.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/48198092210) |
| v1.5.3-SNAPSHOT (GitHub Actions; exploratory) | [`857c5872ddfc`](https://github.com/sjf4j-projects/sjf4j/commit/857c5872ddfc56679a3cf3f635202ac2b90e7b46) | 25.0.5.1+2 | [Full 1/10/100KB report](path/2026-11-28-v1.5.3-snapshot.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/46130448820) |
| v1.5.0 (GitHub Actions; exploratory) | [`148b26e881d6`](https://github.com/sjf4j-projects/sjf4j/commit/148b26e881d6fad2fcb2a06684a779c0880c6baf) | 25.0.5+8 | [Full 1/10/100KB report](path/2026-11-11-v1.5.0.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/42960489260) |

## Reporting and ranking results

**Full uses 3 independent forks.** Use per-case **Best 2 Mean**, calculated independently for each benchmark method, query, data representation and size:

- AverageTime, 1 thread, 3 independent forks, 5 × 1s warmup and 5 × 1s measurement, JMH allocation profiler.
- **Best 2 Mean**: average five iterations within each fork; discard each case's slowest fork independently and average the remaining two. The original JMH score/error and B/op are untrimmed; JMH error is not a Best 2 Mean confidence interval.

- Report latency in **ns/op** (lower is better); each table cell contains an absolute score. Compute speedup from unrounded baseline / candidate latency, so **above 1×** means the candidate is faster.
- Present Jayway, Runtime and Compiled as distinct values when supported. Use Jayway / Runtime and Jayway / Compiled when Jayway is available, and Runtime / Compiled otherwise.
- Preserve the original three-fork JMH score, error and B/op; do not attach the original JMH error to Best 2 Mean.

## Interpreting changes

- Best 2 Mean is a selected lower-latency estimate, not a random-fork mean or confidence interval. Inspect all three forks when interpreting small differences.
- Avoid treating different CPU models, JDK builds, input shapes or benchmark profiles as controlled A/B tests.
- Track both latency and **B/op**; a faster score with substantially higher allocation warrants investigation.
