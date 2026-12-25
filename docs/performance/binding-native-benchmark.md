# Binding Native Image performance baseline

SJF4J Binding versus direct library binding (**Native**) in a GraalVM
**Native Image AOT executable**, not on the GraalVM JVM. It runs the same
[`FabienReadBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienReadBenchmark.java)
and [`FabienWriteBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienWriteBenchmark.java)
Read/Write workloads as [Binding JVM](binding-benchmark.md), but without Blackbird.
JVM and AOT timings are reported separately and are not controlled cross-environment comparisons.

## CPU baseline index

Latest accepted Full report per backend and exact CPU (Native Image). Follow [Performance](PERFORMANCE.md); JVM baselines are separate.

| Backend | AMD EPYC 7763 |
| --- | --- |
| Jackson2 | [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) |
| Jackson3 | [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) |
| Fastjson2 | [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) |
| Gson | [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) |

The [parallel confirmation](binding/2026-11-11-v1.5.1-snapshot-native-43045839302.md) used EPYC 7763 and EPYC 9V45, but the retained report does not identify each backend's CPU. Do not use it as a CPU-specific baseline without verifying the original metadata. Add independent entries for new CPU models after reviewing valid Full results.

The CPU index retains accepted historical entries; the latest published exploratory Full results are shown below.

## Comparison dependency versions

The measured revision was a `1.5.5-SNAPSHOT` build; the result is labeled by its release series, `1.5.5`.

**Current result version:** `v1.5.5` (2026-12-24). Native Image benchmark dependencies:

| Backend | Benchmark dependency versions |
| --- | --- |
| Jackson2 | Jackson Databind `2.23.1` |
| Jackson3 | Jackson Databind `3.3.0` |
| Fastjson2 | `2.0.66` |
| Gson | `2.15.0` |

