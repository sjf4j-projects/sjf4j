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

**Current result version:** `v1.5.5-SNAPSHOT` (2026-12-13). Native Image benchmark dependencies:

| Backend | Benchmark dependency versions |
| --- | --- |
| Jackson2 | Jackson Databind `2.22.4` |
| Jackson3 | Jackson Databind `3.1.8` |
| Fastjson2 | `2.0.66` |
| Gson | `2.13.1` |

JMH is `1.37`. Versions above come from `sjf4j-testbench/build.gradle.kts` at
the [current benchmark commit](https://github.com/sjf4j-projects/sjf4j/commit/82cdf162e79a9e9df3ce3a91a772e72c4730ceac).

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

### Results — v1.5.5-SNAPSHOT (2026-12-13)

**Native Image Full:** [run #49089886289](https://github.com/sjf4j-projects/sjf4j/actions/runs/49089886289) at commit `82cdf162e79a9e9df3ce3a91a772e72c4730ceac`.
All **288 exact cases × three independent native processes (864 measurements)** completed. One shared GraalVM Community 25.5.5.0.3+1.1 Native Image (`-O2`, no PGO); four parallel backend runners, Ubuntu 24.04 Linux x86_64. One thread, 5 × 1s warmup and 5 × 1s measurement, seed 12345.

**Runner CPUs:** Jackson2: Intel Xeon 6975P-C; Jackson3: Intel Xeon Platinum 8573C; Fastjson2: AMD EPYC 9V74; Gson: AMD EPYC 9V45. Shared hosted-runner results are exploratory; metadata marks baseline eligible: no. Do not compare absolute latency across runners or attribute ratio changes to SJF4J without a controlled test. Dependency versions changed since the previous snapshot.

For each exact case, average the two lowest of three independent process scores (**Best 2 Run Mean**). Latencies are in **µs/op** (lower is better). Native / Compiled compares direct third-party binding with generated binding within a backend; above 1× favors Compiled. No native allocation metric is claimed.

#### 100KB POJO measurements

| Operation / Model / Shape | Backend | Native | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / POJO | Jackson2 | 385.779 | 1,658.987 | 285.287 | 1.35× |
| Read / Users / POJO | Jackson3 | 2,546.792 | 2,372.601 | 390.694 | 6.52× |
| Read / Users / POJO | Fastjson2 | 626.674 | 1,787.460 | 108.962 | 5.75× |
| Read / Users / POJO | Gson | 331.679 | 1,540.638 | 286.846 | 1.16× |
| Read / Clients / POJO | Jackson2 | 1,121.695 | 1,419.566 | 340.361 | 3.30× |
| Read / Clients / POJO | Jackson3 | 3,831.141 | 2,038.160 | 469.696 | 8.16× |
| Read / Clients / POJO | Fastjson2 | 537.914 | 1,480.137 | 152.000 | 3.54× |
| Read / Clients / POJO | Gson | 999.775 | 1,390.230 | 388.069 | 2.58× |
| Write / Users / POJO | Jackson2 | 360.089 | 1,140.981 | 306.655 | 1.17× |
| Write / Users / POJO | Jackson3 | 1,534.261 | 1,574.278 | 385.270 | 3.98× |
| Write / Users / POJO | Fastjson2 | 241.241 | 1,189.640 | 124.453 | 1.94× |
| Write / Users / POJO | Gson | 790.108 | 1,262.293 | 537.014 | 1.47× |
| Write / Clients / POJO | Jackson2 | 551.221 | 1,152.624 | 403.000 | 1.37× |
| Write / Clients / POJO | Jackson3 | 1,803.067 | 1,605.548 | 518.635 | 3.48× |
| Write / Clients / POJO | Fastjson2 | 204.103 | 1,046.878 | 108.045 | 1.89× |
| Write / Clients / POJO | Gson | 831.529 | 1,282.760 | 582.199 | 1.43× |

#### 100KB Map measurements

| Operation / Model / Shape | Backend | Native | Runtime | Compiled | Native / Compiled |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Read / Users / Map | Jackson2 | 353.338 | 350.949 | 351.282 | 1.01× |
| Read / Users / Map | Jackson3 | 484.051 | 441.264 | 442.073 | 1.09× |
| Read / Users / Map | Fastjson2 | 194.900 | 191.687 | 191.593 | 1.02× |
| Read / Users / Map | Gson | 317.859 | 309.233 | 301.436 | 1.05× |
| Read / Clients / Map | Jackson2 | 369.330 | 369.856 | 367.841 | 1.00× |
| Read / Clients / Map | Jackson3 | 502.004 | 445.313 | 442.967 | 1.13× |
| Read / Clients / Map | Fastjson2 | 216.346 | 221.245 | 220.336 | 0.98× |
| Read / Clients / Map | Gson | 461.835 | 405.068 | 407.844 | 1.13× |
| Write / Users / Map | Jackson2 | 401.244 | 381.268 | 381.984 | 1.05× |
| Write / Users / Map | Jackson3 | 515.447 | 486.413 | 487.337 | 1.06× |
| Write / Users / Map | Fastjson2 | 252.112 | 258.576 | 257.809 | 0.98× |
| Write / Users / Map | Gson | 866.737 | 581.111 | 572.271 | 1.51× |
| Write / Clients / Map | Jackson2 | 378.772 | 361.924 | 362.194 | 1.05× |
| Write / Clients / Map | Jackson3 | 495.728 | 465.186 | 464.849 | 1.07× |
| Write / Clients / Map | Fastjson2 | 221.893 | 227.111 | 227.034 | 0.98× |
| Write / Clients / Map | Gson | 796.314 | 548.303 | 548.634 | 1.45× |

**[Complete 1/10/100KB report](binding/2026-12-13-v1.5.5-snapshot-native-49089886289.md)** · **[Combined JMH artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/49089886289/artifacts/16667901258)**.

Historical CPU-specific reports: [2026-11-11 serial](binding/2026-11-11-v1.5.1-snapshot-native-43035710364.md) and [2026-11-11 parallel](binding/2026-11-11-v1.5.1-snapshot-native-43045839302.md). These remain available for same-CPU comparisons. The new parallel Full took about 44 minutes; this is workflow wall-clock time, not application startup or a binding speedup.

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
