# Suite 2 — Fabien Users: Full benchmark details

This benchmark compares **RFC 6902 JSON Patch generation (Diff)** and
**execution (Apply)** in SJF4J and zjsonpatch. It does not benchmark RFC 7396
JSON Merge Patch or SJF4J indexed deep merge.

The current public suite is **Suite 2 — Fabien Users**: one representative,
nested object model at nominal 10 KB and 100 KB sizes. It replaces the former
synthetic Array/Object matrix as the default benchmark.

> **Current published baseline: Suite 2 Full (GitHub Actions run 49136456816).**
> The tables show raw latency, allocation, and speedup ratios. Full latency is
> the Best 2 Mean of three independent fork means; the raw artifacts retain all
> fork measurements for inspection.

This document contains the complete Suite 2 result set, including both input
sizes, both Apply modes, fixture details, algorithm semantics, output quality,
and the measurement environment. The concise 100 KB summary is published in
[patch-benchmark.md](../patch-benchmark.md).

## 1. Comparison scope — read this first

The two groups intentionally use different comparison matrices.

### Apply: three input paths

| Implementation | Input representation | Comparison meaning |
| --- | --- | --- |
| SJF4J Map/List | Java `Map` / `List` | SJF4J's ordinary Java-object path |
| SJF4J JsonNode | Jackson 2 `JsonNode` | Same representation as zjsonpatch |
| zjsonpatch | Jackson 2 `JsonNode` | zjsonpatch's native API |

**Apply therefore contains one like-for-like JsonNode comparison** (SJF4J
JsonNode vs zjsonpatch), plus the SJF4J Map/List path as an additional
representation comparison.

There is no Map/List-to-JsonNode conversion. The fixture serializes the
logical Source and Target to JSON bytes, then independently parses those bytes
as Java Map/List and Jackson 2 JsonNode during JMH setup. Parsing and fixture
construction are outside the timed methods. zjsonpatch receives JsonNode
because its public API accepts JsonNode, not Map/List.

### Diff: four algorithm variants

| Implementation | Input representation | Array algorithm / post-processing |
| --- | --- | --- |
| SJF4J Indexed | Java Map/List | Indexed comparison |
| SJF4J Myers | Java Map/List | Bounded Myers; may fall back to Indexed |
| zjsonpatch Default | Jackson 2 `JsonNode` | LCS-based comparison + Move/Copy normalization |
| zjsonpatch No Move/Copy | Jackson 2 `JsonNode` | Same LCS-based comparison; normalization disabled |

**Diff is not a same-representation comparison:** SJF4J receives Map/List,
while zjsonpatch receives Jackson 2 JsonNode. Both represent the same logical
Source and Target documents, prepared independently from the same JSON bytes
outside measurement. No conversion occurs in the timed methods.

The SJF4J JsonNode Diff variants are deliberately not part of this four-case
matrix. This is an end-to-end comparison of SJF4J's selected Map/List path
against zjsonpatch's native JsonNode API, not a controlled comparison with
identical in-memory node representations. Do not describe it as Map/List vs
Map/List or JsonNode vs JsonNode.

zjsonpatch Default and No Move/Copy are **not different array algorithms**.
Both use the same LCS-based comparison. The second mode only disables the
post-processing that factors Remove/Add operations into Move/Copy operations.

### Case count

| Group | Implementations / modes | Sizes | Cases |
| --- | --- | --- | ---: |
| Apply | In-place round-trip and copy: SJF4J Map/List, SJF4J JsonNode, zjsonpatch JsonNode | 10 KB, 100 KB | 12 |
| Diff | SJF4J Indexed, SJF4J Myers, zjsonpatch Default, zjsonpatch No Move/Copy | 10 KB, 100 KB | 8 |
| **Total** | | | **20** |

## 2. Fixture

Suite 2 reuses the [Fabien Users generator](../../../sjf4j-testbench/src/main/java/org/sjf4j/testbench/model/fabien/FabienDataGenerator.java)
used by the Binding benchmarks. The generator is deterministic with seed
`12345`; 10 KB and 100 KB are nominal target sizes, not exact byte sizes.

The same logical Source and Target are used by every implementation. The
fixture applies a mixed set of changes: scalar replacement, property removal
and addition, nested friend modification and copy, tag insertion and removal,
user deletion and movement, and a new user.

The actual byte lengths and explicit patch sizes recorded by the Full
baseline run are:

| Nominal size | Source bytes | Target bytes | Forward patch operations | Forward + inverse operations |
| ---: | ---: | ---: | ---: | ---: |
| 10 KB | 10,197 | 9,947 | 11 | 21 |
| 100 KB | 101,679 | 101,907 | 11 | 21 |

