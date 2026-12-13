# Binding JVM performance baseline

SJF4J Binding performance versus direct library binding (**Native**) and, for
Jackson2/3, **Blackbird**. The suite measures independent JSON/YAML
`byte[]` Read and Write operations on Fabien Users/Clients POJO and Map workloads;
fixture creation and backend setup are excluded. The primary workloads are
[`FabienReadBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienReadBenchmark.java)
and [`FabienWriteBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienWriteBenchmark.java).
GraalVM AOT results are documented separately in [Binding Native Image](binding-native-benchmark.md).

## Optional dynamic-member diagnostic

The standard Fabien suite retains its original workload and null policy.
For changes to logical-null omission, run the independent
`OptionalWriteBenchmark` against Runtime and Compiled with a dynamic
`Map<String,Object>` and `includeNulls=false`. Its plain and Optional
fixtures have identical logical output; setup checks Runtime/Compiled parity.

```shell
./gradlew :sjf4j-testbench:jmhJar
java -jar sjf4j-testbench/build/libs/*-jmh.jar \
  '.*OptionalWriteBenchmark.write' -prof gc
```

Use JDK 25 and the same CPU for comparisons. The plain fixture can assess
the added check on ordinary values; the Optional fixture measures the
corrected semantics, not a speedup against an implementation emitting
incorrect output. This diagnostic does not replace the Full baseline.

## CPU baseline index

Latest accepted Full report per backend and exact CPU (JVM). Follow [Performance](PERFORMANCE.md) when comparing or updating these rolling diagnostic baselines. A dash means no accepted Full result for that combination.

| Backend | Intel Xeon 6975P-C | AMD EPYC 7763 | AMD EPYC 9V45 | AMD EPYC 9V74 |
| --- | --- | --- | --- | --- |
| Jackson2 | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) | — | [2026-11-13](binding/2026-11-13-v1.5.1-snapshot-jvm.md) | — |
| Jackson3 | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) | — | [2026-11-13](binding/2026-11-13-v1.5.1-snapshot-jvm.md) | — |
| Fastjson2 | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) | — | [2026-11-13](binding/2026-11-13-v1.5.1-snapshot-jvm.md) | — |
| Gson | — | — | — | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) |
| JSON-P | — | — | [2026-11-13](binding/2026-11-13-v1.5.1-snapshot-jvm.md) | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) |
| Simple | — | — | — | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) |
| SnakeYAML | [2026-11-17](binding/2026-11-17-v1.5.2-snapshot-jvm.md) | [2026-11-13](binding/2026-11-13-v1.5.1-snapshot-jvm.md) | — | — |