JMH is `1.37`. Versions above come from `sjf4j-testbench/build.gradle.kts` at
the [current benchmark commit](https://github.com/sjf4j-projects/sjf4j/commit/56a714be4f416e15e396615e65837f0cbc8fe89b).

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
Map workloads. See
[`FabienBindings`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienBindings.java)
and [`FabienNative`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/binding/fabien/FabienNative.java)
for the exact backend configurations, especially the preconfigured Gson
adapters used by the benchmark.

## GraalVM Community 25.5.5.0.3

### Results — v1.5.5 (2026-12-24)

**Native Image Full:** [run #51634783188](https://github.com/sjf4j-projects/sjf4j/actions/runs/51634783188) at commit `56a714be4f416e15e396615e65837f0cbc8fe89b`.
All **288 exact cases × three independent native processes (864 measurements)** completed. One shared GraalVM Community 25.5.5.0.3+1.1 Native Image (`-O2`, no PGO); four parallel backend runners, Ubuntu 24.04 Linux x86_64. One thread, 5 × 1s warmup and 5 × 1s measurement, seed 12345.

**Runner CPUs:** Jackson2: AMD EPYC 9V45; Jackson3: AMD EPYC 9V45; Fastjson2: AMD EPYC 9V74; Gson: Intel Xeon Platinum 8370C. Shared hosted-runner results are exploratory; metadata marks baseline eligible: no. Do not compare absolute latency across runners or attribute ratio changes to SJF4J without a controlled test. Dependency versions changed since the previous snapshot.

For each exact case, average the two lowest of three independent process scores (**Best 2 Run Mean**). Latencies are in **µs/op** (lower is better). Native / Compiled compares direct third-party binding with generated binding within a backend; above 1× favors Compiled. No native allocation metric is claimed.

#### 100KB POJO measurements

| Operation / Model / Shape | Backend | Native | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 313.931 | 1,401.095 | 238.175 | 1.32× |
| Read / Users / POJO | Jackson3 | 1,492.319 | 1,428.699 | 221.727 | 6.73× |
| Read / Users / POJO | Fastjson2 | 613.638 | 1,787.767 | 110.194 | 5.57× |
| Read / Users / POJO | Gson | 617.701 | 3,015.377 | 589.422 | 1.05× |
| Read / Clients / POJO | Jackson2 | 1,074.206 | 1,239.253 | 283.728 | 3.79× |
| Read / Clients / POJO | Jackson3 | 2,460.995 | 1,297.221 | 277.964 | 8.85× |
| Read / Clients / POJO | Fastjson2 | 533.460 | 1,454.728 | 150.543 | 3.54× |
| Read / Clients / POJO | Gson | 1,836.761 | 2,729.633 | 739.772 | 2.48× |
| Write / Users / POJO | Jackson2 | 324.823 | 966.569 | 264.001 | 1.23× |
| Write / Users / POJO | Jackson3 | 973.143 | 1,022.953 | 271.384 | 3.59× |
| Write / Users / POJO | Fastjson2 | 242.860 | 1,171.276 | 123.983 | 1.96× |
| Write / Users / POJO | Gson | 1,159.172 | 2,347.862 | 879.212 | 1.32× |
| Write / Clients / POJO | Jackson2 | 478.208 | 1,020.155 | 355.799 | 1.34× |
| Write / Clients / POJO | Jackson3 | 1,143.023 | 1,025.170 | 363.070 | 3.15× |
| Write / Clients / POJO | Fastjson2 | 203.979 | 1,035.755 | 107.596 | 1.90× |
| Write / Clients / POJO | Gson | 1,321.301 | 2,412.573 | 1,011.386 | 1.31× |

#### 100KB Map measurements

| Operation / Model / Shape | Backend | Native | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 275.882 | 288.238 | 290.414 | 0.95× |
| Read / Users / Map | Jackson3 | 268.027 | 263.956 | 265.498 | 1.01× |
| Read / Users / Map | Fastjson2 | 197.720 | 194.891 | 195.382 | 1.01× |
| Read / Users / Map | Gson | 607.056 | 581.125 | 582.467 | 1.04× |
| Read / Clients / Map | Jackson2 | 286.141 | 297.338 | 293.356 | 0.98× |
| Read / Clients / Map | Jackson3 | 279.458 | 264.880 | 262.520 | 1.06× |
| Read / Clients / Map | Fastjson2 | 221.250 | 223.478 | 224.680 | 0.98× |
| Read / Clients / Map | Gson | 777.608 | 699.106 | 698.688 | 1.11× |
| Write / Users / Map | Jackson2 | 345.611 | 336.894 | 335.526 | 1.03× |
| Write / Users / Map | Jackson3 | 360.947 | 351.701 | 348.493 | 1.04× |
| Write / Users / Map | Fastjson2 | 267.522 | 263.829 | 267.023 | 1.00× |
| Write / Users / Map | Gson | 1,286.596 | 967.686 | 967.590 | 1.33× |
| Write / Clients / Map | Jackson2 | 334.393 | 326.875 | 315.221 | 1.06× |
| Write / Clients / Map | Jackson3 | 349.041 | 336.900 | 334.210 | 1.04× |
| Write / Clients / Map | Fastjson2 | 228.015 | 229.782 | 230.993 | 0.99× |
| Write / Clients / Map | Gson | 1,239.221 | 923.966 | 923.785 | 1.34× |

**[Complete 1/10/100KB report](binding/2026-12-24-v1.5.5-native-51634783188.md)** · **[Combined JMH artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/51634783188/artifacts/17791016799)**.

Historical CPU-specific reports: [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) and [2026-11-11 parallel](binding/2026-11-11-v1.5.1-snapshot-native-43045839302.md). These remain available for same-CPU comparisons. The previous [2026-12-13 Full report](binding/2026-12-13-v1.5.5-snapshot-native-49089886289.md) remains available.

The Native Image JMH matrix uses a single executable for all four backends:

| Dimension | Values |
| --- | --- |
| Backend | Jackson2, Jackson3, Fastjson2, Gson |
| Implementation | Native, Runtime, Compiled (Blackbird excluded) |
| Operation | Read, Write |
| Model | Users, Clients |
| Shape | POJO, Map |
| Payload | 1, 10, 100KB |
| Seed | 12345 |
| **Quick / Full cases** | **288** |
| Smoke | **192 cases**: 100KB with seeds 12345 and 324 |

Here **Native** (an implementation) still means direct library Binding.
**Native Image** means a GraalVM AOT-compiled executable. The underlying model,
data generator, correctness checks and measured Read/Write boundaries are identical
to the JVM suite. Do not call an unsupported/failed Native Image combination a
performance result; fix the compatibility issue first.

#### Execute Native Image

Install **GraalVM Community 25.5.5.0.3** (JDK 25) including `native-image`.
The script deliberately checks the GraalVM version and builds one JMH Native
Image with `-O2` and no PGO. That executable contains **all four backends**;
backend selection changes only the JMH cases being executed, not the image.
The separate compatibility-image matrix is not required.

**Fastjson2 native-image configuration (benchmark-specific):** Fastjson2 2.0.66
already ships `native-image.properties` that initializes its default reader
and writer providers at build time. In GraalVM 25, their retained helper objects
(`ObjectReaderBaseModule`, converter implementations, and
`ObjectReaderProvider$LRUAutoTypeCache`) caused image-heap initialization
errors. This benchmark **keeps** the library's original metadata and adds
`--initialize-at-build-time=com.alibaba.fastjson2`. The broader setting is
based on a [community workaround in fastjson2 issue #2834](https://github.com/alibaba/fastjson2/issues/2834);
it has **not** been confirmed as a safe or officially recommended general
configuration. It can embed Fastjson2 static state into the executable, and
the result must be disclosed when discussing performance.

**Reachability training:** The `jmhAgent` JVM uses Fastjson2's supported
`-Dfastjson2.creator=reflect` strategy (instead of the JVM's default ASM
strategy) and 100KB Fabien fixtures so nested POJO members, such as
`Clients$Partner.since`, are encountered. This collects reflection metadata
automatically without maintaining a custom `reflect-config.json` for the
benchmark models. The measured native executable does not set that JVM
property.

[Native Image Smoke #43030244927](https://github.com/sjf4j-projects/sjf4j/actions/runs/43030244927)
completed **192/192** correctness cases for all four backends; both subsequent
Full runs above also completed successfully.

```bash
GRAALVM_HOME=/path/to/graalvm ./scripts/benchmark-binding-native.sh smoke
GRAALVM_HOME=/path/to/graalvm ./scripts/benchmark-binding-native.sh quick
GRAALVM_HOME=/path/to/graalvm ./scripts/benchmark-binding-native.sh full

# Optional: reuse a previously built native executable to avoid recompiling.
GRAALVM_HOME=/path/to/graalvm BINDING_NATIVE_SKIP_BUILD=1 \
  BINDING_NATIVE_BACKEND=jackson3 ./scripts/benchmark-binding-native.sh quick
```

The **Binding Native Image Benchmark (GraalVM 25)** Actions workflow has
one manual input, `profile` (`smoke`, `quick`, `full`; default `smoke`).
It builds one shared Native Image with Git SHA, compiler stamp and SHA-256
verification, then runs four backend jobs in parallel. All implementations
of each backend share the same runner. The aggregate job checks completeness
and publishes combined JSON, metadata, runner information and a manifest.

To test a same-repository PR, add `[run-native-smoke]`, then remove the marker.
Fork PRs cannot start the expensive jobs. **Smoke** checks 48 cases per backend
(**192 total**). **Quick/Full** each cover 72 unique cases per backend
(**288 total**). Full writes **12 JSON files**, three per backend,
totaling **864 process-level case measurements**.

The local script remains unchanged and still works on a single machine.
It writes Quick/Full JMH JSON and metadata under
`build/performance/binding/native/`; local Smoke does not persist JMH results.
The compiled binary is
`sjf4j-testbench/build/native/nativeCompile/sjf4j-benchmark-native`.
An Actions benchmark reuses that executable only when its SHA-256 checksum,
Git SHA and GraalVM compiler stamp agree. A cached local build likewise
requires matching Git SHA and GraalVM version.

GitHub Actions artifacts are named by **workflow run ID**, not run attempt.
This allows **Re-run failed jobs** to reuse the successful Native Image build
and previously completed backend results. If a producer job itself reruns, its
artifact is replaced with `upload-artifact@v4`'s `overwrite: true`; the final
combined artifact has a separate prefix so it cannot be mistaken for a backend
result. All required artifacts are retained for 30 days to match the Actions
partial re-run window.

**Runner comparison:** Native / Runtime / Compiled measurements within a
backend share a runner. Parallel backend jobs may use different CPU models
or experience different contention. Compare ratios against the matching CPU
baseline for each backend; do not rank cross-backend absolute times.


JMH uses **`-f 0`** inside the Native Image. Full launches **three independent
native executable processes**, each with 5 × 1s warmup and 5 × 1s measurement.
For each exact backend / implementation / operation / model / shape / size / seed,
take the per-process mean from each JSON and discard the slowest process, then
average the remaining two (**Best 2 Run Mean**). These are independent
*process* results, not JVM fork arrays. Quick runs once, 2 × 0.2s warmup
and 2 × 0.2s measurement. Native Image JMH allocation is intentionally not
reported until a valid, comparable native allocation metric is established.

Metadata records the executable's byte size. On Linux, Full also saves GNU
`/usr/bin/time -v` output with **peak process RSS** for each run (not steady
state heap size). JMH launcher startup is **not** an application-startup
benchmark; a separate launch-specific workload is needed for that comparison.
For controlled JVM versus Native Image conclusions, run both on the same
machine under equivalent load and CPU constraints. GitHub-hosted results
remain exploratory.
