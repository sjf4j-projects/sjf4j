# Streaming Navigator Backends

`StreamingNavigatorBackends` measures end-to-end navigation from a serialized JSON String.
It compares the raw Runtime path with generated Portable Streaming navigation across six backends.
This is not a prebuilt-tree lookup benchmark.

## Workload

All implementations receive the same JSON String for each case. Documents are approximately
10 KiB or 1 MiB (1024 KiB), with eight selected `User` records and a large ignored array
of the same `User` shape placed before (**Tail**) or after (**Head**) the selected records.

| Query | JSONPath | Result |
| --- | --- | --- |
| Get Name | `$.users[2].name` | `String` |
| Find Users | `$.users[*]` | `List<User>` (eight users) |
| Descendant Names | `$..name` | `List<String>` (all names in users and padding) |

Paths, binders and generated navigator instances are prepared outside timed methods.
Parser creation, input traversal, result materialization and parser close are included.
Trial setup checks result equivalence before JMH measurement.

## Implementations

| Implementation | Operation |
| --- | --- |
| Raw Runtime | Bind the complete input to the backend's raw node representation, then query it with Runtime `JsonPath`. |
| Streaming Full | Generated `CompiledNavigator` with `fullScan=true`; streams the complete document and materializes only selected results. |
| Streaming Early | Generated `CompiledNavigator` with default `fullScan=false`; stops once the direct Get/Find result is decided. |

Full and Early have different document-consumption contracts. Full scans to document end;
Early may leave an unconsumed suffix and does not validate trailing content. Early is reported
separately and is only measured for direct Get/Find. Descendant uses fallback and is reported
at the end of this document.

## Benchmark environment and dependencies

**SJF4J:** `1.5.5-SNAPSHOT` · **JDK:** Temurin `25.0.5.1+2-LTS` · **JMH:** `1.37`.

| Backend | Dependency | Runner CPU |
| --- | --- | --- |
| Jackson2 | Jackson Databind `2.22.4` | Intel Xeon Platinum 8573C |
| Jackson3 | Jackson Databind `3.1.8` | Intel Xeon 6975P-C |
| Fastjson2 | `2.0.66` | Intel Xeon 6975P-C |
| Gson | `2.13.1` | AMD EPYC 9V74 |
| JSON-P | Jakarta JSON `2.1.3`, Parsson `1.1.8` | Intel Xeon Platinum 8370C |
| Simple | SJF4J Simple backend | Intel Xeon 6975P-C |

All runners were Ubuntu 24.04 x86_64 with four visible vCPUs. Backend jobs ran on separate
GitHub-hosted runners, so CPU models differ. Ratios are calculated within each backend's
own runner; absolute latency must not be used to rank different backends.

Full JMH: one thread, three independent forks, five 1s warmup iterations and five 1s
measurement iterations per fork, with `-prof gc`. Latency uses **Best 2 Mean**: average
each fork's measurement iterations, discard the slowest fork mean, then average the two
remaining means independently for each case and implementation. Allocation uses the
untrimmed JMH `gc.alloc.rate.norm` score (B/op). Best 2 Mean is not a confidence interval.
One of 192 cases exceeded 15% max/min fork-mean dispersion: Jackson2 `name_early`,
10 KiB Head (0.717, 0.728, 0.861 µs/op; 1.20× spread). Raw fork data is retained.

