# Streaming Get performance baseline

SJF4J Compiled Streaming Navigator versus **Jackson 2** for end-to-end
JSON Pointer Get from serialized JSON. This suite measures parser creation,
navigation, result materialization and parser close. Each call starts with
a JSON String.

The workload is
[`StreamingGetBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/path/StreamingGetBenchmark.java).
For cross-backend Get/Find comparisons, see
[Streaming Navigator Backends](streaming-navigator-backends.md).

## CPU baseline index

Each Full report preserves all 48 measurements, including individual fork
means. Compare runs with the same CPU, workload and measurement protocol.

| CPU | Version | Source | Full report | GitHub Actions |
| --- | --- | --- | --- | --- |
| Intel Xeon 6975P-C | v1.5.5-SNAPSHOT | [`71d65e0acb50`](https://github.com/sjf4j-projects/sjf4j/commit/71d65e0acb500105e796a9fd01a53e49c7a9dce0) | [2026-12-15](streaming-get/2026-12-15-v1.5.5-snapshot-49577150700.md) | [#49577150700](https://github.com/sjf4j-projects/sjf4j/actions/runs/49577150700) |
| AMD EPYC 7763 | v1.5.5-SNAPSHOT | [`9826d0eacce0`](https://github.com/sjf4j-projects/sjf4j/commit/9826d0eacce0e7252432edc2fb433bc0a151e74d) | [2026-12-15](streaming-get/2026-12-15-v1.5.5-snapshot-49459955056.md) | [#49459955056](https://github.com/sjf4j-projects/sjf4j/actions/runs/49459955056) |

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

| Component | Version | Role |
| --- | --- | --- |
| Jackson 2 Databind | `2.22.4` | JsonNode and ObjectReader baselines, Jackson 2 parser backend |
| JMH | `1.37` | Benchmark harness |

Versions are from the [benchmark source commit](https://github.com/sjf4j-projects/sjf4j/commit/71d65e0acb500105e796a9fd01a53e49c7a9dce0).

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
can stop after reading the selected value. Tree includes full-document
materialization and lookup. The fixtures have unique member names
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

**Full JMH · Intel Xeon 6975P-C · Temurin 25.0.5.1+2-LTS · Best 2 Mean.**
All 48 cases completed in [GitHub Actions run #49577150700](https://github.com/sjf4j-projects/sjf4j/actions/runs/49577150700).
The [Full report](streaming-get/2026-12-15-v1.5.5-snapshot-49577150700.md)
includes the three fork means, original JMH scores and allocation for each case.

#### Latency (µs/op, lower is better)

Each ratio divides Jackson latency by SJF4J Early latency using unrounded
scores. Above 1x means SJF4J is faster. Reader.at is the streaming comparison.

**10 KiB**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 24.374 | 0.620 | 0.565 | 43.140x | 1.098x |
| Head | User | 25.034 | 0.782 | 0.692 | 36.188x | 1.130x |
| Head | Nested Name | 26.178 | 2.589 | 2.508 | 10.438x | 1.032x |
| Head | Nested User | 26.337 | 2.823 | 2.675 | 9.844x | 1.055x |
| Tail | Name | 24.804 | 13.032 | 13.064 | 1.899x | 0.998x |
| Tail | User | 24.782 | 13.280 | 13.045 | 1.900x | 1.018x |
| Tail | Nested Name | 25.548 | 13.943 | 13.854 | 1.844x | 1.006x |
| Tail | Nested User | 25.902 | 14.183 | 14.092 | 1.838x | 1.006x |

**1 MiB (1024 KiB)**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 2,651.031 | 0.577 | 0.537 | 4,939.834x | 1.075x |
| Head | User | 2,566.335 | 0.781 | 0.657 | 3,905.442x | 1.188x |
| Head | Nested Name | 2,674.490 | 2.578 | 2.500 | 1,069.839x | 1.031x |
| Head | Nested User | 2,524.014 | 2.937 | 2.647 | 953.409x | 1.109x |
| Tail | Name | 2,506.591 | 1,599.099 | 1,567.460 | 1.599x | 1.020x |
| Tail | User | 2,514.199 | 1,599.675 | 1,553.781 | 1.618x | 1.030x |
| Tail | Nested Name | 2,568.417 | 1,586.166 | 1,577.817 | 1.628x | 1.005x |
| Tail | Nested User | 2,596.581 | 1,628.118 | 1,561.320 | 1.663x | 1.043x |

#### Allocation (B/op, lower is better)

Each ratio divides Jackson B/op by SJF4J Early B/op using the unrounded
JMH `gc.alloc.rate.norm` score across all forks. Above 1x means SJF4J
allocates fewer bytes per operation. Input construction is excluded.

**10 KiB**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 77,528 | 1,072 | 800 | 96.91x | 1.34x |
| Head | User | 78,088 | 1,512 | 1,048 | 74.51x | 1.44x |
| Head | Nested Name | 83,344 | 1,736 | 1,048 | 79.53x | 1.66x |
| Head | Nested User | 83,904 | 2,152 | 1,328 | 63.18x | 1.62x |
| Tail | Name | 77,528 | 1,072 | 768 | 100.94x | 1.40x |
| Tail | User | 78,088 | 1,512 | 1,048 | 74.51x | 1.44x |
| Tail | Nested Name | 83,344 | 1,760 | 1,048 | 79.52x | 1.68x |
| Tail | Nested User | 83,904 | 2,152 | 1,328 | 63.18x | 1.62x |

**1 MiB (1024 KiB)**

| Position | Query | Jackson Tree | Jackson Reader.at | SJF4J Early | Tree / Early | Reader / Early |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Head | Name | 7,704,060 | 1,136 | 832 | 9,259.64x | 1.37x |
| Head | User | 7,704,624 | 1,576 | 1,112 | 6,928.59x | 1.42x |
| Head | Nested Name | 7,710,580 | 1,824 | 1,112 | 6,933.86x | 1.64x |
| Head | Nested User | 7,711,144 | 2,195 | 1,392 | 5,539.54x | 1.58x |
| Tail | Name | 7,704,059 | 1,202 | 845 | 9,117.04x | 1.42x |
| Tail | User | 7,704,623 | 1,597 | 1,123 | 6,859.50x | 1.42x |
| Tail | Nested Name | 7,710,579 | 1,842 | 1,123 | 6,865.13x | 1.64x |
| Tail | Nested User | 7,711,145 | 2,251 | 1,403 | 5,495.94x | 1.60x |

#### Key findings

- **Reader.at / Early** ranges from 1.031x to 1.188x for Head. Tail is
  close to parity at 0.998x to 1.043x because both parsers scan the padding
  before reaching the target.
- **Tree / Early** ranges from 953x to 4,940x for 1 MiB Head and 1.60x to
  1.66x for 1 MiB Tail. Early can skip reading the large suffix for Head,
  while Tree always builds the entire document.
- **Reader.at / Early allocation** ranges from 1.34x to 1.68x across all
  16 comparisons. For 1 MiB Tail, Early allocates 845–1,403 B/op even
  though it scans the full padding array.

## Baseline policy

The Full run used a shared GitHub-hosted Ubuntu 24.04 x86_64 runner with
four vCPUs. All cases ran in one job with one JMH thread, three independent
forks, five 1 s warmup and five 1 s measurement iterations per fork, and
the JMH GC profiler.

Best 2 Mean averages the two fastest fork means for each implementation
and case independently. Allocation uses all three forks. Quick runs are
diagnostic only.

Three of 48 measurements exceeded a 1.15x slowest-to-fastest fork ratio,
all for 10 KiB Head. These were Reader.at and Early for Name, and Reader.at
for User. See [fork variation](streaming-get/2026-12-15-v1.5.5-snapshot-49577150700.md#fork-variation)
before interpreting small differences. Follow [Performance](PERFORMANCE.md)
for comparisons on matching hardware.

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
