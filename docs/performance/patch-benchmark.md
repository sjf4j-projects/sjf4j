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

### Results — v1.5.5-SNAPSHOT (2026-12-13)

**SJF4J:** `v1.5.5-SNAPSHOT` · **JDK:** Temurin 25.0.5.1+2 · **JMH:** 1.37 · **Profile:** Full, 3 forks, 5 × 1s warmup and measurement per fork, 1 thread, GC profiler.

[Source commit](https://github.com/sjf4j-projects/sjf4j/commit/68490516e274fdb596cfd990d8bc3ee8ba631081) · [GitHub Actions run and raw artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/49062036372) (2026-12-13, attempt 1).

| Group | CPU | Cases |
| --- | ---: | ---: |
| Array | AMD EPYC 7763 | 72 |
| Object | Intel Xeon Platinum 8573C | 72 |
| Apply | AMD EPYC 9V74 | 32 |

GitHub-hosted Ubuntu 24.04 x86-64, 4 logical CPUs per job. All methods in a group share the same runner; groups use separate runners. Ratios are valid within each group, not across CPU models. All 176 cases completed and passed fixture/result verification.

Latency uses the mean of the two fastest fork means (**Best 2 Mean**). Speedup = zjsonpatch latency / SJF4J latency; higher is better. Geometric means weight each size/workload equally and are computed from unrounded per-case ratios. Allocation uses the original untrimmed JMH `gc.alloc.rate.norm` metric (B/op).

#### Diff — summary

| Strategy / input | Array — default | Array — no move/copy | Object — default | Object — no move/copy |
| --- | ---: | ---: | ---: | ---: |
| Indexed Map/List | 4.98× | 3.22× | 4.96× | 2.93× |
| Myers Map/List | 7.03× | 4.55× | 5.30× | 3.13× |
| Indexed JsonNode | 2.22× | 1.44× | 1.85× | 1.09× |
| Myers JsonNode | 1.67× | 1.08× | 2.79× | 1.65× |

Default zjsonpatch may infer move/copy operations; the no move/copy mode provides a closer functional comparison, not an identical algorithm. Map/List comparisons show native OBNT usage; the JsonNode comparisons use the same input representation. Each geometric mean covers 12 cases.

#### Diff — Array

| Size | Workload | Indexed Map/List | Myers Map/List | Indexed JsonNode | Myers JsonNode | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Equal | 1.49× | 1.71× | 3.39× | 3.40× | 1.90× |
| 32 | Insert | 3.02× | 11.15× | 1.37× | 1.96× | 1.41× |
| 32 | Delete | 3.55× | 10.70× | 1.46× | 1.88× | 1.37× |
| 32 | Replace | 13.33× | 10.01× | 2.18× | 1.98× | 1.60× |
| 32 | Reorder | 3.11× | 9.80× | 1.25× | 2.19× | 1.55× |
| 32 | Disjoint | 17.49× | 1.42× | 6.82× | 0.28× | 1.04× |
| 256 | Equal | 0.87× | 1.13× | 3.39× | 3.39× | 2.28× |
| 256 | Insert | 3.16× | 11.51× | 0.99× | 1.23× | 1.67× |
| 256 | Delete | 3.55× | 11.34× | 1.04× | 1.25× | 1.82× |
| 256 | Replace | 11.35× | 12.80× | 1.40× | 1.36× | 1.84× |
| 256 | Reorder | 2.09× | 9.28× | 0.75× | 1.01× | 1.52× |
| 256 | Disjoint | 86.33× | 29.38× | 31.62× | 4.32× | 1.01× |

#### Diff — Object containing an array of objects

| Size | Workload | Indexed Map/List | Myers Map/List | Indexed JsonNode | Myers JsonNode | zjsonpatch no move/copy |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Equal | 1.77× | 2.06× | 2.28× | 2.30× | 2.62× |
| 32 | Insert | 3.38× | 6.89× | 1.08× | 3.18× | 1.73× |
| 32 | Delete | 3.53× | 6.79× | 1.16× | 3.20× | 1.69× |
| 32 | Replace | 9.24× | 7.39× | 1.64× | 2.90× | 1.64× |
| 32 | Reorder | 3.06× | 6.36× | 1.02× | 3.07× | 1.76× |
| 32 | Disjoint | 18.19× | 1.65× | 6.03× | 0.73× | 1.09× |
| 256 | Equal | 1.52× | 1.66× | 2.30× | 2.27× | 2.60× |
| 256 | Insert | 3.22× | 6.41× | 0.99× | 2.93× | 1.65× |
| 256 | Delete | 3.18× | 6.23× | 0.92× | 3.02× | 1.71× |
| 256 | Replace | 8.00× | 8.23× | 1.41× | 3.46× | 1.72× |
| 256 | Reorder | 2.54× | 6.18× | 0.89× | 3.03× | 1.78× |
| 256 | Disjoint | 64.36× | 19.32× | 20.56× | 6.98× | 1.02× |

Both per-case tables use default zjsonpatch as the reference. The last column is the speedup of zjsonpatch with move/copy normalization disabled; divide the other ratios by this value to compare against that mode (see the detailed report for direct ratios).

#### Apply

| Mode | Map/List | Jackson2 JsonNode |
| --- | ---: | ---: |
| In-place | 7.93× | 4.85× |
| Copy | 1.11× | 1.38× |
| Parse + copy | 0.98× | — |

Geometric mean across four cases per mode. Compare only within the same mode: in-place measures a forward/inverse round trip, while copy and parse + copy measure a forward patch on an independent copy.

| Size | Workload | In-place Map/List | In-place JsonNode | Copy Map/List | Copy JsonNode | Parse + copy Map/List |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 32 | Replace | 7.56× | 4.44× | 0.96× | 1.24× | 0.94× |
| 32 | Mixed | 8.50× | 5.64× | 2.12× | 2.33× | 1.39× |
| 256 | Replace | 7.26× | 4.22× | 0.77× | 1.03× | 0.77× |
| 256 | Mixed | 8.47× | 5.26× | 0.97× | 1.23× | 0.92× |

#### Allocation — in-place apply

B/op (lower is better).

| Size | Workload | In-place zjsonpatch | In-place Map/List | In-place JsonNode |
| --- | ---: | ---: | ---: | ---: |
| 32 | Replace | 2,008 | 64 | 64 |
| 32 | Mixed | 13,264 | 936 | 912 |
| 256 | Replace | 2,008 | 64 | 64 |
| 256 | Mixed | 13,259 | 936 | 912 |

SJF4J reduces allocation by approximately 93–97% on these in-place workloads. Full allocation measurements for diff, copy and parse + copy are in the detailed report.

#### Diff output quality

Actual operation count / UTF-8 serialized bytes for 256-element fixtures. Indexed and Myers produce the same output counts and sizes on both SJF4J representations in this suite. Serialization is outside timed diff operations; the serializers may differ in optional/null fields.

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

- On Map/List inputs, Indexed and Myers achieve 4.96–7.03× geometric-mean speedup over default zjsonpatch and 2.93–4.55× over its no move/copy mode.
- On Jackson2 JsonNode inputs, geometric means are 1.67–2.79× over default zjsonpatch and 1.08–1.65× over its no move/copy mode. JsonNode Equal is now a fast path: 3.39× on arrays and 2.28–2.30× on objects, with approximately 40 B/op for both strategies.
- In-place apply is 7.93× (Map/List) and 4.85× (JsonNode), with substantially lower allocation. Copy and parse + copy are near parity overall; some individual cases favor zjsonpatch.
- Myers reduces operation counts for insertions, deletions and reorders. Indexed is the default and performs particularly well on disjoint inputs. Myers is bounded, may fall back to Indexed, and does not guarantee a globally minimal patch. Neither SJF4J strategy infers move/copy operations.
- Eight cases have a slowest/fastest fork-mean spread above 15%; fine-grained comparisons in those cases warrant caution. These are shared-runner measurements, not hardware-independent guarantees.

**[Complete versioned results, allocation, fork spreads and output quality](patch/2026-12-13-v1.5.5-snapshot.md)**
· **[Raw JMH artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/49062036372)**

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
| Array | AMD EPYC 7763 | [2026-12-13](patch/2026-12-13-v1.5.5-snapshot.md) |
| Object | Intel Xeon Platinum 8573C | [2026-12-13](patch/2026-12-13-v1.5.5-snapshot.md) |
| Apply | AMD EPYC 9V74 | [2026-12-13](patch/2026-12-13-v1.5.5-snapshot.md) |

Only reviewed Full runs establish CPU-specific rolling baselines; compare matching groups and CPU models. See [performance policy](PERFORMANCE.md).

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