The historical report records the CPU, source revision and profile; use only the matching backend rows. Targeted Jackson2 A/B results are recorded in [known performance characteristics](PERFORMANCE.md#known-performance-characteristics), not as Full replacements.

The CPU index retains accepted historical entries; the latest published exploratory Full results are shown below.

## Comparison dependency versions

**Current result version:** `v1.5.5-SNAPSHOT` (2026-12-13); previous results remain in the [release index](#release-index). Other declared benchmark dependencies:

| Backend | Benchmark dependency versions |
| --- | --- |
| Jackson2 | Jackson Databind `2.22.4`; Blackbird `2.22.4` |
| Jackson3 | Jackson Databind `3.1.8`; Blackbird `3.1.8` |
| Fastjson2 | `2.0.66` |
| Gson | `2.13.1` |
| JSON-P | Jakarta JSON-P API `2.1.3`; Eclipse Parsson `1.1.8` |
| SnakeYAML | `2.5` |
| Simple | SJF4J built-in backend; no external comparison library |

JMH is `1.37`. Versions above are from `sjf4j-testbench/build.gradle.kts` at the [current JVM snapshot commit](https://github.com/sjf4j-projects/sjf4j/commit/82cdf162e79a9e9df3ce3a91a772e72c4730ceac).

## Code examples

Representative **Users POJO** Read and Write calls for each backend (imports
and fixture setup omitted). `input` is a prebuilt JSON `byte[]`; `value` is
a prebuilt `Users` object. **Read and Write are separate measured operations**,
not a timed roundtrip. All mappers, binders and compiled instances are
initialized outside timed methods.

**Jackson Native**

```java
Users parsed = JACKSON2.readValue(input, Users.class);
byte[] encoded = JACKSON2.writeValueAsBytes(value);
```

**Jackson Blackbird**

```java
Users parsed = JACKSON2_BLACKBIRD.readValue(input, Users.class);
byte[] encoded = JACKSON2_BLACKBIRD.writeValueAsBytes(value);
```

**Fastjson2 Native**

```java
Users parsed = JSON.parseObject(input, Users.class);
byte[] encoded = JSON.toJSONBytes(value, JSONWriter.Feature.WriteNulls);
```

**Gson Native**

```java
Users parsed = GSON.fromJson(
        new InputStreamReader(new ByteArrayInputStream(input), StandardCharsets.UTF_8),
        Users.class);
byte[] encoded = GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
```

**SJF4J Runtime**

```java
Jackson2Binder binder = new Jackson2Binder();
Users parsed = binder.readNode(input, Users.class);
byte[] encoded = binder.writeNodeAsBytes(value);
```

**SJF4J Compiled**

```java
@CompiledBinder(backend = Backend.JACKSON2)
interface Jackson2Binding {
    @Read Users readUsers(byte[] input);
    @Write byte[] writeUsers(Users value);
}

Jackson2Binding binder = CompiledInstances.create(Jackson2Binding.class);
Users parsed = binder.readUsers(input);
byte[] encoded = binder.writeUsers(value);
```

The snippets show the POJO shape; the benchmark also includes Clients and
Map workloads, plus JSON-P, Simple and SnakeYAML backends. See
[`FabienBindings`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienBindings.java)
and [`FabienNative`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienNative.java)
for the exact backend configurations, especially the preconfigured Gson
adapters used by the benchmark.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-13)

**Full JMH on Temurin 25.0.5.1+2-LTS · 3 independent forks · Best 2 Mean · two seeds · 1/10/100KB.** All **1,008** cases completed in [GitHub Actions run #49089864504](https://github.com/sjf4j-projects/sjf4j/actions/runs/49089864504) at commit `82cdf162e79a`. One thread; five 1s warmup and five 1s measurement iterations; Ubuntu 24.04 Linux x86_64.

**Runner CPUs:** Jackson2: Intel Xeon 6975P-C; Jackson3: AMD EPYC 7763; Fastjson2: AMD EPYC 9V74; Gson: AMD EPYC 7763; JSON-P: AMD EPYC 9V74; Simple: AMD EPYC 7763; SnakeYAML: AMD EPYC 7763. These are exploratory shared-hosted-runner measurements (metadata: baseline eligible: no). CPU, JDK and dependency differences prevent controlled cross-run comparisons; compare ratios within each backend run. The historical CPU index remains unchanged.

#### Workload models

- **Users:** ordinary JSON scalar values mapped to Java strings, numbers, booleans and nested objects/arrays.
- **Clients:** strongly typed values including UUID, Java time, decimals and enums, plus nested objects/arrays.
- **Map:** generic Maps rather than POJO binding. Native / Compiled compares equivalent operations within a backend (above 1× favors Compiled). JSON-P and Simple have no equivalent direct library binder.

#### 100KB POJO measurements

**Latency (µs/op, lower is better; Best 2 Mean).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 204.161 | 174.543 | 190.540 | 165.235 | 1.24× |
| Read / Users / POJO | Jackson3 | 296.565 | 280.553 | 284.080 | 234.818 | 1.26× |
| Read / Users / POJO | Fastjson2 | 83.339 | — | 123.281 | 78.106 | 1.07× |
| Read / Users / POJO | Gson | 403.225 | — | 408.800 | 348.535 | 1.16× |
| Read / Users / POJO | JSON-P | — | — | 386.925 | 345.335 | — |
| Read / Users / POJO | Simple | — | — | 516.042 | 451.966 | — |
| Read / Users / POJO | SnakeYAML | 6,973.611 | — | 4,635.608 | 4,452.510 | 1.57× |
| Write / Users / POJO | Jackson2 | 183.327 | 156.827 | 145.379 | 143.178 | 1.28× |
| Write / Users / POJO | Jackson3 | 264.726 | 260.440 | 223.473 | 227.710 | 1.16× |
| Write / Users / POJO | Fastjson2 | 73.097 | — | 107.253 | 69.586 | 1.05× |
| Write / Users / POJO | Gson | 538.900 | — | 297.600 | 255.733 | 2.11× |
| Write / Users / POJO | JSON-P | — | — | 233.236 | 189.107 | — |
| Write / Users / POJO | Simple | — | — | 673.792 | 627.648 | — |
| Write / Users / POJO | SnakeYAML | 9,281.368 | — | 4,104.105 | 4,052.633 | 2.29× |
| Read / Clients / POJO | Jackson2 | 606.803 | 586.936 | 224.475 | 192.805 | 3.15× |
| Read / Clients / POJO | Jackson3 | 1,000.083 | 988.529 | 347.377 | 281.162 | 3.56× |
| Read / Clients / POJO | Fastjson2 | 95.168 | — | 136.307 | 90.955 | 1.05× |
| Read / Clients / POJO | Gson | 1,090.215 | — | 508.443 | 441.045 | 2.47× |
| Read / Clients / POJO | JSON-P | — | — | 527.554 | 476.044 | — |
| Read / Clients / POJO | Simple | — | — | 557.196 | 553.586 | — |
| Read / Clients / POJO | SnakeYAML | 7,387.190 | — | 4,518.061 | 4,414.324 | 1.67× |
| Write / Clients / POJO | Jackson2 | 337.511 | 319.741 | 254.017 | 233.973 | 1.44× |
| Write / Clients / POJO | Jackson3 | 457.580 | 456.104 | 394.155 | 356.378 | 1.28× |
| Write / Clients / POJO | Fastjson2 | 66.928 | — | 106.173 | 67.502 | 0.99× |
| Write / Clients / POJO | Gson | 623.492 | — | 411.528 | 367.743 | 1.70× |
| Write / Clients / POJO | JSON-P | — | — | 300.369 | 258.382 | — |
| Write / Clients / POJO | Simple | — | — | 686.155 | 639.130 | — |
| Write / Clients / POJO | SnakeYAML | 9,059.036 | — | 4,906.224 | 4,741.939 | 1.91× |

**Allocation (B/op, lower is better).** Untrimmed JMH allocation scores averaged equally across both seeds; Native / Compiled is a B/op ratio, not a speedup.

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 330,793 | 330,057 | 327,809 | 327,777 | 1.01× |
| Read / Users / POJO | Jackson3 | 302,082 | 299,874 | 302,058 | 299,060 | 1.01× |
| Read / Users / POJO | Fastjson2 | 297,329 | — | 299,849 | 297,241 | 1.00× |
| Read / Users / POJO | Gson | 503,939 | — | 501,019 | 501,018 | 1.01× |
| Read / Users / POJO | JSON-P | — | — | 520,599 | 520,782 | — |
| Read / Users / POJO | Simple | — | — | 504,236 | 504,235 | — |
| Read / Users / POJO | SnakeYAML | 9,082,150 | — | 6,825,213 | 6,784,732 | 1.34× |
| Write / Users / POJO | Jackson2 | 199,054 | 198,318 | 112,061 | 112,061 | 1.78× |
| Write / Users / POJO | Jackson3 | 199,072 | 198,334 | 112,086 | 112,086 | 1.78× |
| Write / Users / POJO | Fastjson2 | 105,117 | — | 105,061 | 105,060 | 1.00× |
| Write / Users / POJO | Gson | 522,168 | — | 216,358 | 216,358 | 2.41× |
| Write / Users / POJO | JSON-P | — | — | 317,177 | 317,177 | — |
| Write / Users / POJO | Simple | — | — | 216,169 | 216,168 | — |
| Write / Users / POJO | SnakeYAML | 6,824,614 | — | 5,866,153 | 5,866,153 | 1.16× |
| Read / Clients / POJO | Jackson2 | 1,241,410 | 1,225,251 | 282,794 | 282,905 | 4.39× |
| Read / Clients / POJO | Jackson3 | 1,213,206 | 1,198,229 | 262,144 | 258,397 | 4.70× |
| Read / Clients / POJO | Fastjson2 | 255,213 | — | 256,333 | 256,445 | 1.00× |
| Read / Clients / POJO | Gson | 1,399,435 | — | 486,072 | 486,215 | 2.88× |
| Read / Clients / POJO | JSON-P | — | — | 589,882 | 591,384 | — |
| Read / Clients / POJO | Simple | — | — | 437,976 | 438,120 | — |
| Read / Clients / POJO | SnakeYAML | 9,316,559 | — | 6,298,560 | 6,298,703 | 1.48× |
| Write / Clients / POJO | Jackson2 | 333,146 | 316,993 | 211,482 | 211,482 | 1.58× |
| Write / Clients / POJO | Jackson3 | 333,160 | 317,010 | 211,507 | 211,507 | 1.58× |
| Write / Clients / POJO | Fastjson2 | 110,524 | — | 110,469 | 110,468 | 1.00× |
| Write / Clients / POJO | Gson | 716,744 | — | 352,871 | 352,871 | 2.03× |
| Write / Clients / POJO | JSON-P | — | — | 432,584 | 432,584 | — |
| Write / Clients / POJO | Simple | — | — | 352,681 | 352,681 | — |
| Write / Clients / POJO | SnakeYAML | 6,539,891 | — | 5,724,611 | 5,724,609 | 1.14× |

#### 100KB Map measurements

**Latency (µs/op, lower is better; Best 2 Mean).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 202.172 | 200.866 | 201.696 | 197.045 | 1.03× |
| Read / Users / Map | Jackson3 | 299.346 | 290.631 | 286.597 | 283.572 | 1.06× |
| Read / Users / Map | Fastjson2 | 133.758 | — | 135.287 | 134.846 | 0.99× |
| Read / Users / Map | Gson | 413.600 | — | 373.545 | 371.842 | 1.11× |
| Read / Users / Map | JSON-P | — | — | 388.703 | 381.813 | — |
| Read / Users / Map | Simple | — | — | 517.314 | 505.840 | — |
| Read / Users / Map | SnakeYAML | 6,907.415 | — | 4,568.395 | 4,562.825 | 1.51× |
| Write / Users / Map | Jackson2 | 180.147 | 183.471 | 166.409 | 168.113 | 1.07× |
| Write / Users / Map | Jackson3 | 288.537 | 288.172 | 243.157 | 242.823 | 1.19× |
| Write / Users / Map | Fastjson2 | 128.170 | — | 130.442 | 130.502 | 0.98× |
| Write / Users / Map | Gson | 526.510 | — | 281.275 | 274.602 | 1.92× |
| Write / Users / Map | JSON-P | — | — | 214.565 | 214.355 | — |
| Write / Users / Map | Simple | — | — | 652.233 | 651.092 | — |
| Write / Users / Map | SnakeYAML | 9,184.548 | — | 4,169.061 | 4,221.696 | 2.18× |
| Read / Clients / Map | Jackson2 | 207.175 | 207.552 | 206.085 | 200.343 | 1.03× |
| Read / Clients / Map | Jackson3 | 295.790 | 295.683 | 294.209 | 286.357 | 1.03× |
| Read / Clients / Map | Fastjson2 | 153.689 | — | 158.206 | 157.595 | 0.98× |
| Read / Clients / Map | Gson | 526.376 | — | 478.882 | 484.671 | 1.09× |
| Read / Clients / Map | JSON-P | — | — | 404.419 | 410.329 | — |
| Read / Clients / Map | Simple | — | — | 554.947 | 559.527 | — |
| Read / Clients / Map | SnakeYAML | 6,433.152 | — | 4,434.858 | 4,406.470 | 1.46× |
| Write / Clients / Map | Jackson2 | 174.723 | 175.566 | 163.257 | 162.438 | 1.08× |
| Write / Clients / Map | Jackson3 | 262.633 | 262.971 | 239.969 | 237.092 | 1.11× |
| Write / Clients / Map | Fastjson2 | 116.970 | — | 118.410 | 118.333 | 0.99× |
| Write / Clients / Map | Gson | 502.100 | — | 282.175 | 280.922 | 1.79× |
| Write / Clients / Map | JSON-P | — | — | 216.127 | 215.509 | — |
| Write / Clients / Map | Simple | — | — | 574.464 | 574.645 | — |
| Write / Clients / Map | SnakeYAML | 9,683.269 | — | 4,691.670 | 4,733.595 | 2.05× |

**Allocation (B/op, lower is better).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 637,397 | 637,397 | 589,697 | 589,665 | 1.08× |
| Read / Users / Map | Jackson3 | 613,134 | 611,646 | 562,378 | 562,346 | 1.09× |
| Read / Users / Map | Fastjson2 | 557,157 | — | 570,965 | 569,834 | 0.98× |
| Read / Users / Map | Gson | 742,499 | — | 767,687 | 767,663 | 0.97× |
| Read / Users / Map | JSON-P | — | — | 802,947 | 802,947 | — |
| Read / Users / Map | Simple | — | — | 766,124 | 766,124 | — |
| Read / Users / Map | SnakeYAML | 9,353,643 | — | 7,030,900 | 7,049,380 | 1.33× |
| Write / Users / Map | Jackson2 | 196,111 | 196,111 | 112,061 | 112,061 | 1.75× |
| Write / Users / Map | Jackson3 | 196,127 | 196,126 | 112,086 | 112,086 | 1.75× |
| Write / Users / Map | Fastjson2 | 105,117 | — | 105,061 | 105,061 | 1.00× |
| Write / Users / Map | Gson | 513,704 | — | 216,358 | 216,358 | 2.37× |
| Write / Users / Map | JSON-P | — | — | 317,176 | 317,176 | — |
| Write / Users / Map | Simple | — | — | 218,377 | 218,377 | — |
| Write / Users / Map | SnakeYAML | 6,805,913 | — | 5,866,154 | 5,866,154 | 1.16× |
| Read / Clients / Map | Jackson2 | 512,285 | 512,292 | 479,905 | 479,873 | 1.07× |
| Read / Clients / Map | Jackson3 | 480,463 | 482,645 | 447,178 | 447,167 | 1.07× |
| Read / Clients / Map | Fastjson2 | 440,401 | — | 454,677 | 455,269 | 0.97× |
| Read / Clients / Map | Gson | 676,136 | — | 684,999 | 684,975 | 0.99× |
| Read / Clients / Map | JSON-P | — | — | 703,971 | 703,972 | — |
| Read / Clients / Map | Simple | — | — | 631,788 | 631,788 | — |
| Read / Clients / Map | SnakeYAML | 8,426,682 | — | 6,439,051 | 6,439,051 | 1.31× |
| Write / Clients / Map | Jackson2 | 209,232 | 209,233 | 120,425 | 120,425 | 1.74× |
| Write / Clients / Map | Jackson3 | 209,248 | 209,248 | 120,450 | 120,450 | 1.74× |
| Write / Clients / Map | Fastjson2 | 111,701 | — | 111,645 | 111,645 | 1.00× |
| Write / Clients / Map | Gson | 578,648 | — | 261,742 | 261,742 | 2.21× |
| Write / Clients / Map | JSON-P | — | — | 335,697 | 335,697 | — |
| Write / Clients / Map | Simple | — | — | 280,708 | 280,708 | — |
| Write / Clients / Map | SnakeYAML | 6,499,601 | — | 5,633,522 | 5,633,522 | 1.15× |

**[Complete 1/10/100KB report](binding/2026-12-13-v1.5.5-snapshot-jvm.md)** · **[Combined JMH artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/49089864504/artifacts/16670376911)**. The full report includes the eight seed-specific cases with more than 15% fork-mean dispersion.

## Baseline policy

- **Java 25** is the primary JVM baseline: Temurin JDK 25. Record the exact vendor and patch build.
- Three execution profiles: **Smoke** verifies correctness at the largest payload
  (100KB, both seeds); **Quick** diagnoses performance; **Full** establishes release
  baselines. Quick and Full execute the **same** case matrix, differing only in
  JMH fork, warmup and measurement parameters. Smoke is never a baseline.
- **Suite version: 3**: JVM Quick/Full now default to two seeds (`12345,324`).
  Earlier suite 3 runs defaulted to one seed; the current JVM baseline
  uses two seeds. Workload, generator,
  target semantics, or measured boundary changes require another version bump.
  Never compare different seed aggregation or suite versions as a controlled A/B test.
- Compare measurements on the same hardware, OS, JDK build, inputs, and settings.
- Read measures parsing from UTF-8 `byte[]` and construction of a new POJO/Map.
  Write measures serialization into a **new byte[]**; value generation, provider
  selection and correctness checks happen outside the timed path.
- Native bindings use their libraries directly, without calling SJF4J during
  measurement. Jackson 2 and 3 have **native** and **blackbird** variants,
  both configured to preserve the expected date/time semantics. Gson native
  has explicit LocalDate / OffsetDateTime adapters. Gson native performs
  UTF-8 decoding/encoding because its API is character-oriented.
- JSON-P's native result is a JsonValue tree, **not** an equivalent Java POJO/Map
  binder; Simple has no external native library. Neither gets a misleading
  native score in this matrix. SnakeYAML native covers **POJO and Map**: POJO uses a native
  SnakeYAML Constructor/Representer configured for UUID and Java-time fields
  without invoking any SJF4J mapping code in the timed operation.
- YAML and JSON use different textual input: compare within a given backend
  and workload, not as a claim that the formats have equal complexity.
- Incompatible backend/implementation combinations intentionally fail early.
  The runner invokes disjoint valid groups instead of producing fake scores.

## Execute

```bash
./scripts/benchmark-binding.sh             # Print usage (no benchmark run)
./scripts/benchmark-binding.sh smoke       # Fast correctness check at 100KB
./scripts/benchmark-binding.sh quick       # Diagnostic performance
./scripts/benchmark-binding.sh full        # Complete baseline measurement
```

Both benchmark classes have a `main(String[] args)` entry point for IDEA.
Edit their local default JMH arguments to choose a backend, implementation,
model, shape or seed. The default selects Jackson 2 (all four modes). Supplied
command-line arguments override these defaults.

**Quick and Full use identical cases:** all 7 backends; Runtime / Compiled
for every backend; Native for Jackson2, Jackson3, Fastjson2, Gson and SnakeYAML; Blackbird for Jackson2 and Jackson3; Users / Clients; POJO / Map;
1/10/100KB; seeds 12345 and 324 by default (**1,008 cases**). Set
`BINDING_SEEDS=12345` for an optional 504-case single-seed run.
Smoke still checks **both** seeds at 100KB and remains 336 cases.

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 (in-process) | 1 | 3 |
| Warmup | 0 | 2 × 0.2s | 5 × 1s |
| Measurement | 1 × 0.05s | 2 × 0.2s | 5 × 1s |
| Data size | 100KB | 1/10/100KB | 1/10/100KB |
| Seeds | 12345/324 | 12345/324 | 12345/324 |
| Backend / implementation / model / shape | Same | Same | Same |
| GC profiler | No | Yes | Yes |

Quick and Full emit **one JMH JSON per backend**, not per implementation, and a companion
`.meta.md` file under `build/performance/binding/` (the optional second argument
changes the directory). The `params.implementation` field distinguishes runtime,
compiled, native and (Jackson only) blackbird inside each backend's JSON.
The seven files end in `-jackson2.json`, `-jackson3.json`, `-fastjson2.json`,
`-gson.json`, `-jsonp.json`, `-simple.json`, and `-snake.json`.
This avoids unsupported combinations while retaining raw fork measurements
and `-prof gc` allocation data.
The runner also checks the expected count of benchmark entries in each JSON file,
exiting with an error if JMH reported only a subset of the requested cases.
Smoke is a **correctness check only**: it intentionally omits warmup and forks,
so ignore its recorded throughput and timing scores. Smoke creates **no persistent
JMH JSON or metadata files**: temporary JMH result data used for completeness
checking is deleted after each backend (and cleaned up on failure). Run Smoke first to catch
large-payload failures before investing time in Quick or Full.
A completed Smoke run ends with a per-backend `PASS actual/expected` summary and
`TOTAL: 336/336 PASSED` followed by `ALL PASSED`. A failure instead prints
the failed backend, marks later backends `NOT RUN`, and exits nonzero.

Full is intentionally expensive; execute on an otherwise idle benchmark host.
On macOS the script invokes `caffeinate -i` around each backend to inhibit idle
sleep, but **closing a MacBook lid can still suspend the benchmark**. Keep the
lid open, use AC power, and discard results from a run interrupted by sleep.
After a successful Full run there should be **7 per-backend JSON files plus 1
`.meta.md`**, for **1,008** JMH benchmark entries (including Read and Write) by default.
An optional single-seed Full (`BINDING_SEEDS=12345`) produces **504** entries.

## GitHub Actions Full (exploratory)

The manual **Binding Benchmark (JDK 25)** workflow reuses this script.
Select a branch and the sole `profile` input (`smoke`, `quick`, `full`;
default `smoke`). All seven backend jobs run in parallel.

- The JMH jar is compiled once, then each of the seven backends runs in a
  separate Ubuntu 24.04 job under JDK 25. Each backend job has a 330-minute
  timeout, below GitHub's 6-hour per-job limit.
- Quick/Full jobs upload backend-specific artifacts with **raw JMH JSON** (including
  independent forks and GC allocation metrics), environment metadata, hardware
  information, and a console log. Representative 100KB Users/POJO scores are
  displayed in the Actions job summary for Full. A final job also creates a **combined
  artifact** containing all backend folders, so the entire Full run can be
  downloaded in one archive. Smoke retains hardware and console diagnostics only.
- **Shared GitHub-hosted runner timings are diagnostic, not release baselines.**
  Hardware and scheduling vary between jobs and runs. The metadata explicitly
  records `Baseline eligible: no`, even though the workload and JMH parameters
  are identical to local Full. Do not compare absolute results across backend
  jobs as if they used the same machine.
- The workflow is **manual-only**; it does not run on pushes or pull requests.

To run a single backend locally on JDK 25, for example:

```bash
BINDING_BACKEND=jackson2 ./scripts/benchmark-binding.sh full
```

## Maintaining history in the repository

1. Run **Full** on a clean release commit using the designated JDK 25 host.
   Ensure all expected groups completed and setup verification succeeded.
2. Copy the raw JMH JSON files and the corresponding `.meta.md` to
   `docs/performance/baselines/binding/<release>/` and commit them.
3. Update the release index and the matching CPU/backend entries above with
   the accepted report. Preserve other CPU entries and record the Git SHA,
   suite version, full JDK build and links to results.
4. Compare against the latest accepted same-CPU/backend result first.
   Inspect matching method + params (including `implementation`), independent
   forks, controls and allocation. Use focused same-host A/B for unresolved
   material signals, as described in [Performance](PERFORMANCE.md).
5. Ask AI to read **all** JMH JSON files and the metadata for both commits,
   then summarize speed and memory regressions. No external service is needed.

## Release index

| Release | Commit | JDK | Suite | Results |
| --- | --- | --- | --- | --- |
| v1.5.5-SNAPSHOT (GitHub Actions; exploratory) | `82cdf162e79a` | 25.0.5.1+2 | 3 | [Full 1/10/100KB report](binding/2026-12-13-v1.5.5-snapshot-jvm.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/49089864504) |
| v1.5.2-SNAPSHOT (GitHub Actions; exploratory) | `555137cf7a98` | 25.0.5 | 3 | [Full 1/10/100KB report](binding/2026-11-17-v1.5.2-snapshot-jvm.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/44011622909) |
| v1.5.1-SNAPSHOT (GitHub Actions; exploratory) | `13e34997b895` | 25.0.5 | 3 | [Full 1/10/100KB report](binding/2026-11-13-v1.5.1-snapshot-jvm.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/43359529434) |

A controlled, same-hardware release baseline is still pending. The JVM results above
use shared GitHub-hosted runners and are exploratory. The prior v1.5.1-SNAPSHOT snapshot and its original result links remain available in the release index. See [Binding Native Image](binding-native-benchmark.md)
for the separate GraalVM AOT benchmark.

## Reporting and ranking results

**Full uses 3 independent JMH forks. The default comparison metric is Best 2 Mean,
computed independently for every implementation and every exact benchmark case.**
For AverageTime (`us/op`, lower is better):

1. For a fixed backend, Read/Write, Users/Clients, POJO/Map, size, **seed**, and
   **implementation**, take the arithmetic mean of its 5 measurement iterations
   **within each fork** (`primaryMetric.rawData`: 3 arrays of 5 values).
2. Drop the **single slowest fork** (the **highest** fork mean). Average the
   remaining two fork means: `best2(seed, implementation, case)`.
3. For current **suite 3** default results (`BINDING_SEEDS=12345,324`),
   average the two seed-specific `best2` scores with **equal weight**.
   For earlier single-seed suite 3 runs (or `BINDING_SEEDS=12345`),
   report `best2` for seed `12345`. Retain individual-seed results for drilldown.

**Do not share the excluded fork across implementations or cases.** Native,
Blackbird, Runtime and Compiled each select their own best two forks, as does
each backend, operation, model, shape, payload size and seed. Present the four
implementations **in this fixed order: Native → Blackbird → Runtime → Compiled**
at every reporting level; omit an unsupported implementation rather than
reporting an invented score. Highlight the lowest time in each comparable row.

For metrics where **higher is better** (e.g. throughput), keep the two
**highest** fork means instead. For GC/allocation metrics, report `B/op` with
an explicit aggregation label; if applying Best 2 to that metric, rank the
forks **independently using that metric's own values**, not the time-selected
forks. Preserve all raw forks and the untrimmed JMH `primaryMetric.score`.

**Meaning and caveat:** Best 2 Mean describes the faster observed JVM
execution state; it is deliberately biased toward lower latency. It is
**not** the expected latency of a random fresh JVM fork, and it is not a JMH
confidence interval. When fork means diverge materially (e.g. the slowest
exceeds the fastest by >15%), show the three fork means and original 3-fork
JMH score alongside Best 2, rather than hiding an unstable JIT outcome.
Do not attach JMH's `scoreError` (computed for all 3 forks) to Best 2.

GitHub Actions' per-backend job summary applies Best 2 to its representative
100KB Users/POJO/seed 12345 cases and separately shows the original JMH mean.
The raw per-backend JSON remains unmodified and is the source for all detailed
reports. Existing pre-change Full artifacts used 5 × 0.4s warmup and measurement;
new Full runs use **5 × 1s** each, about **2.5×** as much timed JMH work.
Do not treat across-duration comparisons as controlled A/B tests without
repeating them using identical JMH settings.

## Interpreting changes

For JMH AverageTime, lower is better:
`deltaPercent = 100 * (candidateBest2 / baselineBest2 - 1)`.
For a controlled comparison, use the same fork-selection rule and JMH timing
on baseline and candidate; inspect the original all-fork data as a stability check.

- Under 3%: often noise; continue tracking.
- 3–5%: inspect variability.
- 5–10%: repeat and investigate.
- Above 10%: high-priority investigation.

Thresholds are triage rules, **not proof of regression**. Analyze independent
JMH forks, not iterations within a fork as independent observations.
Track `gc.alloc.rate.norm` (B/op) as well as time.

A separate **Validation** suite and baseline will follow after Binding stabilizes.
