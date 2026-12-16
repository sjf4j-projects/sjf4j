# Streaming Navigator Backends

`StreamingNavigatorBackends` measures end-to-end navigation from a serialized JSON String.
The primary comparison is Raw Runtime versus default Portable Streaming navigation
(`fullScan=false`) across six backends. Full scanning is an optional mode.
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
| Raw Runtime | Bind the complete input to raw Java nodes (Map/List/scalars), then query it with Runtime `JsonPath`. |
| Streaming Early | Generated `CompiledNavigator` with default `fullScan=false`; stops once the direct Get/Find result is decided. |
| Streaming Full | Optional `fullScan=true`; streams the complete document and materializes only selected results for direct Get/Find. |

Early is the default and the primary comparison for direct Get/Find. It may leave an
unconsumed suffix and does not validate trailing content. Use `fullScan=true` when the
whole document must be consumed and its termination checked. These modes have different
consumption contracts. Descendant uses fallback and is reported at the end of this document.

For a direct comparison with Jackson's own streaming reader, see
[Streaming Get](streaming-get-benchmark.md).

## Example: Gson

The following example uses Gson as the streaming backend. The default
`fullScan=false` is intentional: the navigator stops after the requested result
is decided instead of consuming the remaining document.

Gradle Kotlin DSL dependencies:

```kotlin
dependencies {
    implementation("org.sjf4j:sjf4j-backend-gson:<version>")
    annotationProcessor("org.sjf4j:sjf4j-processor:<version>")
}
```

Define the paths once. The annotation processor generates the implementation
during compilation.

```java
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.annotation.path.GetByPath;

import java.util.List;

public class GsonStreamingExample {
    record User(String name) {}

    @CompiledNavigator(backend = Backend.GSON)
    interface UserNavigator {
        @GetByPath("$.users[2].name")
        String thirdUserName(@Input String json);

        @FindByPath("$.users[*]")
        List<User> users(@Input String json);
    }

    public static void main(String[] args) {
        // Create once and reuse.
        UserNavigator navigator = CompiledInstances.create(UserNavigator.class);

        String json = """
            {
              "users": [
                {"name": "Ada"},
                {"name": "Linus"},
                {"name": "Grace"}
              ]
            }
            """;

        String name = navigator.thirdUserName(json); // "Grace"
        List<User> users = navigator.users(json);    // [Ada, Linus, Grace]
    }
}
```

`@Input` marks a `String` parameter as serialized JSON input. Reader and
InputStream parameters are recognized automatically. `Backend.GSON` selects
the Gson parser backend; the query reads directly from the input rather than
first creating a Gson `JsonElement` tree. The generated navigator is reused
for subsequent calls.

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

## Raw Runtime vs Streaming Early (default)

Ratios are Raw Runtime latency / Streaming Early latency. Values above 1× favor Streaming.
Head and Tail are reported separately because the position of the target determines
how much of the input can be skipped by early termination.

### 10 KiB

| Backend | Head Get Name | Head Find Users | Tail Get Name | Tail Find Users |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 42.57× | 16.41× | 1.79× | 1.72× |
| Jackson 3 | 34.07× | 15.84× | 1.76× | 1.70× |
| Fastjson2 | 38.73× | 17.38× | 2.03× | 2.07× |
| Gson | 59.28× | 16.05× | 2.01× | 1.90× |
| JSON-P | 51.56× | 14.53× | 1.80× | 1.66× |
| Simple | 23.04× | 12.02× | 2.24× | 2.13× |

### 1 MiB

| Backend | Head Get Name | Head Find Users | Tail Get Name | Tail Find Users |
| --- | ---: | ---: | ---: | ---: |
| Jackson 2 | 4,552.43× | 1,559.35× | 1.55× | 1.55× |
| Jackson 3 | 3,969.39× | 1,528.44× | 1.50× | 1.52× |
| Fastjson2 | 78.23× | 75.33× | 2.16× | 2.21× |
| Gson | 5,921.15× | 1,529.84× | 1.87× | 1.86× |
| JSON-P | 5,379.43× | 1,458.59× | 1.78× | 1.74× |
| Simple | 2,231.54× | 1,160.37× | 2.23× | 2.21× |

