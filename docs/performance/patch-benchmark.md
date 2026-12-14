# JSON Patch performance baseline

SJF4J versus **zjsonpatch** for RFC 6902 JSON Patch generation (Diff) and
execution (Apply). The suite measures operations on preconstructed Java
object graphs (Map/List) and Jackson2 JsonNode trees, excluding JSON parsing,
fixture construction and patch serialization. RFC 7396 JSON Merge Patch and
SJF4J indexed deep merge are not measured here.

The primary workloads are
[`FabienPatchDiffComparisonBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchDiffComparisonBenchmark.java)
and
[`FabienPatchApplyComparisonBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchApplyComparisonBenchmark.java).

## Comparison dependency versions

**SJF4J version:** `v1.5.5-SNAPSHOT`.

| Component | Version | Role |
| --- | --- | --- |
| zjsonpatch | `0.6.4` | External RFC 6902 Diff and Apply comparison |
| Jackson2 Databind | `2.22.4` | JsonNode input and patch representation |
| JMH | `1.37` | Benchmark harness |

Versions are from the published [benchmark source commit](https://github.com/sjf4j-projects/sjf4j/commit/d1f743ede2a031a81e378a83669ef7fd92d721f5).

## Workload

The suite uses the deterministic **Fabien Users** fixture (seed 12345),
also used by the [Binding benchmark](binding-benchmark.md). The 100 KB source
(101,679 bytes) and target (101,907 bytes) contain nested users, friends and
tags. Changes include property addition/removal, scalar replacement,
nested updates, array insertions/removals, and user movement.

Both input representations are independently parsed from the same JSON bytes
before measurement; no Map/List-to-JsonNode conversion is timed.

| Group | Measured operation | Input |
| --- | --- | --- |
| Apply — SJF4J | Apply a prebuilt forward and inverse patch in place | Map/List or Jackson2 JsonNode |
| Apply — zjsonpatch | Apply the same operation sequence in place | Jackson2 JsonNode |
| Diff — SJF4J | Generate an RFC 6902 patch using bounded Myers by default (with Indexed fallback), or explicit Indexed comparison | Map/List |
| Diff — zjsonpatch | Generate an RFC 6902 patch using LCS, with or without Move/Copy normalization | Jackson2 JsonNode |

Apply has a same-representation comparison (SJF4J JsonNode vs zjsonpatch).
Diff does not: the SJF4J Map/List and zjsonpatch JsonNode results represent
different in-memory models. The latter are shown side by side for reference,
not as a controlled cross-library speedup comparison.

## Code examples

Representative calls for the measured operations (imports and fixture setup
omitted). All input documents, Apply patches and Diff options are prepared
outside the timed methods. The Apply examples use the prebuilt round-trip
patch containing both the forward and inverse operations.

**zjsonpatch**

```java
// Diff — default LCS with Move/Copy normalization
JsonNode patch = JsonDiff.asJson(sourceTree, targetTree);

// Diff — same LCS without Move/Copy normalization
JsonNode patchNoMoves = JsonDiff.asJson(sourceTree, targetTree, noMoves);

// Apply — in place
com.flipkart.zjsonpatch.JsonPatch.applyInPlace(zRoundTrip, sourceTree);
```

Here `noMoves` is prepared using
`DiffFlags.dontNormalizeOpIntoMoveAndCopy().clone()`.

**SJF4J**

```java
// Diff — bounded Myers by default, with Indexed fallback
JsonPatch myers = Patches.diff(source, target);

// Diff — explicit positional comparison
JsonPatch indexed = Patches.diff(source, target, DiffStrategy.INDEXED);

// Apply — Map/List or Jackson2 JsonNode input
roundTrip.apply(source);
nativeRoundTrip.apply(sourceTree);
```

The SJF4J Apply patches are prepared with values matching their respective
input representations.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-14)

