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

The measured revision was a `1.5.5-SNAPSHOT` build; the result is labeled by its release series, `1.5.5`.

**Current result version:** `v1.5.5` (2026-12-24); previous results remain in the [release index](#release-index). Other declared benchmark dependencies:

| Backend | Benchmark dependency versions |
| --- | --- |
| Jackson2 | Jackson Databind `2.23.1`; Blackbird `2.23.1` |
| Jackson3 | Jackson Databind `3.3.0`; Blackbird `3.3.0` |
| Fastjson2 | `2.0.66` |
| Gson | `2.15.0` |
| JSON-P | Jakarta JSON-P API `2.1.3`; Eclipse Parsson `1.1.9` |
| SnakeYAML | `2.7` |
| Simple | SJF4J built-in backend; no external comparison library |

JMH is `1.37`. Versions above are from `sjf4j-testbench/build.gradle.kts` at the [current JVM snapshot commit](https://github.com/sjf4j-projects/sjf4j/commit/56a714be4f416e15e396615e65837f0cbc8fe89b).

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

### Results — v1.5.5 (2026-12-24)

**Full JMH on Temurin 25.0.5.1+2-LTS · 3 independent forks · Best 2 Mean · two seeds · 1/10/100KB.** All **1,008** cases completed in [GitHub Actions run #51634744759](https://github.com/sjf4j-projects/sjf4j/actions/runs/51634744759) at commit `56a714be4f41`. One thread; five 1s warmup and five 1s measurement iterations; Ubuntu 24.04 Linux x86_64.

**Runner CPUs:** Jackson2: Intel Xeon Platinum 8573C; Jackson3: Intel Xeon Platinum 8370C; Fastjson2: Intel Xeon Platinum 8573C; Gson: AMD EPYC 9V74; JSON-P: AMD EPYC 9V74; Simple: AMD EPYC 7763; SnakeYAML: AMD EPYC 7763. These are exploratory shared-hosted-runner measurements (metadata: baseline eligible: no). CPU, JDK and dependency differences prevent controlled cross-run comparisons; compare ratios within each backend run. The historical CPU index remains unchanged.

#### Workload models

- **Users:** ordinary JSON scalar values mapped to Java strings, numbers, booleans and nested objects/arrays.
- **Clients:** strongly typed values including UUID, Java time, decimals and enums, plus nested objects/arrays.
- **Map:** generic Maps rather than POJO binding. Native / Compiled compares equivalent operations within a backend (above 1× favors Compiled). JSON-P and Simple have no equivalent direct library binder.

#### 100KB POJO measurements

**Latency (µs/op, lower is better; Best 2 Mean).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 265.504 | 229.337 | 252.812 | 215.605 | 1.23× |
| Read / Users / POJO | Jackson3 | 262.399 | 231.856 | 294.084 | 226.442 | 1.16× |
| Read / Users / POJO | Fastjson2 | 87.755 | — | 125.503 | 81.850 | 1.07× |
| Read / Users / POJO | Gson | 321.881 | — | 325.600 | 298.074 | 1.08× |
| Read / Users / POJO | JSON-P | — | — | 389.685 | 369.598 | — |
| Read / Users / POJO | Simple | — | — | 542.454 | 471.063 | — |
| Read / Users / POJO | SnakeYAML | 6,847.868 | — | 4,609.293 | 4,526.765 | 1.51× |
| Write / Users / POJO | Jackson2 | 226.250 | 193.462 | 179.443 | 171.943 | 1.32× |
| Write / Users / POJO | Jackson3 | 216.938 | 195.335 | 223.729 | 197.444 | 1.10× |
| Write / Users / POJO | Fastjson2 | 77.519 | — | 102.210 | 73.553 | 1.05× |
| Write / Users / POJO | Gson | 315.277 | — | 249.778 | 224.320 | 1.41× |
| Write / Users / POJO | JSON-P | — | — | 234.063 | 188.371 | — |
| Write / Users / POJO | Simple | — | — | 673.221 | 624.771 | — |
| Write / Users / POJO | SnakeYAML | 9,236.564 | — | 4,107.403 | 4,117.900 | 2.24× |
| Read / Clients / POJO | Jackson2 | 852.733 | 809.764 | 299.543 | 253.877 | 3.36× |
| Read / Clients / POJO | Jackson3 | 976.186 | 958.675 | 354.512 | 284.858 | 3.43× |
| Read / Clients / POJO | Fastjson2 | 104.565 | — | 154.212 | 99.942 | 1.05× |
| Read / Clients / POJO | Gson | 871.129 | — | 395.948 | 365.793 | 2.38× |
| Read / Clients / POJO | JSON-P | — | — | 527.408 | 487.024 | — |
| Read / Clients / POJO | Simple | — | — | 586.409 | 548.766 | — |
| Read / Clients / POJO | SnakeYAML | 7,104.662 | — | 4,549.951 | 4,460.082 | 1.59× |
| Write / Clients / POJO | Jackson2 | 409.141 | 391.662 | 305.629 | 273.641 | 1.50× |
| Write / Clients / POJO | Jackson3 | 408.115 | 391.577 | 351.374 | 328.360 | 1.24× |
| Write / Clients / POJO | Fastjson2 | 72.142 | — | 111.989 | 71.247 | 1.01× |
| Write / Clients / POJO | Gson | 391.474 | — | 314.019 | 287.805 | 1.36× |
| Write / Clients / POJO | JSON-P | — | — | 301.222 | 258.797 | — |
| Write / Clients / POJO | Simple | — | — | 689.208 | 633.904 | — |
| Write / Clients / POJO | SnakeYAML | 9,072.383 | — | 4,893.681 | 4,831.031 | 1.88× |

**Allocation (B/op, lower is better).** Untrimmed JMH allocation scores averaged equally across both seeds; Native / Compiled is a B/op ratio, not a speedup.

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 330,794 | 327,850 | 327,810 | 327,778 | 1.01× |
| Read / Users / POJO | Jackson3 | 306,538 | 304,314 | 302,058 | 300,538 | 1.02× |
| Read / Users / POJO | Fastjson2 | 297,329 | — | 299,849 | 297,241 | 1.00× |
| Read / Users / POJO | Gson | 503,954 | — | 501,042 | 501,042 | 1.01× |
| Read / Users / POJO | JSON-P | — | — | 520,897 | 520,804 | — |
| Read / Users / POJO | Simple | — | — | 504,244 | 504,243 | — |
| Read / Users / POJO | SnakeYAML | 9,172,578 | — | 6,826,753 | 6,843,382 | 1.34× |
| Write / Users / POJO | Jackson2 | 199,054 | 196,110 | 112,061 | 112,061 | 1.78× |
| Write / Users / POJO | Jackson3 | 199,069 | 198,334 | 112,086 | 112,085 | 1.78× |
| Write / Users / POJO | Fastjson2 | 105,117 | — | 105,061 | 105,061 | 1.00× |
| Write / Users / POJO | Gson | 519,966 | — | 216,358 | 216,358 | 2.40× |
| Write / Users / POJO | JSON-P | — | — | 317,176 | 317,176 | — |
| Write / Users / POJO | Simple | — | — | 216,169 | 216,168 | — |
| Write / Users / POJO | SnakeYAML | 6,830,570 | — | 5,866,153 | 5,866,153 | 1.16× |
| Read / Clients / POJO | Jackson2 | 1,241,406 | 1,223,376 | 282,794 | 282,906 | 4.39× |
| Read / Clients / POJO | Jackson3 | 1,213,249 | 1,199,467 | 257,072 | 258,506 | 4.69× |
| Read / Clients / POJO | Fastjson2 | 255,213 | — | 256,333 | 256,445 | 1.00× |
| Read / Clients / POJO | Gson | 1,399,440 | — | 486,095 | 486,239 | 2.88× |
| Read / Clients / POJO | JSON-P | — | — | 589,534 | 591,052 | — |
| Read / Clients / POJO | Simple | — | — | 437,984 | 438,128 | — |
| Read / Clients / POJO | SnakeYAML | 9,312,045 | — | 6,298,560 | 6,304,197 | 1.48× |
| Write / Clients / POJO | Jackson2 | 333,146 | 315,123 | 211,482 | 211,482 | 1.58× |
| Write / Clients / POJO | Jackson3 | 333,160 | 317,008 | 211,506 | 211,506 | 1.58× |
| Write / Clients / POJO | Fastjson2 | 110,529 | — | 110,469 | 110,469 | 1.00× |
| Write / Clients / POJO | Gson | 694,975 | — | 352,870 | 352,870 | 1.97× |
| Write / Clients / POJO | JSON-P | — | — | 432,582 | 432,584 | — |
| Write / Clients / POJO | Simple | — | — | 352,681 | 352,680 | — |
| Write / Clients / POJO | SnakeYAML | 6,539,853 | — | 5,724,611 | 5,724,610 | 1.14× |

#### 100KB Map measurements

**Latency (µs/op, lower is better; Best 2 Mean).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 266.096 | 266.361 | 261.799 | 257.962 | 1.03× |
| Read / Users / Map | Jackson3 | 308.019 | 308.717 | 307.897 | 291.671 | 1.06× |
| Read / Users / Map | Fastjson2 | 148.324 | — | 149.430 | 150.038 | 0.99× |
| Read / Users / Map | Gson | 321.055 | — | 294.892 | 304.658 | 1.05× |
| Read / Users / Map | JSON-P | — | — | 388.177 | 389.182 | — |
| Read / Users / Map | Simple | — | — | 540.482 | 531.607 | — |
| Read / Users / Map | SnakeYAML | 6,636.779 | — | 4,581.371 | 4,632.059 | 1.43× |
| Write / Users / Map | Jackson2 | 230.708 | 230.638 | 204.935 | 208.565 | 1.11× |
| Write / Users / Map | Jackson3 | 290.231 | 286.883 | 250.106 | 250.312 | 1.16× |
| Write / Users / Map | Fastjson2 | 121.867 | — | 122.087 | 122.000 | 1.00× |
| Write / Users / Map | Gson | 314.720 | — | 227.528 | 227.137 | 1.39× |
| Write / Users / Map | JSON-P | — | — | 213.833 | 213.284 | — |
| Write / Users / Map | Simple | — | — | 651.500 | 651.065 | — |
| Write / Users / Map | SnakeYAML | 8,782.988 | — | 4,115.193 | 4,144.318 | 2.12× |
| Read / Clients / Map | Jackson2 | 275.037 | 273.702 | 268.565 | 264.357 | 1.04× |
| Read / Clients / Map | Jackson3 | 313.116 | 311.999 | 310.402 | 303.875 | 1.03× |
| Read / Clients / Map | Fastjson2 | 176.560 | — | 179.462 | 179.959 | 0.98× |
| Read / Clients / Map | Gson | 364.173 | — | 364.422 | 378.764 | 0.96× |
| Read / Clients / Map | JSON-P | — | — | 407.085 | 414.396 | — |
| Read / Clients / Map | Simple | — | — | 596.520 | 589.390 | — |
| Read / Clients / Map | SnakeYAML | 6,083.053 | — | 4,417.001 | 4,492.404 | 1.35× |
| Write / Clients / Map | Jackson2 | 228.801 | 228.628 | 198.348 | 201.334 | 1.14× |
| Write / Clients / Map | Jackson3 | 273.019 | 272.256 | 241.861 | 240.205 | 1.14× |
| Write / Clients / Map | Fastjson2 | 115.651 | — | 115.586 | 116.128 | 1.00× |
| Write / Clients / Map | Gson | 309.549 | — | 236.152 | 230.865 | 1.34× |
| Write / Clients / Map | JSON-P | — | — | 216.848 | 216.184 | — |
| Write / Clients / Map | Simple | — | — | 575.378 | 573.917 | — |
| Write / Clients / Map | SnakeYAML | 9,585.795 | — | 4,675.089 | 4,696.397 | 2.04× |

**Allocation (B/op, lower is better).**

| Operation / Model / Shape | Backend | Native | Blackbird | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 637,398 | 637,405 | 589,698 | 589,666 | 1.08× |
| Read / Users / Map | Jackson3 | 611,670 | 608,694 | 562,378 | 562,346 | 1.09× |
| Read / Users / Map | Fastjson2 | 557,157 | — | 567,408 | 568,048 | 0.98× |
| Read / Users / Map | Gson | 768,134 | — | 767,710 | 767,710 | 1.00× |
| Read / Users / Map | JSON-P | — | — | 802,947 | 802,947 | — |
| Read / Users / Map | Simple | — | — | 766,132 | 766,132 | — |
| Read / Users / Map | SnakeYAML | 9,353,777 | — | 7,061,524 | 7,107,839 | 1.32× |
| Write / Users / Map | Jackson2 | 196,111 | 196,110 | 112,061 | 112,061 | 1.75× |
| Write / Users / Map | Jackson3 | 196,127 | 196,126 | 112,086 | 112,086 | 1.75× |
| Write / Users / Map | Fastjson2 | 105,117 | — | 105,061 | 105,061 | 1.00× |
| Write / Users / Map | Gson | 511,510 | — | 216,358 | 216,358 | 2.36× |
| Write / Users / Map | JSON-P | — | — | 317,176 | 317,176 | — |
| Write / Users / Map | Simple | — | — | 218,377 | 218,377 | — |
| Write / Users / Map | SnakeYAML | 6,805,245 | — | 5,866,153 | 5,866,153 | 1.16× |
| Read / Clients / Map | Jackson2 | 512,286 | 512,293 | 479,906 | 479,874 | 1.07× |
| Read / Clients / Map | Jackson3 | 478,290 | 482,445 | 447,178 | 447,151 | 1.07× |
| Read / Clients / Map | Fastjson2 | 440,401 | — | 454,677 | 454,645 | 0.97× |
| Read / Clients / Map | Gson | 686,847 | — | 685,023 | 685,023 | 1.00× |
| Read / Clients / Map | JSON-P | — | — | 703,971 | 703,971 | — |
| Read / Clients / Map | Simple | — | — | 631,796 | 631,796 | — |
| Read / Clients / Map | SnakeYAML | 8,437,634 | — | 6,439,051 | 6,439,052 | 1.31× |
| Write / Clients / Map | Jackson2 | 209,232 | 209,233 | 120,425 | 120,425 | 1.74× |
| Write / Clients / Map | Jackson3 | 209,249 | 209,247 | 120,450 | 120,450 | 1.74× |
| Write / Clients / Map | Fastjson2 | 111,701 | — | 111,645 | 111,645 | 1.00× |
| Write / Clients / Map | Gson | 556,894 | — | 261,742 | 261,742 | 2.13× |
| Write / Clients / Map | JSON-P | — | — | 335,698 | 335,697 | — |
| Write / Clients / Map | Simple | — | — | 283,320 | 283,320 | — |
| Write / Clients / Map | SnakeYAML | 6,499,513 | — | 5,633,521 | 5,633,521 | 1.15× |

**[Complete 1/10/100KB report](binding/2026-12-24-v1.5.5-jvm.md)** · **[Combined JMH artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/51634744759/artifacts/17795330430)**. The raw artifact retains all seed-specific fork data.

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
| v1.5.5 (GitHub Actions; exploratory) | `56a714be4f41` | 25.0.5.1+2 | 3 | [Full 1/10/100KB report](binding/2026-12-24-v1.5.5-jvm.md) · [Actions run](https://github.com/sjf4j-projects/sjf4j/actions/runs/51634744759) |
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
