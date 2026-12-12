# Mapping performance baseline

SJF4J **CompiledMapper** versus **MapStruct** for Java object mapping.
The suite measures compile-time generated mappings of preconstructed objects,
excluding JSON binding and JDBC mapping; it does not compare runtime mappers.
The primary workload is
[`MappingFullBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/mapping/MappingFullBenchmark.java).

## Comparison dependency versions

**SJF4J version:** `v1.5.1-SNAPSHOT`.

| Component | Version | Role |
| --- | --- | --- |
| MapStruct API and annotation processor | `1.6.3` | External compile-time Java mapping comparison |
| JMH | `1.37` | Benchmark harness |

Versions above are declared in [`sjf4j-testbench/build.gradle.kts`](https://github.com/sjf4j-projects/sjf4j/blob/main/sjf4j-testbench/build.gradle.kts). Record the exact source commit for every new performance snapshot; later dependency changes do not retroactively change historical results.

## Code examples

Representative **Flat POJO** mapping with rename, computed field and ignored
property (imports and fixture setup omitted). Mappers and source objects are
prepared outside timed methods.

**MapStruct**

```java
@Mapper
interface MapStructMapper {
    @Mapping(target = "surname", source = "last")
    @Mapping(target = "fullName",
            expression = "java(source.first() + \" \" + source.last())")
    @Mapping(target = "ignored", ignore = true)
    FlatTarget flat(FlatSource source);
}

FlatTarget result = Mappers.getMapper(MapStructMapper.class).flat(source);
```

**SJF4J Compiled**

```java
@CompiledMapper
interface Sjf4jMapper {
    @Mapping(target = "surname", source = "last")
    @Mapping(target = "fullName", sources = {"first", "last"},
            compute = "(first, last) -> first + \" \" + last")
    @Mapping(target = "ignored", ignore = true)
    FlatTarget flat(FlatSource source);
}

FlatTarget result = CompiledInstances.create(Sjf4jMapper.class).flat(source);
```

See [`MappingFullBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/mapping/MappingFullBenchmark.java)
for the Order, collection, JSON and other POJO cases.

## JVM — Temurin JDK 25

### Results — v1.5.1-SNAPSHOT (2026-11-12)

