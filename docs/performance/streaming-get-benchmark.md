# Streaming Get benchmark

End-to-end JSON Pointer Get comparison, using Jackson 2 throughout.
The cross-backend suite remains [Streaming Navigator Backends](streaming-navigator-benchmark.md).

All three implementations receive identical String documents (10 and 1024 KiB,
selected branch at head/tail). Mappers, ObjectReaders, JsonPointers and
generated instances are prepared before timing. Scalar returns String;
POJO returns the same User record.

| Group | POJO JSON Pointer | Scalar suffix |
|---|---|---|
| Simple | `/users/2` | `/name` |
| Nested | `/departments/3/teams/2/members/5/profile` | `/name` |

Nested includes nonmatching siblings before and after the selected branch
at all array levels. Both groups select the same User value and share the
padding builder. Head/Tail changes only the placement of root padding.

- Jackson Tree: `mapper.readTree(input).at(pointer)`, then `textValue()`
  for Scalar or `mapper.treeToValue(node, User.class)` for POJO.
- Jackson Reader: cached `mapper.readerFor(type).at(pointer)` followed by
  `reader.readValue(input)`; explicitly disable `FAIL_ON_TRAILING_TOKENS`.
- SJF4J: `@GetByPath(pointer)`, generated Portable Streaming Navigator with
  Jackson2 backend and default `fullScan=false`.

Tree builds the whole document tree; this is an end-to-end baseline, not
lookup on a prebuilt tree. Reader and SJF4J can stop at the target without
materializing the rest. Reader is the like-for-like streaming reference;
Tree comparisons measure the benefit of avoiding whole-tree materialization,
not merely compilation. Fixtures have unique members and an existing target
of the declared type; suffix, missing-target and coercion semantics may differ.
Trial setup checks all outputs. 48 cases report raw latency, allocation,
and ratios to each reference separately. Quick is diagnostic; raw JMH JSON
and runner metadata are retained.

[Workflow](../../.github/workflows/streaming-get-benchmark.yml)

The PR-only tail diagnostic repeats the 1 MiB tail scalar and POJO streaming
cases with seven independent forks and reports every fork mean. It is separate
from the 48-case benchmark and does not replace the Full baseline.
