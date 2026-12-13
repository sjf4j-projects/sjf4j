# JSON Patch benchmark

This page is the concise performance summary for **Suite 2 — Fabien Users**.
It shows only the 100 KB results; the complete benchmark record, including
10 KB and Copy Apply measurements, fixture details, algorithm descriptions,
and measurement methodology, is in the [full benchmark report](patch/2026-12-14-fabien-users-full.md).

> **Baseline:** GitHub Actions [Full run 49136456816](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816).
> All 20 benchmark cases passed. Latency is the Best 2 Mean of three forks;
> allocation is the JMH GC `B/op` metric.

## Apply — 100 KB In-place round-trip

Each invocation applies the 11-operation forward patch and its inverse
(21 operations total), mutating and restoring the same source object.
Only the JsonNode rows are a like-for-like comparison with zjsonpatch.
Map/List is shown for its raw result; no cross-representation speedup is claimed.

| Implementation | Input | ns/op | Speedup vs zjsonpatch (JsonNode) | B/op |
| --- | --- | ---: | ---: | ---: |
| SJF4J | Map/List | 2,209.9 | — | 1,536.0 |
| SJF4J | JsonNode | 3,882.3 | 7.944× | 1,512.0 |
| zjsonpatch | JsonNode | 30,839.6 | 1.000× | 70,296.2 |

## Diff — 100 KB

The SJF4J algorithms use Map/List; zjsonpatch uses JsonNode. Since these
are different input representations, the table does not compare SJF4J
against zjsonpatch by speedup. Ratios are shown only within each library's
own representation: Myers vs Indexed, and No Move/Copy vs Default.

| Implementation | Input | ns/op | Speedup vs same-model baseline | B/op |
| --- | --- | ---: | ---: | ---: |
| SJF4J Indexed | Map/List | 273,457.9 | 1.000× | 699,569.9 |
| SJF4J Myers | Map/List | 111,089.9 | 2.462× | 105,856.8 |
| zjsonpatch Default | JsonNode | 561,546.1 | 1.000× | 821,388.0 |
| zjsonpatch No Move/Copy | JsonNode | 354,396.6 | 1.585× | 315,962.5 |

## Benchmark artifacts

- [Diff artifact — raw JMH JSON, logs, report, runner details](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16685473175)
- [Apply artifact — raw JMH JSON, logs, report, runner details](https://github.com/sjf4j-projects/sjf4j/actions/runs/49136456816/artifacts/16686360378)
- [Patch Benchmark workflow](https://github.com/sjf4j-projects/sjf4j/actions/workflows/patch-benchmark.yml)

Diff and Apply ran on separate GitHub-hosted runners with different CPU
models. Compare speedup ratios only within their respective benchmark groups;
do not compare absolute Diff and Apply latency.