**Full JMH · 3 independent forks · Best 2 Mean.** [GitHub Actions run #43163182761](https://github.com/sjf4j-projects/sjf4j/actions/runs/43163182761) completed 70 suite-3 measurements; the **59 currently retained measurements** are reported below (filtered historical results, not a new suite-6 run).

**Comparison:** MapStruct 1.6.3 versus SJF4J CompiledMapper. Both map equivalent, preconstructed objects. A **MapStruct / Compiled** ratio above **1×** means SJF4J is faster.

The 1/10/100KB labels indicate approximate JSON-equivalent **source object graph** sizes; serialization and fixture preparation are not timed.

#### Order

Classic Order independently implements the customer/address/two-product workload from the [Arey Java Object Mapper Benchmark](https://github.com/arey/java-object-mapper-benchmark); scores are not directly comparable across repositories.

| Case | Sample / Mapping | Size |
| --- | --- | --- |
| Classic | Order → flattened DTO; billing/shipping addresses and two products | Fixed |
| Extended | Order → DTO; nested Bean/`Map`/`JsonObject` fields and product list conversion | 1/10/100KB |

**Latency (ns/op, lower is better).** Ratio = MapStruct / Compiled. Values use independently selected Best 2 Mean forks; ratios use unrounded scores.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Classic Order (Arey-style) | — | 14.40 | 13.69 | 1.05× |
| Extended Order (including products) | 1KB | 76.09 | 71.91 | 1.06× |
| Extended Order (including products) | 10KB | 681.33 | 603.12 | 1.13× |
| Extended Order (including products) | 100KB | 9,273.08 | 7,051.78 | 1.31× |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`; ratios in this table compare **B/op**, not time.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Classic Order (Arey-style) | — | 120 | 120 | 1.00× |
| Extended Order (including products) | 1KB | 408 | 408 | 1.00× |
| Extended Order (including products) | 10KB | 3,576 | 3,576 | 1.00× |
| Extended Order (including products) | 100KB | 35,184 | 35,184 | 1.00× |

#### POJO

| Case | Sample / Mapping | Size |
| --- | --- | --- |
| Direct | Two same-name properties → record | Fixed |
| Flat | Rename, ignore and compute properties | Fixed |
| Nested Profile | `Profile` → `ProfileDto` with nested contact conversion | Fixed |
| Multi-source | `Profile` + `Account` → record | Fixed |
| Update | Update an existing object, ignoring null values | Fixed |

**Latency (ns/op, lower is better).** Ratio = MapStruct / Compiled. Values use independently selected Best 2 Mean forks; ratios use unrounded scores.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Direct properties → record | — | 2.00 | 1.99 | 1.01× |
| Flat / rename / compute | — | 13.99 | 14.30 | 0.98× |
| Nested single-source → record | — | 3.96 | 3.55 | 1.12× |
| Nested / multi-source / record | — | 4.04 | 4.04 | 1.00× |
| Update / null ignore | — | 1.51 | 1.50 | 1.00× |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`; ratios in this table compare **B/op**, not time.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Direct properties → record | — | 24 | 24 | 1.00× |
| Flat / rename / compute | — | 88 | 88 | 1.00× |
| Nested single-source → record | — | 48 | 48 | 1.00× |
| Nested / multi-source / record | — | 56 | 56 | 1.00× |
| Update / null ignore | — | 0 | 0 | — |

#### Collection

The element mapping is `Item(sku, name, quantity, price)` → `ItemDto`.

| Case | Sample / Mapping | Size |
| --- | --- | --- |
| Item | Single `Item` → `ItemDto` | Fixed |
| ArrayList | `ArrayList<Item>` → `List<ItemDto>` | 1/10/100KB |
| LinkedList | `LinkedList<Item>` → `List<ItemDto>` | 1/10/100KB |
| Map items | `Map<String,Item>` → `Map<String,ItemDto>` | 1/10/100KB |
| Map with 1 List | Map containing one full-size List | 1/10/100KB |
| Map with 8 Lists | Same total elements distributed among eight Lists | 1/10/100KB |

The one-List and eight-List cases separate list conversion from Map traversal and repeated conversion calls. These cases are not additive to Extended Order.

**Latency (ns/op, lower is better).** Ratio = MapStruct / Compiled. Values use independently selected Best 2 Mean forks; ratios use unrounded scores.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Item → ItemDto | — | 2.53 | 2.52 | 1.00× |
| ArrayList → List<ItemDto> | 1KB | 69.88 | 55.85 | 1.25× |
| ArrayList → List<ItemDto> | 10KB | 592.57 | 345.38 | 1.72× |
| ArrayList → List<ItemDto> | 100KB | 7,121.19 | 4,927.68 | 1.45× |
| LinkedList → List<ItemDto> | 1KB | 74.12 | 81.64 | 0.91× |
| LinkedList → List<ItemDto> | 10KB | 723.11 | 762.59 | 0.95× |
| LinkedList → List<ItemDto> | 100KB | 7,187.78 | 7,718.77 | 0.93× |
| Map<String,Item> → Map<String,ItemDto> | 1KB | 136.06 | 135.88 | 1.00× |
| Map<String,Item> → Map<String,ItemDto> | 10KB | 1,482.11 | 1,443.90 | 1.03× |
| Map<String,Item> → Map<String,ItemDto> | 100KB | 13,697.11 | 13,900.34 | 0.99× |
| Map with 1 large List | 1KB | 99.25 | 90.31 | 1.10× |
| Map with 1 large List | 10KB | 889.66 | 629.20 | 1.41× |
| Map with 1 large List | 100KB | 8,308.74 | 5,852.63 | 1.42× |
| Map with 8 short Lists | 1KB | 171.04 | 164.76 | 1.04× |
| Map with 8 short Lists | 10KB | 873.39 | 786.86 | 1.11× |
| Map with 8 short Lists | 100KB | 8,517.35 | 7,347.35 | 1.16× |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`; ratios in this table compare **B/op**, not time.

| Case | Size | MapStruct | Compiled | MapStruct / Compiled |
| --- | --- | ---: | ---: | ---: |
| Item → ItemDto | — | 32 | 32 | 1.00× |
| ArrayList → List<ItemDto> | 1KB | 368 | 368 | 1.00× |
| ArrayList → List<ItemDto> | 10KB | 3,536 | 3,536 | 1.00× |
| ArrayList → List<ItemDto> | 100KB | 35,144 | 35,144 | 1.00× |
| LinkedList → List<ItemDto> | 1KB | 368 | 368 | 1.00× |
| LinkedList → List<ItemDto> | 10KB | 3,536 | 3,536 | 1.00× |
| LinkedList → List<ItemDto> | 100KB | 35,144 | 35,144 | 1.00× |
| Map<String,Item> → Map<String,ItemDto> | 1KB | 792 | 792 | 1.00× |
| Map<String,Item> → Map<String,ItemDto> | 10KB | 8,088 | 8,088 | 1.00× |
| Map<String,Item> → Map<String,ItemDto> | 100KB | 78,472 | 78,472 | 1.00× |
| Map with 1 large List | 1KB | 552 | 496 | 1.11× |
| Map with 1 large List | 10KB | 3,720 | 3,664 | 1.02× |
| Map with 1 large List | 100KB | 35,328 | 35,272 | 1.00× |
| Map with 8 short Lists | 1KB | 1,136 | 1,136 | 1.00× |
| Map with 8 short Lists | 10KB | 4,280 | 4,280 | 1.00× |
| Map with 8 short Lists | 100KB | 35,888 | 35,888 | 1.00× |

#### JSON

Only `sku`, `name` and `count` are projected to `JsonTarget`; extra unmapped fields increase input width without changing the mapped output.

| Case | Sample / Mapping | Size |
| --- | --- | --- |
| Map projection | `Map<String,Object>` → `JsonTarget` (MapStruct / CAST / STRICT) | 1/10/100KB |

**Latency (ns/op, lower is better).** MapStruct is compared separately with CAST and STRICT. Values use independently selected Best 2 Mean forks; ratios use unrounded scores.

| Case | Size | MapStruct | CAST | STRICT | MapStruct / CAST | MapStruct / STRICT |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Map → POJO | 1KB | 5.83 | 5.84 | 6.07 | 1.00× | 0.96× |
| Map → POJO | 10KB | 5.82 | 5.81 | 6.06 | 1.00× | 0.96× |
| Map → POJO | 100KB | 5.82 | 5.84 | 6.07 | 1.00× | 0.96× |

**Allocation (B/op, lower is better).** Untrimmed JMH `gc.alloc.rate.norm`; ratios in this table compare **B/op**, not time.

| Case | Size | MapStruct | CAST | STRICT | MapStruct / CAST | MapStruct / STRICT |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Map → POJO | 1KB | 24 | 24 | 24 | 1.00× | 1.00× |
| Map → POJO | 10KB | 24 | 24 | 24 | 1.00× | 1.00× |
| Map → POJO | 100KB | 24 | 24 | 24 | 1.00× | 1.00× |

#### Key findings

- **POJO:** Direct, flat, nested and in-place update workloads are generally close to MapStruct. The single-source nested case reaches 1.12×; the update case is effectively equal. The update input uses an existing, non-null target.
- **Collection:** Compiled is faster for ArrayList inputs (1.72× at 10KB, 1.45× at 100KB) and Map values containing Lists (up to 1.42× at 100KB). LinkedList inputs are slower (0.91–0.95×). The generated random-access indexed loop is one relevant implementation difference; these measurements do not isolate its contribution.
- **JSON projection:** CAST is near parity with MapStruct's explicit Java casts. STRICT performs additional OBNT conversion and is not an equivalent-cost comparison (approximately 0.96× on Map). All sizes project only three fixed keys; extra unmapped fields do not imply full-document traversal.
- **Allocation:** Most paired workloads allocate the same amount. Map containing one large List saves 56 B/op with Compiled. The 1KB eight-short-Lists MapStruct result has a fork spread above 15%; inspect raw fork data before drawing a fine-grained conclusion.

**[Complete historical snapshot, fork-stability details and provenance](mapping/2026-11-12-v1.5.1-snapshot.md)** · **[Original GitHub Actions run and artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/43163182761)**

## Baseline policy

- **Current suite version: 6** (59 measurements). Suite 6 uses `DynamicPolicy.CAST` for Extended Order to match MapStruct's explicit cast of the raw `salesChannel` value. Suite 5 removed nine JsonObject projection measurements from suite 4. Changing the workload, fixture, semantics or case matrix requires a new suite version. The published 2026-11-12 suite-3 run is filtered to the current cases; its Extended Order results still use STRICT and are not a suite-6 baseline.

- Only **MapStruct 1.6.3** and **SJF4J CompiledMapper** are measured. Each pair
  has its own JMH method, with the same prebuilt source and equivalent output.
- Generated mapper instance creation, input fixture construction, and value
  equivalence checks occur in JMH Trial setup, never inside the measured path.
- Each invocation creates a fresh target, except **Update**, which deliberately
  updates an existing per-implementation target. The target survives invocations;
  both implementations apply the same null-ignore policy.
- Collection cases require recursively mapped DTO elements and newly allocated
  outer containers. Missing or unequal results **fail setup**.
- The JSON group measures fixed-key Map projection. MapStruct uses explicit
  Java casts; SJF4J uses the same source and target with
  `@MappingOptions(dynamics = DynamicPolicy.CAST)` and
  `@MappingOptions(dynamics = DynamicPolicy.STRICT)`. Both modes must agree with
  MapStruct during JMH setup. CAST performs shallow Java casts, whereas
  STRICT uses OBNT conversion. LENIENT remains covered by processor tests.
- Timing reports are specific to each workload and runtime environment; comparing
  a JSON projection with a full POJO-to-DTO conversion is not meaningful.
- JDK 25 is required for an official run. Record the precise JDK patch, CPU,
  operating system, git SHA and suite version. A GitHub shared runner is
  **exploratory**, not a controlled release baseline.

## Execute

The script builds the existing JMH testbench jar once, then runs all four
groups by default locally. Supply a group for focused diagnostics. The
Actions workflow runs all four groups in parallel.

~~~bash
./scripts/benchmark-mapping.sh smoke
./scripts/benchmark-mapping.sh quick
./scripts/benchmark-mapping.sh full
./scripts/benchmark-mapping.sh full pojo
MAPPING_SKIP_BUILD=1 ./scripts/benchmark-mapping.sh quick collection
# Linux only; exact CPU model must match, otherwise fail before running.
MAPPING_EXPECT_CPU_MODEL='AMD EPYC 7763 64-Core Processor' ./scripts/benchmark-mapping.sh full
# Optional core affinity (not a CPU-model guarantee):
MAPPING_CPU_SET='1-2' ./scripts/benchmark-mapping.sh quick collection
~~~

| Setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 x 200ms | 5 x 1s |
| Measurement | 1 x 50ms | 2 x 200ms | 5 x 1s |
| Threads | 1 | 1 | 1 |
| Allocation profiler | No | Yes | Yes |
| Measurements | All 59 | All 59 | All 59 |

The script validates **method and parameter completeness**, positive finite
latency values, and for Quick/Full the full raw fork/iteration grid.
Smoke is a correctness/setup check and has no baseline status.

Output goes to `build/performance/mapping/<group>/` with the raw
`mapping-<group>.json`, `mapping-<group>.log` and
`mapping-<group>.meta.md`. Reports can be generated from raw JSON:

~~~bash
python3 scripts/analyze-mapping-benchmark.py \
  build/performance/mapping/{order,pojo,collection,json}/mapping-*.json \
  --output build/performance/mapping/report.md
~~~

## GitHub Actions Full (exploratory)

**Published run environment (2026-11-12):** Ubuntu 24.04 GitHub-hosted shared runner, AMD EPYC 9V74, 4 logical CPUs, no requested CPU affinity, Temurin 25.0.5, JMH 1.37, one measurement thread, 5 × 1s warmup and 5 × 1s measurement per fork. The measurements are **exploratory**, not a controlled-hardware release baseline. Raw JSON, execution metadata and fork-level results remain in the Actions artifacts.

The published run completed 70 original suite-3 measurements; the 11 measurements removed by suites 4 and 5 are excluded from the displayed tables. The current suite is version 5 (59 measurements); the historical run has not been re-executed as suite 5.

The manual [Mapping Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/mapping-benchmark.yml)
workflow builds one JMH jar, then runs Order, POJO, Collection and JSON in
four parallel Ubuntu 24.04 jobs. Select only `profile` (`smoke`, `quick`,
`full`; default `smoke`). Pull requests run Smoke. Each group records its
own CPU and JDK; all implementations for that group share its runner.
A combined artifact includes all available group results; the Full analyzer
runs only after every group succeeds. Local CPU guard and affinity controls
remain available in the script, not the Actions UI.


## Maintaining history in the repository

1. Publish a new complete Full run as a dated, versioned report under `docs/performance/mapping/`; do not overwrite an older report.
2. Keep source SHA, suite version, precise JDK patch, exact CPU model, runner/affinity metadata and all original JMH JSON with the report or archived artifacts.
3. Update the release index only after confirming all four groups and **59 exact entries** completed and setup equivalence checks passed. If any group failed, clearly identify the report as partial, not a complete baseline.
4. Compare release candidates on the same controlled hardware and profile. Reject comparisons spanning different CPU models and do not infer regressions from unrepeatable virtualized noise.

## Release index

| Release | Suite | Commit | Environment | Full report |
| --- | --- | --- | --- | --- |
| 1.5.1-SNAPSHOT (2026-11-12) | 3 (68 retained of 70) | [`160bb56`](https://github.com/sjf4j-projects/sjf4j/commit/160bb56ba40344315a7a639b4a606a3012ddf660) | Temurin 25.0.5 / EPYC 9V74 / shared runner | [Historical snapshot](mapping/2026-11-12-v1.5.1-snapshot.md) |

## Reporting and ranking results

**Latency:** AverageTime, ns/op, lower is better. For Full, independently
compute the average of the five iterations within **each fork**, discard the
single slowest fork for **each exact case and implementation**, then average
the other two (**Best 2 Mean**). The two implementations do not share an
excluded fork. In each report row:

- Non-JSON groups show absolute **MapStruct** and **Compiled** latency.
- The JSON group shows three independent scores: **MapStruct**, **CAST** and
  **STRICT**, together with both **MapStruct / CAST** and
  **MapStruct / STRICT** ratios and B/op for all three implementations.
- All ratios use each implementation's own Best 2 Mean; above 1× means
  SJF4J is faster, below 1× means MapStruct is faster.
- **B/op** is the untrimmed JMH GC normalized allocation score, not an
  allocation score selected by the latency forks.
- Preserve all raw JMH forks and the original three-fork JMH mean. JMH
  scoreError does **not** describe Best 2 Mean.
- If the slowest fork differs from the fastest by more than 15%, inspect all
  three forks and flag the result as potentially unstable.

## Interpreting changes

- Do not silently average 1/10/100KB into one headline number; these are separate workloads. A JSON fixed-key projection is not equivalent to a full-object conversion.
- Treat a slowest-to-fastest fork divergence above **15%** as a reason to inspect all three raw forks and report instability, not as evidence of regression.
- **Best 2 Mean** is biased toward lower observed latency; preserve the original three-fork JMH mean and allocation for context. JMH scoreError does not describe Best 2.
- GitHub-hosted runs are exploratory. Compare matching CPU baselines per group; different group runners can have different CPU models.

## Primitive array deep-copy diagnostic (2026-12-12)

[Quick A/B #48942850860](https://github.com/sjf4j-projects/sjf4j/actions/runs/48942850860):
baseline `b4a99d9`, candidate `f7c3e82`, Intel Xeon 6975P-C, Temurin JDK 25.
Two forks, 2 × 200ms warmup and measurement, same runner, original JMH
mean; B/C greater than one is faster. Diagnostic only, not a Mapping Full baseline.

| Type | 32 B/C | 256 B/C | 4096 B/C | 4096 B/op before | 4096 B/op after |
| --- | ---: | ---: | ---: | ---: | ---: |
| int[] | 82.016x | 137.036x | 154.575x | 180,249 | 16,400 |
| double[] | 56.394x | 71.239x | 60.283x | 229,401 | 32,784 |
| int[][] | 28.816x | 108.881x | 138.271x | 360,570 | 32,872 |
| Integer[] | 1.002x | 0.998x | 1.004x | 114,712 | 114,712 |

The nested fixture contains two primitive arrays of the parameterized length.
The compatible primitive branch uses System.arraycopy; reference arrays and
cross-type conversion retain recursion. No path-diagnostic contract change.
Core jar +42 bytes (482,414 to 482,456). Keep the reusable
`PrimitiveArrayCopyBenchmark` and remove the temporary A/B workflow.
