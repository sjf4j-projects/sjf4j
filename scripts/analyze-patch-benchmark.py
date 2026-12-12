#!/usr/bin/env python3
"""Validate the patch matrix; report same-runner ratios and diff output quality."""
import argparse
import json
import math
import re
from pathlib import Path
from statistics import mean

DIFF = ("zjsonpatch", "zjsonpatch_no_moves", "indexed_map", "myers_map", "indexed_tree", "myers_tree")
APPLY = ("inplace_zjsonpatch", "inplace_map", "inplace_tree", "copy_zjsonpatch",
         "copy_map", "copy_tree", "parse_copy_zjsonpatch", "parse_copy_map")
SIZES = ("32", "256")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", choices=("smoke", "quick", "full"))
    parser.add_argument("group", choices=("array", "object", "apply"))
    parser.add_argument("json", type=Path)
    parser.add_argument("log", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    diff = args.group != "apply"
    methods = DIFF if diff else APPLY
    workloads = ("equal", "insert", "delete", "replace", "reorder", "disjoint") if diff else ("replace", "mixed")
    expected = {(s, w, m) for s in SIZES for w in workloads for m in methods}
    prefix = "org.sjf4j.testbench.patch.Patch" + ("Diff" if diff else "Apply") + "ComparisonBenchmark."
    results = {}
    for row in json.loads(args.json.read_text()):
        name = row["benchmark"]
        if not name.startswith(prefix):
            raise ValueError(f"Unexpected method: {name}")
        params = row["params"]
        if diff and params["shape"] != args.group:
            raise ValueError(f"Unexpected shape: {params}")
        key = (params["size"], params["workload"], name.removeprefix(prefix))
        if key in results:
            raise ValueError(f"Duplicate case: {key}")
        metric = row["primaryMetric"]
        score = metric["score"]
        if metric["scoreUnit"] != "ns/op" or not math.isfinite(score) or score <= 0:
            raise ValueError(f"Invalid measurement: {key}")
        if args.profile != "smoke":
            forks = metric.get("rawData", [])
            count, iterations = (3, 5) if args.profile == "full" else (1, 2)
            if len(forks) != count or any(len(f) != iterations for f in forks):
                raise ValueError(f"Missing fork samples: {key}")
            if any(not math.isfinite(v) or v <= 0 for f in forks for v in f):
                raise ValueError(f"Invalid fork samples: {key}")
            if args.profile == "full":
                score = mean(sorted(mean(f) for f in forks)[:2])
        allocation = row.get("secondaryMetrics", {}).get("gc.alloc.rate.norm", {}).get("score")
        results[key] = (score, allocation)
    if set(results) != expected:
        raise ValueError(f"Missing {expected - set(results)}; extra {set(results) - expected}")

    quality = {}
    if diff:
        pattern = r"PATCH_QUALITY (\w+) (\w+) (\d+) (\w+) (\d+) (\d+)"
        for shape, workload, size, method, ops, nbytes in re.findall(pattern, args.log.read_text()):
            if shape != args.group:
                raise ValueError(f"Unexpected quality shape: {shape}")
            key = (size, workload, method)
            val = (int(ops), int(nbytes))
            if key in quality and quality[key] != val:
                raise ValueError(f"Inconsistent patch quality: {key}")
            quality[key] = val
        if set(quality) != expected:
            raise ValueError(f"Missing quality data: {expected - set(quality)}")

    lines = [f"# Patch {args.profile} — {args.group}", "",
             f"Verified {len(results)} cases. All comparison methods in this group share one runner.",
             ""]
    if args.profile == "smoke":
        lines += ["Smoke verifies correctness only; no timing ratios reported.", ""]
    else:
        lines += ["Full: Best 2 Mean of 3 fork means. Quick: single-fork diagnostic only."
                  if args.profile == "full" else "Quick: single-fork diagnostic only; not a baseline.",
                  "Ratio = zjsonpatch / method (higher is better). B/op uses JMH's reported GC metric.",
                  "", "| Size | Workload | Method | Ratio | B/op |",
                  "| ---: | --- | --- | ---: | ---: |"]
        for size in SIZES:
            for workload in workloads:
                for method in methods:
                    key = (size, workload, method)
                    base = "zjsonpatch" if diff else method.rsplit("_", 1)[0] + "_zjsonpatch"
                    score, alloc = results[key]
                    ratio = results[size, workload, base][0] / score
                    alloc_text = f"{alloc:.1f}" if alloc is not None and math.isfinite(alloc) else "n/a"
                    lines.append(f"| {size} | {workload} | {method} | {ratio:.3f}x | {alloc_text} |")
    if diff:
        lines += ["", "## Diff output quality", "",
                  "Bytes are actual library output serialization, not a normalized wire format.",
                  "", "| Size | Workload | Method | Operations | UTF-8 bytes |",
                  "| ---: | --- | --- | ---: | ---: |"]
        for size in SIZES:
            for workload in workloads:
                for method in methods:
                    ops, nbytes = quality[size, workload, method]
                    lines.append(f"| {size} | {workload} | {method} | {ops} | {nbytes} |")
    args.output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Patch {args.profile}/{args.group}: verified {len(results)} cases.")


if __name__ == "__main__":
    main()
