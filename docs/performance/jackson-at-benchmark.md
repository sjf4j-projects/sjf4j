# Jackson at benchmark

End-to-end streaming query comparison. The cross-backend suite remains
[Streaming Navigator](streaming-navigator-benchmark.md), including full
document scans and whole-document binding baselines.

Both Jackson 2 and 3 receive identical String documents from the streaming
fixture (10/100/1024 KiB, selected users at head/tail). ObjectReaders and
generated instances are prepared before timing. Scalar returns String;
POJO returns the same User record.

| Group | POJO JSONPath | Scalar suffix | JSON Pointer |
|---|---|---|---|
| Simple | `$.users[2]` | `.name` | `/users/2` |
| Nested | `$.departments[3].teams[2].members[5].profile` | `.name` | `/departments/3/teams/2/members/5/profile` |

Nested includes nonmatching siblings before and after the selected branch at
all array levels. Both groups select the same User value and use a shared
padding builder to keep the overall size comparable. Head/Tail changes only
the position of the root padding relative to the target branch.

- Jackson: `mapper.readerFor(String.class).at("/users/2/name")` or
  `mapper.readerFor(User.class).at("/users/2")`; reuse the ObjectReader and
  measure `reader.readValue(input)`. Explicitly disable
  `FAIL_ON_TRAILING_TOKENS` in both versions.
- SJF4J: default `fullScan=false` generated Portable Streaming Navigator,
  using the equivalent JSONPath expressions.

Neither method builds the whole tree. Both can complete without scanning
the entire document; suffix validation is not required. Results are for valid,
unique-member inputs with an existing target of the declared type. They
do not imply identical missing-target or coercion semantics. Trial setup
asserts equal selected outputs. The suite contains 96 cases and reports
latency and allocation ratios against ObjectReader.at. Quick is diagnostic;
raw JMH JSON and allocation metrics are stored with runner metadata.
No performance baseline claimed.
