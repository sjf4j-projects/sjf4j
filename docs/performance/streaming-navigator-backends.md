# Streaming Navigator Backends

`StreamingNavigatorBackends` measures end-to-end String input navigation, separate from the pre-materialized Path suite.
For the direct Jackson comparison see [Streaming Get](streaming-get-benchmark.md).
All full-document cases use the same selected result, backend and serialized fixture.
Paths and generated instances are prepared outside timing; parser construction,
input traversal, result allocation and close are included.

- 10 and 1024 KiB approximate JSON sizes, with eight selected User records
  and a large array of distinct nested padding objects before or after them.
  Padding has no `users` member; descendant navigation still searches it.
- Scalar Get (`$.users[2].name`) and POJO Find (`$.users[*]`).
- Raw Runtime: full raw binding + Runtime JsonPath typed projection.
- Streaming: Portable Streaming CompiledNavigator with fullScan=true.
- Descendant diagnostics: `$..users..name` (scalar), `$..users[*]` (typed POJOs),
  and `$..users` (raw containers). Typed results additionally compare Raw Compiled
  (raw binding + CompiledNavigator + conversion of selected nodes), Partial Compiled
  (typed users and raw padding), and Full Compiled (typed users and padding).
  Raw container results compare only Raw Runtime, Raw Compiled and Streaming.
- Early: default fullScan=false, actual generated Get/Find; **different
  document-consumption semantics** for malformed suffixes. Both select
  the first occurrence of named members. Report Full / Early separately
  from complete-document comparisons.

The direct Get/Find suite retains 144 cases (24 per backend).
Descendant diagnostics add 384 cases (64 per backend), for 528 cases total
(88 per backend).
JMH trial setup checks all outputs against the expected fixture values.
JSON only, six backends; YAML and byte/stream input measurements are separate
future work. Find has fixed result cardinality (eight), so this measures
sparse projection, not dense wildcard materialization.
Quick is diagnostic; do not treat it as an accepted Full baseline.
Raw results, allocation and hardware metadata are retained in Actions artifacts.

Full latency uses Best 2 Mean: independently average the two fastest of three
fork means for each case and implementation. Allocation uses the untrimmed JMH
B/op score. All raw forks and the original JMH mean remain in results.json.
Best 2 Mean is not a confidence interval; inspect fork dispersion before
attributing small differences to an implementation.

Run locally on JDK 25:

```sh
bash scripts/benchmark-streaming-navigator.sh quick JACKSON2
```