Source and Target are prepared before measurement. For each document, Map/List
and Jackson 2 JsonNode are independently parsed from the corresponding JSON
bytes. The benchmark never converts one in-memory representation into the
other.

## 3. Apply

Apply measures execution of a prebuilt RFC 6902 patch. Patch parsing, document
parsing, fixture construction, and correctness verification are excluded.

There are two distinct modes:

- **In-place round-trip:** one JMH invocation applies the 11-operation forward
  patch and its inverse, for 21 operations total, mutating and restoring the
  same source object. This is a complete round-trip measurement, not the cost
  of one individual RFC 6902 operation.
- **Copy apply:** one JMH invocation applies the 11-operation forward patch
  and returns a copy, leaving the source unchanged.

The same explicit operation sequence is used for all three implementations.
SJF4J Map/List uses Java Map/List; SJF4J JsonNode and zjsonpatch both use
Jackson 2 JsonNode.

### Full baseline results — Apply

Latency is raw JMH `ns/op`; allocation is `B/op`. The three input
paths are shown together in one table. Speedup is reported only for the
like-for-like **SJF4J JsonNode vs zjsonpatch JsonNode** comparison, within the
same mode and size. Map/List rows show `—`: zjsonpatch has no Map/List API,
so a cross-representation speedup would be misleading.

| Size | Mode | Implementation | Input | ns/op | Speedup vs zjsonpatch | B/op |
| ---: | --- | --- | --- | ---: | ---: | ---: |
| 10 KB | In-place round-trip | SJF4J | Map/List | 2,109.3 | — | 1,536.0 |
| 10 KB | In-place round-trip | SJF4J | JsonNode | 3,778.3 | 8.199× | 1,512.0 |
| 10 KB | In-place round-trip | zjsonpatch | JsonNode | 30,978.5 | 1.000× | 73,528.2 |
| 100 KB | In-place round-trip | SJF4J | Map/List | 2,209.9 | — | 1,536.0 |
| 100 KB | In-place round-trip | SJF4J | JsonNode | 3,882.3 | 7.944× | 1,512.0 |
| 100 KB | In-place round-trip | zjsonpatch | JsonNode | 30,839.6 | 1.000× | 70,296.2 |
| 10 KB | Copy apply | SJF4J | Map/List | 13,965.2 | — | 50,720.1 |
| 10 KB | Copy apply | SJF4J | JsonNode | 11,422.6 | 2.142× | 40,824.1 |
| 10 KB | Copy apply | zjsonpatch | JsonNode | 24,462.6 | 1.000× | 76,008.2 |
| 100 KB | Copy apply | SJF4J | Map/List | 110,252.5 | — | 431,624.8 |
| 100 KB | Copy apply | SJF4J | JsonNode | 89,237.4 | 1.153× | 338,664.6 |
| 100 KB | Copy apply | zjsonpatch | JsonNode | 102,862.2 | 1.000× | 373,814.1 |

All three paths remain together in this table so their raw latency and
allocation can be inspected side by side. Only the two JsonNode rows support a
cross-library speedup ratio. The Map/List measurements are reported as raw
results, without a speedup claim against zjsonpatch.

## 4. Diff

Diff measures patch construction only. Source and Target are already present
in memory; parsing, patch application, patch serialization, and correctness
verification are outside the timed methods.

The four variants have these semantics:

- **SJF4J Indexed:** indexed array comparison over Map/List.
- **SJF4J Myers:** bounded Myers array comparison over Map/List, with Indexed
  fallback when the configured bound is exceeded.
- **zjsonpatch Default:** zjsonpatch's LCS-based comparison on JsonNode,
  followed by Move/Copy normalization.
- **zjsonpatch No Move/Copy:** the same zjsonpatch LCS-based comparison, with
  Move/Copy normalization disabled.

Both SJF4J algorithms use Map/List, and both zjsonpatch modes use JsonNode.
The table reports speedups only within each matching representation:
- `vs SJF4J Indexed (Map/List)`: Myers relative to Indexed.
- `vs zjsonpatch Default (JsonNode)`: No Move/Copy relative to Default.

A dash means the comparison would cross the Map/List / JsonNode boundary and
is intentionally not calculated. These ratios compare variants within each
implementation's own data model; they are not cross-library speedup claims.

### Full baseline results — Diff

