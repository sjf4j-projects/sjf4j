# JSON Patch performance baseline

SJF4J versus **zjsonpatch** for RFC 6902 JSON Patch generation and execution.
SJF4J supports Java Map/List and Jackson2 JsonNode inputs, with Indexed and
bounded Myers diff strategies. Suite 2 uses the same Fabien Users JSON model as Binding. It does not measure RFC 7396 JSON Merge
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

zjsonpatch accepts Jackson2 JsonNode inputs.

## Suite 2 — Fabien Users

The public benchmark reuses the [Binding fixture generator](../../sjf4j-testbench/src/main/java/org/sjf4j/testbench/model/fabien/FabienDataGenerator.java)
with seed 12345 and nominal 10/100 KB sizes. Actual serialized byte lengths
are reported; the generator estimates size rather than guaranteeing exact
byte lengths.

The same deterministic Source/Target pair and explicit RFC 6902 patch are
shared by both groups. Changes cover scalar replacement, property removal
and addition, nested friend modification/copy, tag insertion/removal, user
deletion/movement and a new user. The expected Target is independently
constructed using Jackson tree edits. Map/List and Jackson2 JsonNode documents
are independently parsed from the same JSON outside measurement.

| Group | Sizes (KB) | Implementations / modes | Cases |
| --- | --- | --- | ---: |
| Apply | 10, 100 | In-place and copy: SJF4J Map, SJF4J JsonNode, zjsonpatch | 12 |
| Diff | 10, 100 | SJF4J Indexed, SJF4J Myers, zjsonpatch Default, zjsonpatch No Move/Copy | 8 |
| **Total** | | | **20** |

## Apply

Apply uses the same explicit operations for every implementation (test, add,
remove, replace, move, copy). In-place applies the forward patch plus inverse
edits as one measured round trip, with repeated restoration verified during
setup. One JMH operation means a complete round trip, not one individual
operation. Copy applies the forward patch once and preserves the source.
Patch parsing and document parsing are excluded from measurement.

SJF4J prebuilds typed pointers; zjsonpatch interprets its native patch tree.
Compare ratios only within the same mode and runner, not across modes or CPU
models. Report latency, speedup versus the matching zjsonpatch mode and B/op.

## Diff

Diff measures patch construction, not parsing or serialization. Setup verifies
that generated patches reproduce the target without changing either input.
The Diff matrix intentionally has four comparison variants:

| Variant | Input representation | Array comparison / post-processing |
| --- | --- | --- |
| SJF4J Indexed | Java Map/List | Indexed comparison |
| SJF4J Myers | Java Map/List | Bounded Myers; may fall back to Indexed |
| zjsonpatch Default | Jackson2 JsonNode | LCS, then Move/Copy normalization |
| zjsonpatch No Move/Copy | Jackson2 JsonNode | Same LCS; Move/Copy normalization disabled |

zjsonpatch's public Diff API accepts Jackson `JsonNode` inputs; it has no
direct `Map/List` overload. Applications starting with Java maps/lists must
convert them to `JsonNode` first (for example, with Jackson
`ObjectMapper.valueToTree`). The benchmark prepares both representations from
the same logical Source/Target during setup, outside the timed region.

The two zjsonpatch rows are **not two different array algorithms**. They use
the same LCS implementation; the difference is whether the generated Remove/Add
operations are post-processed into Move/Copy operations. SJF4J does not perform
that Move/Copy inference. We retain both zjsonpatch modes to show the cost and
output-quality effect of that post-processing.

SJF4J JsonNode Diff cases are intentionally excluded: this suite compares the
normal Map/List path in SJF4J against zjsonpatch using the JsonNode input model
required by its public API. This is an end-to-end library comparison using each
library's available data model, not a controlled comparison with identical
in-memory node representations. Conversion and document parsing are excluded
from the timed region. Apply continues to include both SJF4J Map/List and
JsonNode paths.

Report latency and speedup against both zjsonpatch modes, allocation (B/op),
operation count and actual serialized UTF-8 patch bytes. Operation count and
bytes measure output quality outside the timed region; serializers are not
normalized.

## JVM — Temurin JDK 25

A new Full baseline is pending. Suite 2 results must not be compared as
controlled A/B measurements against the previous synthetic suite.

### Historical diagnostic suite

The former Array/Object workloads remain available as standalone JMH
diagnostics, but are excluded from the default script and CI matrix.
[Latest suite 1 results (2026-12-13, 176 cases)](patch/2026-12-13-v1.5.5-snapshot.md)
· [Original suite 1 overview](https://github.com/sjf4j-projects/sjf4j/blob/82cdf162e79a9e9df3ce3a91a772e72c4730ceac/docs/performance/patch-benchmark.md).

## Execute

```bash
bash scripts/benchmark-patch.sh smoke
bash scripts/benchmark-patch.sh quick diff
bash scripts/benchmark-patch.sh full all
```

[Patch Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml)
builds one JMH jar and runs diff and apply in parallel, both on PRs and manual runs.

| JMH setting | Smoke | Quick | Full |
| --- | --- | --- | --- |
| Forks | 0 | 1 | 3 |
| Warmup | 0 | 2 × 200ms | 5 × 1s |
| Measurement | 1 × 50ms | 2 × 200ms | 5 × 1s |
| GC profiler | No | Yes | Yes |

Smoke verifies correctness only. Quick is diagnostic. Full uses Best 2 Mean
of three independent fork means; GC allocation is the untrimmed JMH metric.
Only reviewed Full runs establish CPU-specific rolling baselines.
See [performance policy](PERFORMANCE.md).

The suite retains JMH JSON, logs, runner metadata, resolved dependencies and
generated reports in its Actions artifacts. See
[FabienPatchDiffComparisonBenchmark](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchDiffComparisonBenchmark.java)
and [FabienPatchApplyComparisonBenchmark](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchApplyComparisonBenchmark.java).
