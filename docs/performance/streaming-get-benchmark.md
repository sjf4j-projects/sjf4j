# Streaming Get performance baseline

SJF4J Compiled Streaming Navigator versus **Jackson 2** for end-to-end
JSON Pointer Get from serialized JSON. This suite measures parser creation,
navigation, result materialization and parser close. It does not measure
lookup on a prebuilt tree.

The workload is
[`StreamingGetBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/path/StreamingGetBenchmark.java).
For cross-backend Get/Find comparisons, see
[Streaming Navigator Backends](streaming-navigator-backends.md).

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

| Component | Version | Role |
| --- | --- | --- |
| Jackson 2 Databind | `2.22.4` | JsonNode and ObjectReader baselines; Jackson 2 parser backend |
| JMH | `1.37` | Benchmark harness |

Versions are from the [benchmark source commit](https://github.com/sjf4j-projects/sjf4j/commit/9826d0eacce0e7252432edc2fb433bc0a151e74d).

## Workload

All three implementations receive the same JSON String for each case.
Documents are approximately 10 KiB or 1 MiB (1024 KiB). The selected branch
appears before (**Head**) or after (**Tail**) a large ignored array of User
objects. Simple and nested paths select the same User record
(`int id, String name, List<String> tags`) or its name.

| Query | JSON Pointer | Return type |
| --- | --- | --- |
| Name | `/users/2/name` | String |
| User | `/users/2` | User |
| Nested Name | `/departments/3/teams/2/members/5/profile/name` | String |
| Nested User | `/departments/3/teams/2/members/5/profile` | User |

Nested fixtures include unselected siblings before and after the selected
branch at every array level. Head/Tail changes only the placement of root
padding. All mappers, readers, pointers, generated instances and input Strings
are prepared outside the timed methods. Trial setup verifies equivalent
results before measurement.

| Implementation | Measured operation |
| --- | --- |
| Jackson Tree | Parse the full document into JsonNode, resolve the pointer, extract String or bind User |
| Jackson Reader.at | Read the selected subtree using a preconfigured ObjectReader and JSON Pointer |
| SJF4J Early | Generated Portable Streaming Navigator with Jackson 2 backend and default `fullScan=false` |

Reader.at is the like-for-like streaming reference. Both it and SJF4J
may stop after the selected value; neither needs to materialize the entire
document. Tree measures the cost of full-tree materialization plus lookup,
not just JSON Pointer evaluation. The fixtures have unique member names
and an existing target of the declared type. Missing targets, coercion
and malformed trailing content may have different semantics.

## Code examples

Representative calls for the simple Name and User cases (imports and
fixture construction omitted).

**Jackson Tree**

```java
// Prepared outside measurement
JsonPointer namePointer = JsonPointer.compile("/users/2/name");
JsonPointer userPointer = JsonPointer.compile("/users/2");

// Measured operations
String name = mapper.readTree(json).at(namePointer).textValue();
User user = mapper.treeToValue(mapper.readTree(json).at(userPointer), User.class);
```

**Jackson Reader.at**

```java
// Prepared outside measurement
ObjectReader nameReader = mapper.readerFor(String.class).at(namePointer)
        .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
ObjectReader userReader = mapper.readerFor(User.class).at(userPointer)
        .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

// Measured operations
String name = nameReader.readValue(json);
User user = userReader.readValue(json);
```

Trailing-token checking is disabled explicitly (the Jackson 2 default) to
allow early completion without requiring document-end validation.

**SJF4J**

```java
@CompiledNavigator(backend = Backend.JACKSON2)
public interface Paths {
    @GetByPath("/users/2/name")
    String name(@Input String json);

    @GetByPath("/users/2")
    User user(@Input String json);
}

// Prepared outside measurement
Paths paths = CompiledInstances.create(Paths.class);

// Measured operations
String name = paths.name(json);
User user = paths.user(json);
```

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-15)

**Full JMH · Temurin 25.0.5.1+2-LTS · 3 independent forks · Best 2 Mean.**
All 48 cases completed successfully in
[GitHub Actions run #49459955056](https://github.com/sjf4j-projects/sjf4j/actions/runs/49459955056).
Latency below is recalculated from the artifact's original JMH JSON fork
data using the standard Best 2 Mean policy.

#### Latency (µs/op, lower is better)

Ratios = Jackson latency / SJF4J Early latency. Above 1× means SJF4J is faster.
Ratios use unrounded scores.

**10 KiB**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 39.736 | 1.025 | 0.987 | 40.270× | 1.039× |
| Head | User | 41.111 | 1.406 | 1.176 | 34.955× | 1.195× |
| Head | Nested Name | 41.613 | 3.924 | 3.805 | 10.938× | 1.031× |
| Head | Nested User | 42.821 | 4.402 | 4.094 | 10.459× | 1.075× |
| Tail | Name | 39.325 | 20.053 | 20.707 | 1.899× | 0.968× |
| Tail | User | 39.339 | 20.832 | 20.358 | 1.932× | 1.023× |
| Tail | Nested Name | 40.956 | 21.622 | 21.523 | 1.903× | 1.005× |
| Tail | Nested User | 39.883 | 22.598 | 22.195 | 1.797× | 1.018× |

**1 MiB (1024 KiB)**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 3,896.030 | 0.888 | 0.783 | 4,976.620× | 1.135× |
| Head | User | 3,937.843 | 1.210 | 1.018 | 3,867.252× | 1.188× |
| Head | Nested Name | 3,848.250 | 4.098 | 3.922 | 981.291× | 1.045× |
| Head | Nested User | 3,860.678 | 4.372 | 4.187 | 922.056× | 1.044× |
| Tail | Name | 3,884.390 | 2,388.675 | 2,375.480 | 1.635× | 1.006× |
| Tail | User | 4,089.430 | 2,329.879 | 2,353.648 | 1.737× | 0.990× |
| Tail | Nested Name | 3,920.988 | 2,364.095 | 2,400.630 | 1.633× | 0.985× |
| Tail | Nested User | 4,002.385 | 2,342.910 | 2,356.008 | 1.699× | 0.994× |

#### Allocation (B/op, lower is better)

Untrimmed JMH `gc.alloc.rate.norm`. Ratios compare allocated bytes, not
latency or peak memory. Ratios use unrounded scores.

**10 KiB**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 77,528 | 1,072 | 800 | 96.91× | 1.34× |
| Head | User | 78,088 | 1,491 | 1,048 | 74.51× | 1.42× |
| Head | Nested Name | 83,344 | 1,736 | 1,059 | 78.72× | 1.64× |
| Head | Nested User | 83,904 | 2,131 | 1,328 | 63.18× | 1.60× |
| Tail | Name | 77,528 | 1,096 | 779 | 99.55× | 1.41× |
| Tail | User | 78,088 | 1,512 | 1,048 | 74.50× | 1.44× |
| Tail | Nested Name | 83,344 | 1,760 | 1,080 | 77.16× | 1.63× |
| Tail | Nested User | 83,904 | 2,152 | 1,328 | 63.17× | 1.62× |

**1 MiB (1024 KiB)**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 7,704,069 | 1,136 | 832 | 9,259.64× | 1.37× |
| Head | User | 7,704,633 | 1,555 | 1,112 | 6,928.58× | 1.40× |
| Head | Nested Name | 7,710,588 | 1,800 | 1,112 | 6,933.81× | 1.62× |
| Head | Nested User | 7,711,150 | 2,195 | 1,392 | 5,539.50× | 1.58× |
| Tail | Name | 7,704,070 | 1,227 | 868 | 8,875.75× | 1.41× |
| Tail | User | 7,704,633 | 1,595 | 1,129 | 6,824.90× | 1.41× |
| Tail | Nested Name | 7,710,588 | 1,866 | 1,129 | 6,829.65× | 1.65× |
| Tail | Nested User | 7,711,151 | 2,235 | 1,409 | 5,473.39× | 1.59× |

#### Key findings

- **Streaming vs Tree:** when the target is near the beginning of a 1 MiB
  document, SJF4J is approximately 922–4,977× faster than full-tree
  materialization. For tail targets the speedup is 1.63–1.74×.
  The large head-target ratios primarily reflect early termination and
  avoiding whole-tree construction, not compilation alone.
- **Streaming vs Reader.at:** for head targets, SJF4J is 1.03–1.20× faster
  across both sizes. Tail targets are broadly comparable (0.97–1.02×):
  scanning the ignored prefix dominates the measured time.
- **Allocation:** SJF4J allocates approximately 25–39% less than Reader.at
  across the measured cases. For 1 MiB inputs it allocates 832–1,409 B/op
  versus approximately 7.7 MB/op for Tree, even when the target is at the
  tail. Input construction is excluded; these are allocations per
  invocation, not total live memory.

## Baseline policy

The Full run used GitHub-hosted Ubuntu 24.04, x86_64, four vCPUs on an
**AMD EPYC 7763** processor. All cases ran in the same job with one JMH
thread, three independent forks, five 1s warmup and five 1s measurement
iterations per fork, and the JMH GC profiler.

Full latency uses Best 2 Mean: average each fork's measurement iterations,
drop the slowest fork mean independently for each case and implementation,
then average the two remaining means. Allocation uses the untrimmed JMH
B/op score. Preserve the original three-fork JMH mean and all raw data.
Best 2 Mean is not a confidence interval. Quick is diagnostic only.

One of 48 cases exceeded 15% slowest/fastest fork-mean dispersion:
10 KiB Head User, Jackson Tree (37.939, 44.283, 47.586 µs/op;
1.254× spread; original JMH mean 43.269 µs/op). Interpret small differences
in the context of shared-runner and JIT variation.
Compare only matching CPU, workload, versions and measurement protocol.
Follow [Performance](PERFORMANCE.md) for controlled reviews.

The scope is JSON String input, Jackson 2, singular Get with an existing
target. Find, other backends and input formats, full-scan navigation and
prebuilt-tree access are not covered by this baseline.

## Execute

Use the [Streaming Get Benchmark workflow](https://github.com/sjf4j-projects/sjf4j/actions/workflows/streaming-get-benchmark.yml)
with the `full` profile for comparable results, or run locally on JDK 25:

```shell
./gradlew :sjf4j-testbench:jmhJar
java -jar sjf4j-testbench/build/libs/*-jmh.jar \
  '^org\.sjf4j\.testbench\.path\.StreamingGetBenchmark\.' \
  -t 1 -f 3 -wi 5 -i 5 -w 1s -r 1s -prof gc -foe true \
  -rf json -rff streaming-get-results.json
```

## Detailed results

- [Full benchmark artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/49459955056/artifacts/16843996340)
  — raw JMH JSON (all 48 cases and independent forks), benchmark log,
  original all-fork report and runner metadata. The tables above use Best 2 Mean.
