# Jackson at benchmark

End-to-end streaming JSON Pointer comparison, using Jackson 2 on both sides.
The cross-backend suite remains [Streaming Navigator](streaming-navigator-benchmark.md).

Both implementations receive identical String documents (10 and 1024 KiB,
selected branch at head/tail). ObjectReaders and generated instances are
prepared before timing. Scalar returns String; POJO returns the same User record.

| Group | POJO JSON Pointer | Scalar suffix |
|---|---|---|
| Simple | `/users/2` | `/name` |
| Nested | `/departments/3/teams/2/members/5/profile` | `/name` |

Nested includes nonmatching siblings before and after the selected branch
at all array levels. Both groups select the same User value and share the
padding builder. Head/Tail changes only the placement of root padding.

- Jackson: cached `mapper.readerFor(User.class).at(pointer)` followed by
  `reader.readValue(input)`; explicitly disable `FAIL_ON_TRAILING_TOKENS`.
- SJF4J: `@GetByPath(pointer)`, generated Portable Streaming Navigator with
  Jackson2 backend and default `fullScan=false`.

Neither builds the entire tree. Both may complete before the end of the
document. Fixtures have unique members and an existing target of the
declared type; missing-target or coercion semantics may differ. Trial setup
checks equal selected outputs. 32 cases report latency and allocation ratios.
Quick is diagnostic; raw JMH JSON and runner metadata are retained.
