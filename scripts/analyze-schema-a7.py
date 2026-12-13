"""A.7 full same-runner A/B: validate exact cases and retain raw JMH artifacts."""
import itertools
import json
import math
import pathlib
import statistics
import sys

CREEK = "org.sjf4j.testbench.schema.CreekSchemaBenchmark."
COMPILER = "org.sjf4j.compiler.schema."
SHAPES = ("simple", "nested")
INPUTS = ("valid", "invalid")
DYNAMIC = ("runtime", "apt", "dynamic", "networknt")
COMPILATION = ("formulate", "formulateParsed", "compile")
VALIDATION = ("pojo_isValid_runtime", "pojo_isValid_compiled",
              "map_isValid_runtime", "map_isValid_compiled",
              "jsonNode_isValid_runtime", "jsonNode_isValid_networknt")
ROUNDTRIP = ("roundtrip_jackson", "roundtrip_compiled",
             "roundtrip_isValid_runtime", "roundtrip_isValid_compiled")


def load(path, group):
    if group == "dynamic":
        prefix = COMPILER + "DynamicValidationBenchmark."
        names, params, unit = set(itertools.product(DYNAMIC, SHAPES, INPUTS)), ("shape", "input"), "ns/op"
    elif group == "compilation":
        prefix = COMPILER + "SchemaCompilationBenchmark."
        names, params, unit = set(itertools.product(COMPILATION, SHAPES)), ("shape",), "ms/op"
    else:
        prefix = CREEK
        names = {(m,) for m in (VALIDATION if group == "validation" else ROUNDTRIP)}
        params, unit = (), "us/op"
    results = {}
    for row in json.loads(path.read_text(encoding="utf-8")):
        name = row["benchmark"]
        if not name.startswith(prefix):
            raise ValueError(name)
        key = (name[len(prefix):], *(row["params"][p] for p in params))
        if key in results:
            raise ValueError(f"Duplicate: {key}")
        m = row["primaryMetric"]
        raw = m["rawData"]
        if m["scoreUnit"] != unit or len(raw) != 3 or any(len(f) != 5 for f in raw):
            raise ValueError(f"Invalid full protocol: {key}")
        if any(not math.isfinite(v) or v <= 0 for f in raw for v in f):
            raise ValueError(f"Invalid latency: {key}")
        forks = sorted(range(3), key=lambda i: statistics.mean(raw[i]))[:2]
        score = statistics.mean(statistics.mean(raw[i]) for i in forks)
        alloc = row.get("secondaryMetrics", {}).get("gc.alloc.rate.norm", {})
        allocation = alloc.get("score")
        if allocation is not None and (not math.isfinite(allocation) or allocation < 0):
            allocation = None
        if group == "compilation" and allocation is None:
            raise ValueError(f"Missing compilation allocation: {key}")
        results[key] = (score, allocation)
    if set(results) != names:
        raise ValueError(f"Unexpected/missing cases: {set(results) ^ names}")
    return results, unit


def pairs(group):
    if group == "validation":
        return [("POJO Runtime / Compiled", (VALIDATION[0],), (VALIDATION[1],)),
                ("Map Runtime / Compiled", (VALIDATION[2],), (VALIDATION[3],)),
                ("JsonNode NetworkNT / Runtime", (VALIDATION[5],), (VALIDATION[4],))]
    if group == "roundtrip":
        return [("Jackson2 / CompiledBinder", (ROUNDTRIP[0],), (ROUNDTRIP[1],)),
                ("Jackson2+Runtime / Compiled+Compiled", (ROUNDTRIP[2],), (ROUNDTRIP[3],))]
    if group == "dynamic":
        return [(f"{s}/{i}: {a} / {b}", (a, s, i), (b, s, i))
                for s, i in itertools.product(SHAPES, INPUTS)
                for a, b in (("networknt", "runtime"), ("networknt", "apt"),
                             ("networknt", "dynamic"), ("runtime", "apt"), ("apt", "dynamic"))]
    return []


def main():
    group, directory = sys.argv[1], pathlib.Path(sys.argv[2])
    if group not in ("validation", "roundtrip", "dynamic", "compilation"):
        raise ValueError(group)
    a, unit = load(directory / "baseline/jmh.json", group)
    b, _ = load(directory / "candidate/jmh.json", group)
    print(f"# A.7 {group}: Full same-runner A/B")
    print("Latency: Best 2 Mean (3 forks, 5 measurements); allocation: JMH mean across all forks.")
    print(f"\n| Case | A ({unit}) | B ({unit}) | B/A latency | A B/op | B B/op |")
    print("| --- | ---: | ---: | ---: | ---: | ---: |")
    fmt = lambda v: "—" if v is None else f"{v:.2f}"
    for key in sorted(a):
        x, ax = a[key]
        y, by = b[key]
        print(f"| {' / '.join(key)} | {x:.4f} | {y:.4f} | {y/x:.3f}x | {fmt(ax)} | {fmt(by)} |")
    if pairs(group):
        print("\n| Within-run ratio | A | B | B/A ratio |")
        print("| --- | ---: | ---: | ---: |")
        for label, p, q in pairs(group):
            ar, br = a[p][0]/a[q][0], b[p][0]/b[q][0]
            print(f"| {label} | {ar:.2f}x | {br:.2f}x | {br/ar:.3f}x |")
    print("\nB/A latency <1 favors B; B/A speedup ratio >1 improves the within-run comparison. Shared runners remain diagnostic.")


if __name__ == "__main__":
    main()
