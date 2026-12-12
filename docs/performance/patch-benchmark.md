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

SJF4J examples use the current public API. zjsonpatch accepts Jackson2 JsonNode inputs.

## JVM — Temurin JDK 25

### Results — v1.5.5-SNAPSHOT (2026-12-12, post-#663)

**SJF4J:** `v1.5.5-SNAPSHOT` · **JDK:** Temurin 25.0.5.1+2 · **JMH:** 1.37 · **Profile:** Full, 3 forks, 5 × 1s warmup and measurement per fork, 1 thread, GC profiler.

[Source commit](https://github.com/sjf4j-projects/sjf4j/commit/474affb2c70019204c494614a55e61c6843edb93) · [GitHub Actions run and raw artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/48967971280) (2026-12-12, attempt 1). This run uses the `main` commit after [PR #663](https://github.com/sjf4j-projects/sjf4j/pull/663).

| Group | CPU | Cases |
| --- | --- | ---: |
| Array | AMD EPYC 9V74 80-Core Processor | 72 |
| Object | Intel Xeon 6975P-C | 72 |
| Apply | Intel Xeon 6975P-C | 32 |

GitHub-hosted Ubuntu 24.04 x86-64, 4 logical CPUs per job. All 176 cases passed fixture/result verification. Each group uses a separate runner; ratios are valid within a group, not across CPU models.

Speedup = zjsonpatch latency / SJF4J latency; higher is better. The no move/copy column compares with zjsonpatch after disabling move/copy normalization. Geometric means cover 12 cases per diff group and use unrounded Best 2 Mean ratios.

#### Diff — summary

| Strategy / input | Array — default | Array — no move/copy | Object — default | Object — no move/copy |
| --- | ---: | ---: | ---: | ---: |
| Indexed Map/List | 5.10× | 3.26× | 4.77× | 2.86× |
| Myers Map/List | 7.16× | 4.58× | 5.32× | 3.19× |
| Indexed JsonNode | 0.98× | 0.63× | 0.98× | 0.59× |
| Myers JsonNode | 1.02× | 0.66× | 2.40× | 1.44× |

#### Apply — summary

| Mode | Map/List | Jackson2 JsonNode |
| --- | ---: | ---: |
| In-place | 9.00× | 5.10× |
| Copy | 1.06× | 1.37× |
| Parse + copy | 0.96× | — |

#### Findings

- **Map/List diff:** Indexed and Myers remain substantially faster than default zjsonpatch. Myers leads on insert/delete/reorder because it emits compact operations.
- **JsonNode diff:** Indexed remains around parity with default zjsonpatch and trails the no-move/copy baseline. Array Myers is also near parity; Object Myers reaches 2.40× over default and 1.44× over no-move/copy.
- **Patch quality:** At 256 elements, Indexed emits 172/171/256 operations for Array insert/delete/reorder and 343/341/512 for Object. Myers emits 1/1/2 respectively.
- **Apply:** In-place remains the strongest result (9.00× Map/List, 5.10× JsonNode) with much lower allocation. Copy is close to parity; parse + copy Map/List is slightly slower than zjsonpatch.
- **Cross-run caution:** All three groups use different CPU models from the previous snapshot. Treat these as the latest within-run baselines; do not infer cross-run regressions or gains from absolute latency.

**[Complete per-case results, fork means, allocation and output quality](patch/2026-12-12-v1.5.5-snapshot.md)** · **[Raw JMH artifacts](https://github.com/sjf4j-projects/sjf4j/actions/runs/48967971280)**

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
| --- | --- | --- |
| Array | AMD EPYC 9V74 80-Core Processor | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |
| Object | Intel Xeon 6975P-C | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |
| Apply | Intel Xeon 6975P-C | [2026-12-12](patch/2026-12-12-v1.5.5-snapshot.md) |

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
