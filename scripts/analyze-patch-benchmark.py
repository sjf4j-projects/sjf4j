#!/usr/bin/env python3
"""Validate the patch matrix; report same-runner ratios and diff output quality."""
import argparse
import json
import math
import re
from pathlib import Path
from statistics import mean

DIFF = ("sjf4j_indexed", "sjf4j_myers", "zjsonpatch", "zjsonpatch_no_moves")
APPLY = ("inplace_zjsonpatch", "inplace_map", "inplace_tree", "copy_zjsonpatch",
         "copy_map", "copy_tree")
SIZES = ("10", "100")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", choices=("smoke", "quick", "full"))
    parser.add_argument("group", choices=("diff", "apply"))
    parser.add_argument("json", type=Path)
    parser.add_argument("log", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    diff = args.group == "diff"
    methods = DIFF if diff else APPLY
    expected = {(s, m) for s in SIZES for m in methods}
    prefix = "org.sjf4j.testbench.patch.FabienPatch" + ("Diff" if diff else "Apply") + "ComparisonBenchmark."
    results = {}
    for row in json.loads(args.json.read_text()):
        name = row["benchmark"]
        if not name.startswith(prefix):
            raise ValueError(f"Unexpected method: {name}")
        params = row["params"]
        key = (params["sizeKb"], name.removeprefix(prefix))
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
        pattern = r"PATCH_QUALITY (\d+) (\w+) (\d+) (\d+)"
        for size, method, ops, nbytes in re.findall(pattern, args.log.read_text()):
            key = (size, method)
            val = (int(ops), int(nbytes))
            if key in quality and quality[key] != val:
                raise ValueError(f"Inconsistent patch quality: {key}")
            quality[key] = val
        if set(quality) != expected:
            raise ValueError(f"Missing quality data: {expected - set(quality)}")

    lines = [f"# Patch {args.profile} — Fabien Users / {args.group}", "",
             f"Verified {len(results)} cases. All comparison methods in this group share one runner.",
             ""]
    fixtures = {}
    for size, source, target, users, forward, round_trip in re.findall(
            r"PATCH_FIXTURE (\d+) (\d+) (\d+) (\d+) (\d+) (\d+)", args.log.read_text()):
        value = (int(source), int(target), int(users), int(forward), int(round_trip))
        if size in fixtures and fixtures[size] != value:
            raise ValueError(f"Inconsistent fixture: {size}")
        fixtures[size] = value
    if set(fixtures) != set(SIZES):
        raise ValueError("Missing fixture metadata")
    lines += ["| Nominal KB | Source bytes | Target bytes | Users | Forward ops | Round-trip ops |",
              "| ---: | ---: | ---: | ---: | ---: | ---: |"]
    for size in SIZES:
        lines.append(f"| {size} | " + " | ".join(map(str, fixtures[size])) + " |")
    lines.append("")
    if args.profile == "smoke":
        lines += ["Smoke verifies correctness only; no timing ratios reported.", ""]
    else:
        lines += ["Full: Best 2 Mean of 3 fork means. Quick: single-fork diagnostic only."
                  if args.profile == "full" else "Quick: single-fork diagnostic only; not a baseline.",
                  "Ratios are speedups (baseline ns/op divided by method ns/op); higher is better.",
                  "B/op uses JMH's reported GC metric.", ""]
        if diff:
            lines += ["| KB | Method | ns/op | vs zjsonpatch Default | vs zjsonpatch No Move/Copy | B/op |",
                      "| ---: | --- | ---: | ---: | ---: | ---: |"]
            for size in SIZES:
                default = results[size, "zjsonpatch"][0]
                no_moves = results[size, "zjsonpatch_no_moves"][0]
                for method in methods:
                    score, alloc = results[size, method]
                    default_ratio = default / score
                    no_moves_ratio = no_moves / score
                    alloc_text = f"{alloc:.1f}" if alloc is not None and math.isfinite(alloc) else "n/a"
                    lines.append(f"| {size} | {method} | {score:.1f} | {default_ratio:.3f}x | {no_moves_ratio:.3f}x | {alloc_text} |")
        else:
            lines += ["| KB | Method | ns/op | Ratio | B/op |",
                      "| ---: | --- | ---: | ---: | ---: |"]
            for size in SIZES:
                for method in methods:
                    key = (size, method)
                    base = method.rsplit("_", 1)[0] + "_zjsonpatch"
                    score, alloc = results[key]
                    ratio = results[size, base][0] / score
                    alloc_text = f"{alloc:.1f}" if alloc is not None and math.isfinite(alloc) else "n/a"
                    lines.append(f"| {size} | {method} | {score:.1f} | {ratio:.3f}x | {alloc_text} |")
    if diff:
        lines += ["", "## Diff output quality", "",
                  "Bytes are actual library output serialization, not a normalized wire format.",
                  "", "| KB | Method | Operations | UTF-8 bytes |",
                  "| ---: | --- | ---: | ---: |"]
        for size in SIZES:
            for method in methods:
                ops, nbytes = quality[size, method]
                lines.append(f"| {size} | {method} | {ops} | {nbytes} |")
    args.output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Patch {args.profile}/{args.group}: verified {len(results)} cases.")


if __name__ == "__main__":
    main()
