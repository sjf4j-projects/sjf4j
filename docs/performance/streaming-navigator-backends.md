# Streaming Navigator Backends

`StreamingNavigatorBackends` measures end-to-end String input navigation, separate from the pre-materialized Path suite.
For the direct Jackson comparison see [Streaming Get](streaming-get-benchmark.md).
All full-document cases use the same selected result, backend and serialized fixture.
Paths and generated instances are prepared outside timing; parser construction,
input traversal, result allocation and close are included.

- 10 and 1024 KiB approximate JSON sizes, with eight selected User records
  and a large ignored array of the same User shape before or after them.
- Scalar Get (`$.users[2].name`), POJO Find (`$.users[*]`), and simple
  Descendant Find (`$..name`). All three use the same fixture; Descendant
  returns every name in both users and padding as strings. Streaming Descendant
  materializes the raw subtree at the first Descendant (the document root here)
  and executes compiled Node navigation with fallback=true.
- Raw Runtime: full raw binding + Runtime JsonPath typed projection.
- Streaming: Portable Streaming CompiledNavigator with fullScan=true.
- Early: default fullScan=false, actual generated Get/Find; **different
  document-consumption semantics** for malformed suffixes. Direct streaming
  selects the first occurrence of named members. Report Full / Early separately
  from complete-document comparisons.

The suite has 192 cases: 24 direct Get/Find and eight simple Descendant
cases per backend (32 total). Descendant has only full-consumption comparisons;
Early adds no separate case because recursive search must finish the document.
JMH trial setup checks all outputs against the expected fixture values.
JSON only, six backends; YAML and byte/stream input measurements are separate
future work. POJO Find returns eight users; Descendant returns all names
(107 at 10 KiB, 10702 at 1024 KiB), exercising dense scalar collection.
The direct Get/Find cases still measure sparse projection.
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
