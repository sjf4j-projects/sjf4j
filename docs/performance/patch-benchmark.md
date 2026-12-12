# JSON Patch benchmark

Compare SJF4J with zjsonpatch 0.6.4 (Jackson 2 API). This suite does not add production dependencies or measure RFC 7396 merge/Indexed Merge; those have different semantics.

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
