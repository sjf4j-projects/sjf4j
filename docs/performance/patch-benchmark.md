# JSON Patch benchmark

This benchmark compares **RFC 6902 JSON Patch generation (Diff)** and
**execution (Apply)** in SJF4J and zjsonpatch. It does not benchmark RFC 7396
JSON Merge Patch or SJF4J indexed deep merge.

The current public suite is **Suite 2 — Fabien Users**: one representative,
nested object model at nominal 10 KB and 100 KB sizes. It replaces the former
synthetic Array/Object matrix as the default benchmark.

> **Latest published numbers below are from a Quick run, not a Full baseline.**
> Raw latency and allocation values are included so the measurements can be
> inspected directly. Quick is diagnostic only; run Full before drawing stable
> performance conclusions.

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

Suite 2 reuses the [Fabien Users generator](../../sjf4j-testbench/src/main/java/org/sjf4j/testbench/model/fabien/FabienDataGenerator.java)
used by the Binding benchmarks. The generator is deterministic with seed
`12345`; 10 KB and 100 KB are nominal target sizes, not exact byte sizes.

The same logical Source and Target are used by every implementation. The
fixture applies a mixed set of changes: scalar replacement, property removal
and addition, nested friend modification and copy, tag insertion and removal,
user deletion and movement, and a new user.

The actual byte lengths and explicit patch sizes recorded by the latest Quick
run are:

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

### Latest Quick results — Apply

Latency is raw JMH `ns/op`; allocation is `B/op`. Speedup is
`zjsonpatch ns/op ÷ implementation ns/op` within the same mode and size.
Values above 1.0× are faster than zjsonpatch; values below 1.0× are slower.

| Size | Mode | Implementation | Input | ns/op | Speedup vs zjsonpatch | B/op |
| ---: | --- | --- | --- | ---: | ---: | ---: |
| 10 KB | In-place round-trip | SJF4J | Map/List | 2,224.181 | 19.814× | 1,536.078 |
| 10 KB | In-place round-trip | SJF4J | JsonNode | 3,982.856 | 11.065× | 1,512.141 |
| 10 KB | In-place round-trip | zjsonpatch | JsonNode | 44,070.365 | 1.000× | 74,209.985 |
| 100 KB | In-place round-trip | SJF4J | Map/List | 2,324.668 | 20.850× | 1,536.082 |
| 100 KB | In-place round-trip | SJF4J | JsonNode | 3,930.237 | 12.333× | 1,512.140 |
| 100 KB | In-place round-trip | zjsonpatch | JsonNode | 48,470.122 | 1.000× | 70,909.439 |
| 10 KB | Copy apply | SJF4J | Map/List | 18,372.245 | 2.378× | 50,720.648 |
| 10 KB | Copy apply | SJF4J | JsonNode | 16,245.747 | 2.689× | 40,824.571 |
| 10 KB | Copy apply | zjsonpatch | JsonNode | 43,681.396 | 1.000× | 76,534.651 |
| 100 KB | Copy apply | SJF4J | Map/List | 158,913.443 | 0.902× | 431,629.574 |
| 100 KB | Copy apply | SJF4J | JsonNode | 134,644.379 | 1.065× | 338,668.768 |
| 100 KB | Copy apply | zjsonpatch | JsonNode | 143,397.844 | 1.000× | 374,373.211 |

The Map/List vs zjsonpatch rows are cross-representation comparisons. For a
same-representation Apply comparison, compare **SJF4J JsonNode** with
**zjsonpatch JsonNode**.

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

The speedup columns use each zjsonpatch mode as a separate baseline:
`zjsonpatch mode ns/op ÷ implementation ns/op`. Values above 1.0× are faster
than that baseline.

### Latest Quick results — Diff

| Size | Implementation | Input | ns/op | vs zjsonpatch Default | vs zjsonpatch No Move/Copy | B/op |
| ---: | --- | --- | ---: | ---: | ---: | ---: |
| 10 KB | SJF4J Indexed | Map/List | 27,275.618 | 16.987× | 9.011× | 69,048.958 |
| 10 KB | SJF4J Myers | Map/List | 24,978.408 | 18.550× | 9.840× | 42,720.877 |
| 10 KB | zjsonpatch Default | JsonNode | 463,338.313 | 1.000× | 0.530× | 683,439.285 |
| 10 KB | zjsonpatch No Move/Copy | JsonNode | 245,790.752 | 1.885× | 1.000× | 571,872.858 |
| 100 KB | SJF4J Indexed | Map/List | 283,251.495 | 2.467× | 1.253× | 699,577.978 |
| 100 KB | SJF4J Myers | Map/List | 107,616.650 | 6.492× | 3.299× | 76,051.828 |
| 100 KB | zjsonpatch Default | JsonNode | 698,691.641 | 1.000× | 0.508× | 821,617.436 |
| 100 KB | zjsonpatch No Move/Copy | JsonNode | 354,977.015 | 1.968× | 1.000× | 316,020.628 |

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

The latest published numbers are from [GitHub Actions run 49115346174](https://github.com/sjf4j-projects/sjf4j/actions/runs/49115346174),
on GitHub-hosted Ubuntu 24.04.5 with Temurin JDK 25.0.5, JMH 1.37,
Jackson Databind 2.22.4, and zjsonpatch 0.6.4.

| Profile | Forks | Warmup | Measurement | GC profiler | Purpose |
| --- | ---: | --- | --- | --- | --- |
| Smoke | 0 | None | 1 × 50 ms | No | Correctness and harness validation |
| Quick | 1 | 2 × 200 ms | 2 × 200 ms | Yes | Diagnostic only |
| Full | 3 | 5 × 1 s | 5 × 1 s | Yes | Performance baseline |

Quick results above are useful for inspecting the raw measurements and
comparison shape, but they are **not a stable baseline**. Full uses the mean
of the two fastest independent fork means (Best 2 Mean); allocation remains
the untrimmed JMH GC `B/op` metric. The Suite 2 Full run is still pending.
Do not compare Suite 2 Quick values with the former synthetic Suite 1 Full
results.

Diff and Apply run as separate GitHub Actions jobs. Implementations within
one group share a runner, so speedup ratios are meaningful within that group
and size. Do not compare absolute Diff latency against Apply latency or
assume the two groups ran on the same physical CPU.

The former synthetic Array/Object benchmark is retained as a historical
diagnostic only: [Suite 1 Full results (2026-12-13)](patch/2026-12-13-v1.5.5-snapshot.md).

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
- [FabienPatchFixtures](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchFixtures.java)
- [FabienPatchDiffComparisonBenchmark](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchDiffComparisonBenchmark.java)
- [FabienPatchApplyComparisonBenchmark](../../sjf4j-testbench/src/jmh/java/org/sjf4j/testbench/patch/FabienPatchApplyComparisonBenchmark.java)
- [Benchmark report generator](../../scripts/analyze-patch-benchmark.py)
