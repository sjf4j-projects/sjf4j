# Streaming Descendant Diagnostics

This separate suite is for evaluating descendant execution strategies, not a regular Backends baseline.
Run independently on JDK 25:

```sh
bash scripts/benchmark-streaming-descendant.sh quick JACKSON2
```

- 10 and 1024 KiB, target users at the tail, eight selected records, distinct nested padding objects.
- `$..users..name` (scalar) and `$..users[*]` (typed POJOs): Raw Runtime, Raw Compiled, Partial Compiled, Full Compiled, Streaming.
- `$..users` (raw containers): Raw Runtime, Raw Compiled, Streaming.
- Raw Compiled binds raw OBNT, navigates compiled, and explicitly converts selected objects where required. Partial Compiled binds typed users but raw padding; Full Compiled knows both models.
- All implementations consume the entire document. Setup verifies equal results before timing. No Early or head/tail cross-product.
- 26 cases per backend, 156 across six backends. The regular Backends suite is independent and does not execute these cases.

Quick is diagnostic. Full uses Best 2 Mean and untrimmed JMH allocation, as in [Streaming Navigator Backends](streaming-navigator-backends.md).