| Size | Implementation | Input | ns/op | vs SJF4J Indexed (Map/List) | vs zjsonpatch Default (JsonNode) | B/op |
| ---: | --- | --- | ---: | ---: | ---: | ---: |
| 10 KB | SJF4J Indexed | Map/List | 26,446.8 | 1.000× | — | 69,048.2 |
| 10 KB | SJF4J Myers | Map/List | 25,996.4 | 1.017× | — | 39,336.2 |
| 10 KB | zjsonpatch Default | JsonNode | 332,803.9 | — | 1.000× | 681,946.4 |
| 10 KB | zjsonpatch No Move/Copy | JsonNode | 238,928.5 | — | 1.393× | 571,793.7 |
| 100 KB | SJF4J Indexed | Map/List | 273,457.9 | 1.000× | — | 699,569.9 |
| 100 KB | SJF4J Myers | Map/List | 111,089.9 | 2.462× | — | 105,856.8 |
| 100 KB | zjsonpatch Default | JsonNode | 561,546.1 | — | 1.000× | 821,388.0 |
| 100 KB | zjsonpatch No Move/Copy | JsonNode | 354,396.6 | — | 1.585× | 315,962.5 |

### Diff output quality

Operation count and serialized patch size are measured outside the timed
region. Byte counts are the actual output from each implementation's
serializer; this is not a normalized cross-library serialization format.

| Size | Implementation | Operations | UTF-8 bytes |
| ---: | --- | ---: | ---: |
| 10 KB | SJF4J Indexed | 426 | 35,825 |
| 10 KB | SJF4J Myers | 80 | 11,065 |
| 10 KB | zjsonpatch Default | 192 | 15,453 |
| 10 KB | zjsonpatch No Move/Copy | 233 | 22,105 |
| 100 KB | SJF4J Indexed | 4,417 | 373,352 |
| 100 KB | SJF4J Myers | 133 | 12,779 |
| 100 KB | zjsonpatch Default | 123 | 10,393 |
| 100 KB | zjsonpatch No Move/Copy | 133 | 13,187 |

## 5. Measurement environment and interpretation

The published baseline comes from [GitHub Actions run 49136456816](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816),
dispatched from `main` at commit `d1f743e` (the merge commit for PR #674).
The run completed successfully with all 20 cases verified.

Raw JMH results and runner diagnostics are preserved in the artifacts:
- [Diff artifact — raw JSON, JMH log, report, runner details](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16685473175)
- [Apply artifact — raw JSON, JMH log, report, runner details](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16686360378)

Both jobs used GitHub-hosted Ubuntu 24.04, Temurin JDK 25.0.5.1, JMH 1.37,
Jackson Databind 2.22.4, and zjsonpatch 0.6.4. The jobs ran on different
hardware profiles:

| Group | CPU | vCPU |
| --- | --- | ---: |
| Diff | Intel Xeon Platinum 8573C | 4 |
| Apply | AMD EPYC 7763 | 4 |

| Profile | Forks | Warmup | Measurement | GC profiler | Purpose |
| --- | ---: | --- | --- | --- | --- |
| Smoke | 0 | None | 1 × 50 ms | No | Correctness and harness validation |
| Quick | 1 | 2 × 200 ms | 2 × 200 ms | Yes | Diagnostic only |
| Full | 3 | 5 × 1 s | 5 × 1 s | Yes | Performance baseline |

Full latency uses the mean of the two fastest independent fork means (Best 2
Mean). The raw artifacts retain all three forks and all five measurement
iterations per fork. Allocation is the untrimmed JMH GC `B/op` metric, not a
Best 2 Mean value.

Fork-to-fork spread is generally small, but the Map/List Apply cases at 100 KB
show more variation (about 19.7% for in-place round-trip and 14.0% for copy
apply, measured as max-minus-min fork mean divided by the three-fork mean).
The 100 KB Map/List Apply cases show more fork-to-fork variation than the
other cases. The raw JMH artifacts linked above retain all three fork results
for independent inspection. No Map/List-versus-JsonNode speedup is calculated.

Diff and Apply run as separate GitHub Actions jobs on different CPU models.
Speedup ratios are meaningful within each group and size; do not compare
absolute Diff latency against Apply latency.

The former synthetic Array/Object benchmark is retained as a historical
diagnostic only: [Suite 1 Full results (2026-12-13)](2026-12-13-v1.5.5-snapshot.md).

## 6. Run locally or in CI

```bash
bash scripts/benchmark-patch.sh smoke
bash scripts/benchmark-patch.sh quick diff
bash scripts/benchmark-patch.sh quick apply
bash scripts/benchmark-patch.sh full all
```

[Patch Benchmark workflow](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml)
runs Diff and Apply in parallel on JDK 25.

Implementation sources:
- [FabienPatchFixtures](../../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchFixtures.java)
- [FabienPatchDiffComparisonBenchmark](../../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchDiffComparisonBenchmark.java)
- [FabienPatchApplyComparisonBenchmark](../../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchApplyComparisonBenchmark.java)
- [Benchmark report generator](../../../scripts/analyze-patch-benchmark.py)