Streaming Early wins all 48 direct Get/Find comparisons. For 1 MiB Head inputs,
it is **75–5,921×** faster than Raw Runtime; for Tail inputs, **1.50–2.23×**.
The large Head ratios reflect both avoiding full-tree materialization and skipping the
unconsumed suffix, not compilation alone. Tail still benefits from avoiding full-tree
construction even when most of the input must be scanned.

Fastjson2 has a smaller Head speedup at 1 MiB than the other backends because its
measured Early latency grows with input size (Name: 0.304 to 16.765 µs/op).
Do not infer absolute performance rankings across backends running on different CPUs.

### Latency details (µs/op)

Lower is better. Ratios use unrounded Best 2 Mean scores. Full is retained as an
optional reference in the last two columns.

**Jackson 2**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 30.760 | 0.723 | 42.57× | 18.025 | 1.71× |
| 10 KiB | Head | Users | 31.777 | 1.936 | 16.41× | 18.547 | 1.71× |
| 10 KiB | Tail | Name | 31.343 | 17.536 | 1.79× | 18.617 | 1.68× |
| 10 KiB | Tail | Users | 32.659 | 19.041 | 1.72× | 19.257 | 1.70× |
| 1 MiB | Head | Name | 3,166.101 | 0.695 | 4,552.43× | 2,030.371 | 1.56× |
| 1 MiB | Head | Users | 3,125.497 | 2.004 | 1,559.35× | 2,034.823 | 1.54× |
| 1 MiB | Tail | Name | 3,133.313 | 2,025.125 | 1.55× | 2,096.292 | 1.49× |
| 1 MiB | Tail | Users | 3,124.857 | 2,009.968 | 1.55× | 2,015.681 | 1.55× |

**Jackson 3**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 22.901 | 0.672 | 34.07× | 13.724 | 1.67× |
| 10 KiB | Head | Users | 24.022 | 1.517 | 15.84× | 14.219 | 1.69× |
| 10 KiB | Tail | Name | 23.397 | 13.314 | 1.76× | 14.107 | 1.66× |
| 10 KiB | Tail | Users | 24.743 | 14.541 | 1.70× | 14.376 | 1.72× |
| 1 MiB | Head | Name | 2,352.348 | 0.593 | 3,969.39× | 1,554.767 | 1.51× |
| 1 MiB | Head | Users | 2,390.346 | 1.564 | 1,528.44× | 1,582.524 | 1.51× |
| 1 MiB | Tail | Name | 2,357.706 | 1,573.164 | 1.50× | 1,550.513 | 1.52× |
| 1 MiB | Tail | Users | 2,376.003 | 1,564.373 | 1.52× | 1,559.115 | 1.52× |

**Fastjson2**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 11.773 | 0.304 | 38.73× | 6.051 | 1.95× |
| 10 KiB | Head | Users | 12.910 | 0.743 | 17.38× | 6.284 | 2.05× |
| 10 KiB | Tail | Name | 11.722 | 5.774 | 2.03× | 6.066 | 1.93× |
| 10 KiB | Tail | Users | 12.951 | 6.260 | 2.07× | 6.254 | 2.07× |
| 1 MiB | Head | Name | 1,311.619 | 16.765 | 78.23× | 603.365 | 2.17× |
| 1 MiB | Head | Users | 1,350.367 | 17.926 | 75.33× | 606.916 | 2.22× |
| 1 MiB | Tail | Name | 1,308.455 | 606.038 | 2.16× | 606.461 | 2.16× |
| 1 MiB | Tail | Users | 1,335.350 | 604.946 | 2.21× | 608.944 | 2.19× |

**Gson**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 31.160 | 0.526 | 59.28× | 16.397 | 1.90× |
| 10 KiB | Head | Users | 32.842 | 2.046 | 16.05× | 17.444 | 1.88× |
| 10 KiB | Tail | Name | 31.417 | 15.637 | 2.01× | 16.331 | 1.92× |
| 10 KiB | Tail | Users | 32.568 | 17.156 | 1.90× | 17.151 | 1.90× |
| 1 MiB | Head | Name | 3,076.442 | 0.520 | 5,921.15× | 1,649.965 | 1.86× |
| 1 MiB | Head | Users | 3,093.584 | 2.022 | 1,529.84× | 1,662.358 | 1.86× |
| 1 MiB | Tail | Name | 3,102.468 | 1,654.949 | 1.87× | 1,664.543 | 1.86× |
| 1 MiB | Tail | Users | 3,120.681 | 1,677.044 | 1.86× | 1,676.679 | 1.86× |

