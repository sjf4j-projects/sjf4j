# JSON Patch performance baseline

SJF4J versus **zjsonpatch** for RFC 6902 JSON Patch generation and execution.
SJF4J supports Java Map/List and Jackson2 JsonNode inputs, with Indexed and
bounded Myers diff strategies. This suite does not measure RFC 7396 JSON Merge
Patch or SJF4J indexed deep merge.

## Comparison dependency versions

| Component | Version |
| --- | --- |
| SJF4J | `1.5.5-SNAPSHOT` |
| zjsonpatch | `0.6.4` (`io.github.vishwakarma:zjsonpatch`) |
| Jackson2 Databind | `2.22.4` |
| JMH | `1.37` |

Versions are from the resolved benchmark dependencies in the linked Full run.

## Code examples

Imports and fixture construction omitted. Diff uses prebuilt source/target
documents; apply reuses a prepared patch.

**zjsonpatch**

```java
JsonNode patch = JsonDiff.asJson(source, target);
JsonNode withoutMoves = JsonDiff.asJson(
        source, target, DiffFlags.dontNormalizeOpIntoMoveAndCopy());

JsonNode copied = JsonPatch.apply(patch, source);
JsonPatch.applyInPlace(patch, source);
```

**SJF4J**

```java
JsonPatch patch = Patches.diff(source, target);
JsonPatch compact = Patches.diff(source, target, DiffStrategy.MYERS);

Object copied = compact.copyApply(source);
Object result = patch.apply(source);
```

SJF4J examples use the current public API. The measured Full source used the
previous API names; generation, application semantics and workloads are
unchanged. zjsonpatch accepts Jackson2 JsonNode inputs.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-12)

**SJF4J:** `v1.5.5-SNAPSHOT` · **JDK:** Temurin 25.0.5.1+2 · **JMH:** 1.37 · **Profile:** Full, 3 forks, 5 × 1s warmup and measurement per fork, 1 thread, GC profiler.