Source revision: [`71d65e0`](https://github.com/sjf4j-projects/sjf4j/commit/71d65e0acb500105e796a9fd01a53e49c7a9dce0).
Full run: [Streaming Navigator Backends (JDK 25), #49577596898](https://github.com/sjf4j-projects/sjf4j/actions/runs/49577596898).

## Raw Runtime vs Streaming Full

Ratios are Raw Runtime latency / Streaming Full latency; values above 1× mean Streaming Full is faster.
Ranges cover Head and Tail for each query and size.

| Backend | 10 KiB Get Name | 10 KiB Find Users | 1 MiB Get Name | 1 MiB Find Users |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 1.68–1.71× | 1.70–1.71× | 1.49–1.56× | 1.54–1.55× |
| Jackson 3 | 1.66–1.67× | 1.69–1.72× | 1.51–1.52× | 1.51–1.52× |
| Fastjson2 | 1.93–1.95× | 2.05–2.07× | 2.16–2.17× | 2.19–2.22× |
| Gson | 1.90–1.92× | 1.88–1.90× | 1.86× | 1.86× |
| JSON-P | 1.70× | 1.67–1.69× | 1.77–1.78× | 1.74–1.77× |
| Simple | 2.09–2.15× | 2.01–2.13× | 2.23–2.30× | 2.22–2.23× |

Across all 48 direct Get/Find comparisons, Streaming Full is faster than Raw Runtime.
The speedup ranges from **1.49× to 2.30×**. This is a full-document comparison: the
advantage does not depend on Early termination. Streaming avoids constructing the complete
backend node tree and projects only the requested result.

### Latency details (µs/op)

Lower is better. Ratios are calculated from unrounded Best 2 Mean scores.

**Jackson 2**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 30.760 | 18.025 | 1.71× |
| 10 KiB | Head | Users | 31.777 | 18.547 | 1.71× |
| 10 KiB | Tail | Name | 31.343 | 18.617 | 1.68× |
| 10 KiB | Tail | Users | 32.659 | 19.257 | 1.70× |
| 1024 KiB | Head | Name | 3,166.101 | 2,030.371 | 1.56× |
| 1024 KiB | Head | Users | 3,125.497 | 2,034.823 | 1.54× |
| 1024 KiB | Tail | Name | 3,133.313 | 2,096.292 | 1.50× |
| 1024 KiB | Tail | Users | 3,124.857 | 2,015.681 | 1.55× |

**Jackson 3**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 22.901 | 13.724 | 1.67× |
| 10 KiB | Head | Users | 24.022 | 14.219 | 1.69× |
| 10 KiB | Tail | Name | 23.397 | 14.107 | 1.66× |
| 10 KiB | Tail | Users | 24.743 | 14.376 | 1.72× |
| 1024 KiB | Head | Name | 2,352.348 | 1,554.767 | 1.51× |
| 1024 KiB | Head | Users | 2,390.346 | 1,582.524 | 1.51× |
| 1024 KiB | Tail | Name | 2,357.706 | 1,550.513 | 1.52× |
| 1024 KiB | Tail | Users | 2,376.003 | 1,559.115 | 1.52× |

**Fastjson2**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 11.773 | 6.051 | 1.95× |
| 10 KiB | Head | Users | 12.910 | 6.284 | 2.05× |
| 10 KiB | Tail | Name | 11.722 | 6.066 | 1.93× |
| 10 KiB | Tail | Users | 12.951 | 6.254 | 2.07× |
| 1024 KiB | Head | Name | 1,311.619 | 603.365 | 2.17× |
| 1024 KiB | Head | Users | 1,350.367 | 606.916 | 2.23× |
| 1024 KiB | Tail | Name | 1,308.455 | 606.461 | 2.16× |
| 1024 KiB | Tail | Users | 1,335.350 | 608.944 | 2.19× |

**Gson**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 31.160 | 16.397 | 1.90× |
| 10 KiB | Head | Users | 32.842 | 17.444 | 1.88× |
| 10 KiB | Tail | Name | 31.417 | 16.331 | 1.92× |
| 10 KiB | Tail | Users | 32.568 | 17.151 | 1.90× |
| 1024 KiB | Head | Name | 3,076.442 | 1,649.965 | 1.86× |
| 1024 KiB | Head | Users | 3,093.584 | 1,662.358 | 1.86× |
| 1024 KiB | Tail | Name | 3,102.468 | 1,664.543 | 1.86× |
| 1024 KiB | Tail | Users | 3,120.681 | 1,676.679 | 1.86× |

**JSON-P**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 61.499 | 36.207 | 1.70× |
| 10 KiB | Head | Users | 64.633 | 38.334 | 1.69× |
| 10 KiB | Tail | Name | 62.145 | 36.512 | 1.70× |
| 10 KiB | Tail | Users | 63.868 | 38.358 | 1.67× |
| 1024 KiB | Head | Name | 6,260.106 | 3,507.648 | 1.78× |
| 1024 KiB | Head | Users | 6,199.462 | 3,510.601 | 1.77× |
| 1024 KiB | Tail | Name | 6,314.927 | 3,573.002 | 1.77× |
| 1024 KiB | Tail | Users | 6,199.598 | 3,567.356 | 1.74× |

**Simple**

| Size | Position | Query | Raw Runtime | Streaming Full | Raw / Full |
|---:|---|---|---:|---:|---:|
| 10 KiB | Head | Name | 42.885 | 20.513 | 2.09× |
| 10 KiB | Head | Users | 44.241 | 21.967 | 2.01× |
| 10 KiB | Tail | Name | 43.286 | 20.168 | 2.15× |
| 10 KiB | Tail | Users | 45.637 | 21.428 | 2.13× |
| 1024 KiB | Head | Name | 4,249.072 | 1,845.607 | 2.30× |
| 1024 KiB | Head | Users | 4,202.640 | 1,886.109 | 2.23× |
| 1024 KiB | Tail | Name | 4,272.773 | 1,916.721 | 2.23× |
| 1024 KiB | Tail | Users | 4,248.695 | 1,912.193 | 2.22× |

## Early termination

Full / Early latency ratio for direct Get/Find. Higher means Early avoids more work.
At Head, Early can stop before scanning the large padding array; at Tail, it must scan
the prefix and is therefore close to Full.

### 10 KiB

| Backend | Head Get Name | Head Find Users | Tail Get Name | Tail Find Users |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 24.94× | 9.58× | 1.06× | 1.00× |
| Jackson 3 | 20.42× | 9.37× | 1.06× | 0.99× |
| Fastjson2 | 19.91× | 8.46× | 1.05× | 1.00× |
| Gson | 31.20× | 8.53× | 1.04× | 1.00× |
| JSON-P | 30.36× | 8.62× | 1.06× | 0.99× |
| Simple | 11.02× | 5.97× | 1.04× | 1.00× |

### 1 MiB

| Backend | Head Get Name | Head Find Users | Tail Get Name | Tail Find Users |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 2919.40× | 1015.20× | 1.04× | 1.00× |
| Jackson 3 | 2623.54× | 1011.90× | 0.99× | 1.00× |
| Fastjson2 | 35.99× | 33.86× | 1.00× | 1.01× |
| Gson | 3175.65× | 822.07× | 1.01× | 1.00× |
| JSON-P | 3014.19× | 825.96× | 1.01× | 1.00× |
| Simple | 969.28× | 520.76× | 1.00× | 1.00× |

On 1 MiB Head inputs, Full / Early gains range from **33.86× to 3,175.65×**.
Fastjson2 has a smaller within-backend Full / Early ratio (34–36×) than the other backends
(521–3,176×). Since backend jobs ran on different CPUs, do not infer absolute latency
rankings across backends. Tail ratios remain around 1× because the target follows the large
padding region and nearly the entire input must be read.

## Allocation

Representative 1 MiB Head cases, B/op. Raw Runtime materializes the full backend tree;
Streaming allocates the selected result and parser state. JSON-P Full is a backend-specific
exception with substantially higher allocation than its Early path.

| Backend | Query | Raw Runtime | Streaming Full | Streaming Early |
| --- | --- | ---: | ---: | ---: |
| Jackson 2 | Get Name | 6,505,280 | 846 | 832 |
| Jackson 2 | Find Users | 6,507,855 | 3,278 | 3,264 |
| Jackson 3 | Get Name | 6,505,298 | 869 | 888 |
| Jackson 3 | Find Users | 6,507,874 | 3,301 | 3,288 |
| Fastjson2 | Get Name | 6,504,610 | 180 | 176 |
| Fastjson2 | Find Users | 6,507,186 | 2,612 | 2,608 |
| Gson | Get Name | 8,644,303 | 2,916 | 2,808 |
| Gson | Find Users | 8,646,879 | 6,348 | 6,288 |
| JSON-P | Get Name | 9,415,943 | 856,889 | 768 |
| JSON-P | Find Users | 9,418,518 | 860,297 | 4,664 |
| Simple | Get Name | 8,077,054 | 17,245 | 17,136 |
| Simple | Find Users | 8,079,632 | 20,653 | 20,520 |

Raw Runtime allocates approximately 6.5–9.4 MB/op in these cases. Streaming Full is
typically in the hundreds or low thousands of bytes per operation for Jackson2/3,
Fastjson2 and Gson; Simple remains around 17–21 KB/op. JSON-P Full allocates about
857–860 KB/op, while its Early path allocates substantially less for Head queries.
These are per-operation allocation figures, not peak or retained heap.

## Fallback behavior

`@CompiledNavigator(fallback = true)` is opt-in (default `false`). For serialized-input
navigation, it allows the compiler to switch from direct streaming at the first selector
that cannot be executed by the streaming path: the parser materializes that current subtree
with `readRaw`, then the compiled Node-navigation suffix evaluates the remaining path.
Fallback is local to that subtree unless the selector needs the document root.

Direct streaming handles Name and nonnegative Index selectors; Find also handles Wildcard
and forward slices with nonnegative bounds. Current streaming-input fallback cases are:

- Negative array indexes, including a negative runtime index parameter for `@GetByPath`.
- `@FindByPath` slices with a negative start/end or a non-positive step.
- `@FindByPath` Descendant, Union and Filter selectors.
- A Filter or Union that references the document root (`$`) starts fallback at the root;
  otherwise fallback starts at the first unsupported selector's current subtree.

With `fallback=false`, statically known paths that require materialization fail compilation
with a diagnostic asking for `@CompiledNavigator(fallback=true)`. A negative runtime
index parameter without fallback throws a `BindingException`. Unsupported path syntax outside
the recognized fallback cases is still a compile-time error; enabling fallback does not make
every JSONPath construct available.

For node-based `@FindByPath` (not serialized input), `fallback=true` also permits filter
predicates that the compile-time `FilterCompiler` cannot specialize to use a cached Runtime
`FilterExpr` instead. This is predicate-evaluation fallback, not subtree materialization.

## Reproduce

```sh
bash scripts/benchmark-streaming-navigator.sh full JACKSON2
```

Run each backend separately (`JACKSON2`, `JACKSON3`, `FASTJSON2`, `GSON`, `JSONP`, `SIMPLE`).
Quick is diagnostic only; use Full for an accepted baseline.

## Raw artifacts

The [Full workflow run](https://github.com/sjf4j-projects/sjf4j/actions/runs/49577596898)
retains per-backend JMH JSON (all 32 cases and three independent forks), reports, benchmark
logs and runner metadata. The results above use Best 2 Mean for latency and the untrimmed
JMH allocation score.

## Descendant Find (fallback)

`$..name` is intentionally reported separately from direct streaming Get/Find. The
Descendant selector cannot currently be executed by the serialized-input streaming traversal.
With `fallback=true`, the benchmark materializes the raw subtree at the first Descendant
selector. In this workload the Descendant is immediately below the root, so the entire
document is materialized; the compiled Node-navigation suffix then collects all names.
This is a hybrid fallback path, not a pure streaming Descendant implementation.

Ratios are Raw Runtime / Streaming-with-fallback; values above 1× favor the fallback path.

| Backend | 10 KiB Head | 10 KiB Tail | 1 MiB Head | 1 MiB Tail |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 1.038× | 1.005× | 0.975× | 0.972× |
| Jackson 3 | 0.992× | 1.010× | 0.948× | 0.956× |
| Fastjson2 | 1.009× | 1.001× | 0.945× | 0.942× |
| Gson | 1.013× | 1.012× | 0.968× | 0.997× |
| JSON-P | 1.007× | 1.003× | 0.998× | 0.965× |
| Simple | 1.049× | 1.011× | 0.978× | 0.991× |

At 1 MiB, the fallback path is approximately 0.94–1.00× Raw Runtime, i.e. broadly
comparable but generally slightly slower. It materializes the root subtree before running
the Node traversal, so it does not receive the allocation or early-scan advantages of direct
streaming. The Descendant cases return 10,702 names at 1 MiB.