**JSON-P**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 61.499 | 1.193 | 51.56× | 36.207 | 1.70× |
| 10 KiB | Head | Users | 64.633 | 4.448 | 14.53× | 38.334 | 1.69× |
| 10 KiB | Tail | Name | 62.145 | 34.519 | 1.80× | 36.512 | 1.70× |
| 10 KiB | Tail | Users | 63.868 | 38.560 | 1.66× | 38.358 | 1.67× |
| 1 MiB | Head | Name | 6,260.106 | 1.164 | 5,379.43× | 3,507.648 | 1.78× |
| 1 MiB | Head | Users | 6,199.462 | 4.250 | 1,458.59× | 3,510.601 | 1.77× |
| 1 MiB | Tail | Name | 6,314.927 | 3,550.471 | 1.78× | 3,573.002 | 1.77× |
| 1 MiB | Tail | Users | 6,199.598 | 3,558.979 | 1.74× | 3,567.356 | 1.74× |

**Simple**

| Size | Position | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full | Raw / Full |
| ---: | --- | --- | ---: | ---: | ---: | ---: | ---: |
| 10 KiB | Head | Name | 42.885 | 1.862 | 23.04× | 20.513 | 2.09× |
| 10 KiB | Head | Users | 44.241 | 3.682 | 12.02× | 21.967 | 2.01× |
| 10 KiB | Tail | Name | 43.286 | 19.314 | 2.24× | 20.168 | 2.15× |
| 10 KiB | Tail | Users | 45.637 | 21.446 | 2.13× | 21.428 | 2.13× |
| 1 MiB | Head | Name | 4,249.072 | 1.904 | 2,231.54× | 1,845.607 | 2.30× |
| 1 MiB | Head | Users | 4,202.640 | 3.622 | 1,160.37× | 1,886.109 | 2.23× |
| 1 MiB | Tail | Name | 4,272.773 | 1,912.167 | 2.23× | 1,916.721 | 2.23× |
| 1 MiB | Tail | Users | 4,248.695 | 1,921.541 | 2.21× | 1,912.193 | 2.22× |

## Allocation

Representative 1 MiB Head cases, B/op. The primary allocation comparison is Raw Runtime
versus default Streaming Early. Full is included as an optional reference.
Allocation ratios are approximate (calculated from the displayed rounded B/op).

| Backend | Query | Raw Runtime | Streaming Early | Raw / Early | Streaming Full |
| --- | --- | ---: | ---: | ---: | ---: |
| Jackson 2 | Get Name | 6,505,280 | 832 | 7,818.85× | 846 |
| Jackson 2 | Find Users | 6,507,855 | 3,264 | 1,993.83× | 3,278 |
| Jackson 3 | Get Name | 6,505,298 | 888 | 7,325.79× | 869 |
| Jackson 3 | Find Users | 6,507,874 | 3,288 | 1,979.28× | 3,301 |
| Fastjson2 | Get Name | 6,504,610 | 176 | 36,958.01× | 180 |
| Fastjson2 | Find Users | 6,507,186 | 2,608 | 2,495.09× | 2,612 |
| Gson | Get Name | 8,644,303 | 2,808 | 3,078.46× | 2,916 |
| Gson | Find Users | 8,646,879 | 6,288 | 1,375.14× | 6,348 |
| JSON-P | Get Name | 9,415,943 | 768 | 12,260.34× | 856,889 |
| JSON-P | Find Users | 9,418,518 | 4,664 | 2,019.41× | 860,297 |
| Simple | Get Name | 8,077,054 | 17,136 | 471.35× | 17,245 |
| Simple | Find Users | 8,079,632 | 20,520 | 393.74× | 20,653 |

Raw Runtime allocates approximately 6.5–9.4 MB/op in these cases. Default Early
allocates 176–20,520 B/op, including parser state and the selected results.
These are per-operation allocation figures, not peak or retained heap.

## Optional full scan (`fullScan=true`)

Full Scan is useful when complete document consumption and termination checking are
required. Across the same 48 direct Get/Find cases it is 1.49–2.30× faster than
Raw Runtime, without relying on early termination. See the Full reference columns
in the tables above.

JSON-P Full allocates around 857–860 KB/op for the 1 MiB Head cases because skipping
still advances through individual parser events. This is a backend-specific cost;
Early avoids most of it when the target is at Head.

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
