# JSON Patch benchmark

Compare SJF4J with zjsonpatch 0.6.4 (Jackson 2 API). This suite does not add production dependencies or measure RFC 7396 merge/Indexed Merge; those have different semantics.

## Code examples

```java
JsonPatch patch = Patches.diff(source, target);
JsonPatch compact = Patches.diff(source, target, Patches.DiffStrategy.MYERS);
Object copied = compact.copyApply(source);
Object result = patch.apply(source);
```

The examples use the current public API. Historical benchmark runs may use
older method names; the measured operations and strategies are unchanged.

## Groups and fixtures

| Group | Sizes (elements) | Workloads | Implementations | Cases |
| --- | --- | --- | --- | ---: |
| Diff array | 32, 256 | equal, insert, delete, replace, reorder, disjoint | Indexed/Map, Myers/Map, Indexed/JsonNode, Myers/JsonNode, zjsonpatch default and no move/copy normalization | 72 |
| Diff object | 32, 256 | same, with object elements in an object containing an array | same | 72 |
| Apply | 32, 256 | replace, mixed RFC 6902 operations | in-place and copy: SJF4J Map, SJF4J JsonNode, zjsonpatch; parse + copy: SJF4J Map, zjsonpatch | 32 |

Inputs are deterministic and semantically identical across representations. Diff measures construction of the library's patch representation, not JSON parsing or output serialization. Setup validates each generated patch by applying it and checks input preservation. Operation counts and UTF-8 patch bytes are collected outside measurement; the actual library serializers may differ in omitted/null members, so bytes are not normalized. Default zjsonpatch can infer move/copy; its no-normalization mode provides a closer comparison to SJF4J, which does not infer them. Bounded Myers may fall back to Indexed on disjoint inputs.

Apply uses the same explicit RFC operations for each implementation. The in-place patch includes inverse operations, so every invocation starts and ends with the same semantic input; one op in JMH means a complete patch round trip, not one JSON Patch operation. Copy methods apply the forward patch and leave the source unchanged. Compare only within the same mode; in-place and copy are not the same work. No root replacement in the in-place group because zjsonpatch cannot replace a native root in place. Setup prepares native payloads for SJF4J JsonNode writes; raw Java scalars are not implicitly converted. SJF4J prebuilds typed operations and pointers; zjsonpatch prebuilds its native patch tree and interprets it during apply. Parse + copy separately includes patch JSON parsing and validation/execution with the same Jackson 2 backend. Document parsing remains outside measurement.

Same JsonNode cases isolate the representation choice; Map/List cases show native OBNT usage, not a same-representation algorithm comparison. No comparison against Jackson 3 in this first matrix.

## Run

```shell
bash scripts/benchmark-patch.sh smoke
bash scripts/benchmark-patch.sh quick array
bash scripts/benchmark-patch.sh full all
```

GitHub Actions: [Patch Benchmark (JDK 25)](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml). Build one JMH jar and run array, object and apply in parallel; all comparable cases within each group run on the same Ubuntu 24.04 runner.

- Smoke: all 176 cases, correctness only.
- Quick: one fork, 2 x 200ms warmup and measurement, GC profiler.
- Full: three forks, 5 x 1s warmup and measurement, GC profiler; Best 2 Mean per case.
- Report zjsonpatch / SJF4J latency ratios (higher is better), allocation, diff operation count and UTF-8 bytes. Original JMH samples, logs, runner metadata and resolved dependencies are retained.
- Only Full can establish a CPU-specific baseline after review; do not compare different CPU models directly.

## CPU baseline index

No accepted Full baseline yet.

## External-node diff follow-up (2026-12-12)

[Quick A/B #48940544894](https://github.com/sjf4j-projects/sjf4j/actions/runs/48940544894):
baseline `b4a99d9`, candidate `125c8f1`, Temurin 25.0.5.1, two forks,
2 × 200ms warmup and measurement. Array: AMD EPYC 7763; Object: Intel Xeon
6973P-C. 32 cases per shape, same-runner A/B, no cross-CPU comparison.

| Strategy / representation | Array B/C geomean | Object B/C geomean |
| --- | ---: | ---: |
| Indexed Map | 1.072x | 1.111x |
| Indexed JsonNode | 1.178x | 1.280x |
| Myers Map | 0.974x | 1.001x |
| Myers JsonNode | 1.010x | 1.037x |

Ratios use the original two-fork JMH mean. Higher is better; Quick is not a
Full baseline. At 256 elements, Indexed Map Equal allocation drops from
6,184 to 40 B/op; Indexed Map Replace from 6,376 to 256 B/op; Indexed
JsonNode Object Replace from 35,286 to 8,616 B/op. Core jar +1,219 bytes (+0.25%).

Tradeoffs: Myers Map Array 32 Insert 0.816x (one slow candidate fork:
420 vs 570 ns/op fork means); Indexed Map Array 256 Disjoint 0.926x;
Myers Map Array 256 Disjoint 0.933x; Myers Map Object 32 Replace 0.939x.
Myers Map Object 256 Disjoint allocation increases from 129,155 to
154,871 B/op (+19.9%). No further JIT-specific tuning in this PR.
The adapter and path changes were measured together, not individually.
Retain the candidate for its Indexed and allocation benefits; revisit
these cases in the next Full suite.

The independent `PatchDeepCopyBenchmark` in the Object job also compared
SJF4J Map/List, SJF4J JsonNode and Jackson native deepCopy (32/256 elements).
Relative to Jackson native, SJF4J Map/List achieved 0.79x/0.84x and SJF4J
JsonNode 1.00x/1.06x. Allocation was identical for the two JsonNode methods
(8,376/64,824 B/op). Map/List allocated 9,912/77,112 B/op. This comparison
does not isolate container representation cost from framework traversal.
Pure DeepCopy retains diagnostic PathSegment tracking.