**Full JMH · Temurin 25.0.5.1 · 3 independent forks · Best 2 Mean.**
All 20 cases completed successfully in
[GitHub Actions run #49136456816](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816).
The tables below show the 100 KB workload; the complete 10/100 KB results,
including Copy Apply, are in the [full detailed report](patch/2026-12-14-fabien-users-full.md).

Latency is in **ns/op** and allocation in **B/op** (lower is better).
Ratios divide the indicated baseline latency by the candidate latency;
above 1× means the candidate is faster. Allocation uses the untrimmed JMH
GC metric (`gc.alloc.rate.norm`), not the time-selected forks.

#### Apply — 100 KB, In-place

One invocation applies the 11-operation forward patch and its inverse
(21 operations total), mutating and restoring the source. All implementations
execute the same explicit operation sequence. These are round-trip costs,
not the cost of one individual patch operation.

| Implementation | Input | Latency (ns/op) | Allocation (B/op) | zjsonpatch / SJF4J (JsonNode) |
| --- | --- | ---: | ---: | ---: |
| zjsonpatch | Jackson2 JsonNode | 30,839.6 | 70,296.2 | 1.000× |
| SJF4J | Jackson2 JsonNode | 3,882.3 | 1,512.0 | **7.944×** |
| SJF4J | Map/List | 2,209.9 | 1,536.0 | — |

zjsonpatch has no Map/List API; the Map/List result is reported without
a cross-representation speedup ratio.

#### Diff — 100 KB

Diff measures patch generation only, not subsequent Apply. The algorithms
differ in how they match array elements and in the patches they produce.

| Implementation | Input | Array comparison / post-processing |
| --- | --- | --- |
| zjsonpatch Default | Jackson2 JsonNode | LCS + Move/Copy normalization |
| zjsonpatch No Move/Copy | Jackson2 JsonNode | Same LCS, without Move/Copy normalization |
| SJF4J Indexed | Map/List | Compare array elements by index |
| SJF4J Myers | Map/List | Bounded Myers, with Indexed fallback |

**Latency and allocation.** Ratios compare variants within each library's
own representation. A dash indicates no corresponding same-model baseline.

| Implementation | Input | Latency (ns/op) | Allocation (B/op) | zjsonpatch Default / variant | SJF4J Indexed / variant |
| --- | --- | ---: | ---: | ---: | ---: |
| zjsonpatch Default | Jackson2 JsonNode | 561,546.1 | 821,388.0 | 1.000× | — |
| zjsonpatch No Move/Copy | Jackson2 JsonNode | 354,396.6 | 315,962.5 | 1.585× | — |
| SJF4J Indexed | Map/List | 273,457.9 | 699,569.9 | — | 1.000× |
| SJF4J Myers | Map/List | 111,089.9 | 105,856.8 | — | **2.462×** |

**Patch output.** Operation count and serialized UTF-8 size are measured
outside the timed methods. All generated patches were verified to transform
the source into the target. Byte sizes reflect each library's own serializer.

| Implementation | Operations | UTF-8 bytes |
| --- | ---: | ---: |
| zjsonpatch Default | 123 | 10,393 |
| zjsonpatch No Move/Copy | 133 | 13,187 |
| SJF4J Indexed | 4,417 | 373,352 |
| SJF4J Myers | 133 | 12,779 |

#### Key findings

- **Apply:** on the same Jackson2 JsonNode input, SJF4J is 7.94× faster than
  zjsonpatch in this workload, allocating about 1.5 KB rather than 70.3 KB
  per round-trip. SJF4J also operates directly on Map/List.
- **Diff:** for SJF4J Map/List, Myers is 2.46× faster than Indexed and
  generates 133 rather than 4,417 operations on this array-edit workload.
  The output size matters as well as generation latency.
- **zjsonpatch:** disabling Move/Copy normalization reduces generation
  latency by a factor of 1.585 on this fixture, with a larger patch output.
  No SJF4J-versus-zjsonpatch Diff speedup is claimed because their input
  representations and algorithms differ.

## Baseline policy

Both groups ran on GitHub-hosted Ubuntu 24.04 with four vCPUs, but on
different CPU models:

| Group | CPU |
| --- | --- |
| Apply | AMD EPYC 7763 |
| Diff | Intel Xeon Platinum 8573C |

Full results are exploratory shared-runner measurements. Compare only
matching workload, input representation, CPU, JDK and benchmark profile.
Do not compare absolute latency across Diff and Apply jobs.

Full uses three independent forks, 5 × 1s warmup and 5 × 1s measurement
with the JMH GC profiler. Best 2 Mean averages the two fastest fork means
independently per case; it is not the original three-fork JMH mean or a
confidence interval. The 100 KB Map/List In-place case showed greater
fork-to-fork variation (approximately 19.7% spread relative to the
three-fork mean); consult the raw forks before interpreting small changes.
Follow [Performance](PERFORMANCE.md) for controlled performance reviews.

## Execute

```shell
bash scripts/benchmark-patch.sh smoke
bash scripts/benchmark-patch.sh quick diff
bash scripts/benchmark-patch.sh quick apply
bash scripts/benchmark-patch.sh full all
```

The [Patch Benchmark workflow](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml)
runs Diff and Apply as separate jobs on JDK 25.

## Detailed results

- [Full 10/100 KB report](patch/2026-12-14-fabien-users-full.md) — all 20 cases,
  including Copy Apply, fixture details, output quality and measurement methodology.
- [Diff artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16685473175) — raw JMH JSON, logs, report and runner metadata.
- [Apply artifact](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16686360378) — raw JMH JSON, logs, report and runner metadata.