[Source commit](https://github.com/sjf4j-projects/sjf4j/commit/df927ba0db126bf69638fffd54e60ee5a15daa42) · [GitHub Actions run and raw artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/48944239616) (2026-12-12, attempt 1).

| Group | CPU | Cases |
| --- | ---: | ---: |
| Array | Intel Xeon 6975P-C | 72 |
| Object | AMD EPYC 7763 | 72 |
| Apply | Intel Xeon Platinum 8573C | 32 |

GitHub-hosted Ubuntu 24.04 x86-64, 4 logical CPUs per job. All methods in a group share the same runner; groups use separate runners. Ratios are valid within each group, not across CPU models. All 176 cases completed and passed fixture/result verification.

Latency uses the mean of the two fastest fork means (**Best 2 Mean**).
Speedup = zjsonpatch latency / SJF4J latency; higher is better.
Geometric means weight each size/workload equally and are computed from
unrounded per-case ratios. Allocation uses the original untrimmed JMH
`gc.alloc.rate.norm` metric (B/op).

#### Diff — summary

| Strategy / input | Array — default | Array — no move/copy | Object — default | Object — no move/copy |
| --- | ---: | ---: | ---: | ---: |
| Indexed Map/List | 4.74× | 2.97× | 5.03× | 2.89× |
| Myers Map/List | 6.36× | 3.99× | 5.36× | 3.08× |
| Indexed JsonNode | 0.92× | 0.58× | 1.03× | 0.59× |
| Myers JsonNode | 0.96× | 0.60× | 0.99× | 0.57× |

Default zjsonpatch may infer move/copy operations; the no move/copy mode
provides a closer functional comparison, not an identical algorithm.
Map/List comparisons show native OBNT usage; the JsonNode comparisons
use the same input representation. Each geometric mean covers 12 cases.

#### Diff — Array

| Size | Workload | Indexed Map/List | Myers Map/List | Indexed JsonNode | Myers JsonNode | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Equal | 1.21× | 0.90× | 0.13× | 0.20× | 1.91× |
| 32 | Insert | 3.51× | 9.43× | 1.10× | 2.05× | 1.61× |
| 32 | Delete | 3.66× | 9.10× | 1.15× | 1.80× | 1.48× |
| 32 | Replace | 12.75× | 8.74× | 1.61× | 1.88× | 1.61× |
| 32 | Reorder | 3.26× | 8.56× | 0.97× | 2.15× | 1.66× |
| 32 | Disjoint | 17.13× | 1.47× | 4.83× | 0.27× | 1.08× |
| 256 | Equal | 0.67× | 1.05× | 0.07× | 0.10× | 2.46× |
| 256 | Insert | 3.08× | 11.39× | 0.64× | 1.15× | 1.63× |
| 256 | Delete | 3.19× | 10.89× | 0.66× | 1.12× | 1.71× |
| 256 | Replace | 10.46× | 13.47× | 0.99× | 1.45× | 2.02× |
| 256 | Reorder | 2.21× | 10.33× | 0.57× | 1.09× | 1.45× |
| 256 | Disjoint | 75.96× | 28.10× | 19.04× | 3.46× | 1.02× |

#### Diff — Object containing an array of objects

| Size | Workload | Indexed Map/List | Myers Map/List | Indexed JsonNode | Myers JsonNode | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Equal | 1.86× | 1.88× | 0.28× | 0.35× | 2.52× |
| 32 | Insert | 3.63× | 7.21× | 0.93× | 1.41× | 1.75× |
| 32 | Delete | 3.65× | 6.83× | 0.94× | 1.35× | 1.69× |
| 32 | Replace | 9.17× | 7.90× | 1.40× | 1.66× | 1.60× |
| 32 | Reorder | 3.17× | 6.81× | 0.80× | 1.41× | 1.77× |
| 32 | Disjoint | 16.66× | 1.43× | 4.11× | 0.30× | 1.08× |
| 256 | Equal | 1.59× | 1.67× | 0.22× | 0.27× | 2.67× |
| 256 | Insert | 3.26× | 6.55× | 0.70× | 1.10× | 1.89× |
| 256 | Delete | 3.37× | 6.62× | 0.73× | 1.07× | 1.90× |
| 256 | Replace | 6.87× | 8.31× | 1.08× | 1.41× | 1.81× |
| 256 | Reorder | 2.72× | 6.63× | 0.66× | 1.10× | 1.90× |
| 256 | Disjoint | 67.61× | 20.00× | 15.93× | 3.74× | 1.03× |

Both per-case tables use default zjsonpatch as the reference. The last
column is the speedup of zjsonpatch with move/copy normalization disabled;
divide the other ratios by this value to compare against that mode
(see the detailed report for direct ratios).

#### Apply

| Mode | Map/List | Jackson2 JsonNode |
| --- | ---: | ---: |
| In-place | 9.06× | 5.07× |
| Copy | 1.14× | 1.35× |
| Parse + copy | 1.01× | — |

Geometric mean across four cases per mode. Compare only within the same
mode: in-place measures a forward/inverse round trip, while copy and
parse + copy measure a forward patch on an independent copy.

| Size | Workload | In-place Map/List | In-place JsonNode | Copy Map/List | Copy JsonNode | Parse + copy Map/List |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Replace | 10.18× | 5.50× | 0.96× | 1.18× | 0.93× |
| 32 | Mixed | 8.60× | 5.06× | 2.15× | 2.24× | 1.43× |
| 256 | Replace | 9.16× | 4.80× | 0.80× | 1.02× | 0.79× |
| 256 | Mixed | 8.41× | 4.95× | 1.01× | 1.25× | 0.96× |

#### Allocation — in-place apply

B/op (lower is better).

| Size | Workload | In-place zjsonpatch | In-place Map/List | In-place JsonNode |
| --- | ---: | ---: | ---: | ---: |
| 32 | Replace | 1,987 | 64 | 64 |
| 32 | Mixed | 13,264 | 936 | 912 |
| 256 | Replace | 2,115 | 64 | 64 |
| 256 | Mixed | 13,256 | 936 | 912 |

SJF4J reduces allocation by approximately 93–97% on these in-place workloads.
Full allocation measurements for diff, copy and parse + copy are in the
detailed report.

#### Diff output quality

Actual operation count / UTF-8 serialized bytes for 256-element fixtures.
Indexed and Myers produce the same output counts and sizes on both SJF4J
representations in this suite. Serialization is outside timed diff operations;
the serializers may differ in optional/null fields.

**Array**

| Size | Workload | Indexed | Myers | zjsonpatch | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: |
| 256 | Equal | 0 / 2 | 0 / 2 | 0 / 2 | 0 / 2 |
| 256 | Insert | 172 / 9,424 | 1 / 50 | 1 / 38 | 1 / 38 |
| 256 | Delete | 171 / 9,377 | 1 / 55 | 1 / 30 | 1 / 41 |
| 256 | Replace | 1 / 55 | 1 / 55 | 1 / 43 | 1 / 43 |
| 256 | Reorder | 256 / 13,861 | 2 / 105 | 1 / 41 | 2 / 80 |
| 256 | Disjoint | 256 / 13,971 | 256 / 13,971 | 256 / 10,899 | 256 / 10,899 |

**Object**

| Size | Workload | Indexed | Myers | zjsonpatch | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: |
| 256 | Equal | 0 / 2 | 0 / 2 | 0 / 2 | 0 / 2 |
| 256 | Insert | 343 / 23,790 | 1 / 82 | 1 / 70 | 1 / 70 |
| 256 | Delete | 341 / 23,634 | 1 / 61 | 1 / 36 | 1 / 73 |
| 256 | Replace | 2 / 138 | 2 / 138 | 2 / 114 | 2 / 114 |
| 256 | Reorder | 512 / 35,145 | 2 / 144 | 1 / 53 | 2 / 146 |
| 256 | Disjoint | 512 / 35,365 | 512 / 35,365 | 512 / 29,221 | 512 / 29,221 |

#### Summary

- On Map/List inputs, Indexed and Myers achieve 4.74–6.36× geometric-mean
  speedup over default zjsonpatch and 2.89–3.99× over its no move/copy mode.
- On Jackson2 JsonNode inputs, default-mode geometric means are near parity
  (0.92–1.03×); the no move/copy comparison favors zjsonpatch (0.57–0.60×).
  Equal inputs are a notable slow path for SJF4J JsonNode diff.
- In-place apply is 9.06× (Map/List) and 5.07× (JsonNode), with substantially
  lower allocation. Copy and parse + copy have much smaller advantages;
  some individual cases favor zjsonpatch.
- Myers reduces operation counts for insertions, deletions and reorders.
  Indexed is the default and performs particularly well on disjoint inputs.
  Myers is bounded, may fall back to Indexed, and does not guarantee a
  globally minimal patch. Neither SJF4J strategy infers move/copy operations.
- Six cases have a slowest/fastest fork-mean spread above 15%; fine-grained
  comparisons in those cases warrant caution. These are shared-runner
  measurements, not hardware-independent guarantees.

**[Complete versioned results, allocation, fork means and output quality](patch/2026-12-12-v1.5.5-snapshot.md)**
· **[Raw JMH artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/48944239616)**

## Groups and fixtures

| Group | Sizes (elements) | Workloads | Implementations | Cases |
| --- | --- | --- | --- | ---: |
| Diff array | 32, 256 | equal, insert, delete, replace, reorder, disjoint | Indexed/Map, Myers/Map, Indexed/JsonNode, Myers/JsonNode, zjsonpatch default and no move/copy normalization | 72 |
| Diff object | 32, 256 | same, with object elements in an object containing an array | same | 72 |
| Apply | 32, 256 | replace, mixed RFC 6902 operations | in-place and copy: SJF4J Map, SJF4J JsonNode, zjsonpatch; parse + copy: SJF4J Map, zjsonpatch | 32 |

Inputs are deterministic and semantically identical across representations.
Diff measures construction of the library's patch representation, not JSON
parsing or output serialization. Setup validates each generated patch by
applying it and checks input preservation. Operation counts and UTF-8 patch
bytes are collected outside measurement; bytes are not normalized. Bounded
Myers may fall back to Indexed on disjoint inputs.

Apply uses identical explicit RFC operations. Replace changes a root object
member; Mixed covers test, add, move, copy, remove and replace. In-place
includes inverse operations (two operations for Replace and eight for Mixed),
so each invocation starts and ends with the same semantic input. One JMH op
means a full patch round trip, not an individual operation. Copy applies the
forward patch only and preserves the source. Root replacement is excluded
from in-place because zjsonpatch cannot replace a native root in place.

SJF4J prebuilds typed operations and pointers, whereas zjsonpatch prebuilds a
native patch tree and interprets it during apply. Setup prepares accepted
native payloads for SJF4J JsonNode writes; Java scalars are not implicitly
converted. Parse + copy includes patch JSON parsing and execution/validation
with the same Jackson2 backend; document parsing remains outside measurement.
Jackson3 and merge operations are not included.

## CPU baseline index

| Group | CPU | Report |
| --- | ---: | ---: |
| Array | Intel Xeon 6975P-C | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |
| Object | AMD EPYC 7763 | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |
| Apply | Intel Xeon Platinum 8573C | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |

Only reviewed Full runs establish CPU-specific rolling baselines; compare
matching groups and CPU models. See [performance policy](PERFORMANCE.md).

## Execute

```bash
bash scripts/benchmark-patch.sh smoke
bash scripts/benchmark-patch.sh quick array
bash scripts/benchmark-patch.sh full all
```

[Patch Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml)
builds one JMH jar and runs array, object and apply in parallel.

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| GC profiler | No | Yes | Yes |

Smoke verifies correctness only; Quick is diagnostic. Full uses Best 2 Mean.
The suite retains JMH JSON, logs, runner metadata, resolved dependencies and
generated reports in its Actions artifacts. See
[`PatchDiffComparisonBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/PatchDiffComparisonBenchmark.java)
and [`PatchApplyComparisonBenchmark`](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/PatchApplyComparisonBenchmark.java).
