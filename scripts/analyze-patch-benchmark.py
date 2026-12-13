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

DIFF_LABELS = {
    "sjf4j_indexed": ("SJF4J Indexed", "Map/List"),
    "sjf4j_myers": ("SJF4J Myers", "Map/List"),
    "zjsonpatch": ("zjsonpatch Default", "JsonNode"),
    "zjsonpatch_no_moves": ("zjsonpatch No Move/Copy", "JsonNode"),
}
APPLY_LABELS = {
    "inplace_map": ("SJF4J", "Map/List"),
    "inplace_tree": ("SJF4J", "JsonNode"),
    "inplace_zjsonpatch": ("zjsonpatch", "JsonNode"),
    "copy_map": ("SJF4J", "Map/List"),
    "copy_tree": ("SJF4J", "JsonNode"),
    "copy_zjsonpatch": ("zjsonpatch", "JsonNode"),
}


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
    if diff:
        lines += ["Input models differ by design: SJF4J uses Java Map/List; zjsonpatch uses Jackson2 JsonNode.",
                  "Both represent the same logical documents; parsing and representation setup are outside measurement.", ""]
    else:
        lines += ["Input models: SJF4J Map/List, SJF4J Jackson2 JsonNode, and zjsonpatch Jackson2 JsonNode.",
                  "Map/List and JsonNode are independently parsed from the same JSON bytes; no cross-model conversion is timed.", ""]
    fixtures = {}
    for size, source, target, forward, round_trip in re.findall(
            r"PATCH_FIXTURE (\d+) (\d+) (\d+) (\d+) (\d+)", args.log.read_text()):
        value = (int(source), int(target), int(forward), int(round_trip))
        if size in fixtures and fixtures[size] != value:
            raise ValueError(f"Inconsistent fixture: {size}")
        fixtures[size] = value
    if set(fixtures) != set(SIZES):
        raise ValueError("Missing fixture metadata")
    lines += ["| Nominal KB | Source bytes | Target bytes | Forward ops | Round-trip ops |",
              "| ---: | ---: | ---: | ---: | ---: |"]
    for size in SIZES:
        lines.append(f"| {size} | " + " | ".join(map(str, fixtures[size])) + " |")
    lines.append("")
    if args.profile == "smoke":
        lines += ["Smoke verifies correctness only; no timing ratios reported.", ""]
    else:
        lines += ["Full: Best 2 Mean of 3 fork means. Quick: single-fork diagnostic only."
                  if args.profile == "full" else "Quick: single-fork diagnostic only; not a baseline.",
                  "Speedup ratios are reported only between methods using the same input representation; no Map/List-to-JsonNode ratio is calculated.",
                  "B/op uses JMH's reported GC metric.", ""]
        if diff:
            lines += ["| KB | Implementation | Input | ns/op | vs SJF4J Indexed (Map/List) | vs zjsonpatch Default (JsonNode) | B/op |",
                      "| ---: | --- | --- | ---: | ---: | ---: | ---: |"]
            for size in SIZES:
                indexed = results[size, "sjf4j_indexed"][0]
                default = results[size, "zjsonpatch"][0]
                for method in methods:
                    score, alloc = results[size, method]
                    label, input_model = DIFF_LABELS[method]
                    if input_model == "Map/List":
                        indexed_ratio = f"{indexed / score:.3f}x"
                        default_ratio = "—"
                    else:
                        indexed_ratio = "—"
                        default_ratio = f"{default / score:.3f}x"
                    alloc_text = f"{alloc:.1f}" if alloc is not None and math.isfinite(alloc) else "n/a"
                    lines.append(f"| {size} | {label} | {input_model} | {score:.1f} | {indexed_ratio} | {default_ratio} | {alloc_text} |")
        else:
            lines += ["| KB | Mode | Implementation | Input | ns/op | Speedup vs zjsonpatch (JsonNode, same mode) | B/op |",
                      "| ---: | --- | --- | --- | ---: | ---: | ---: |"]
            for mode, mode_label in (("inplace", "In-place round-trip"), ("copy", "Copy apply")):
                for size in SIZES:
                    baseline = results[size, mode + "_zjsonpatch"][0]
                    for method in methods:
                        if not method.startswith(mode + "_"):
                            continue
                        score, alloc = results[size, method]
                        implementation, input_model = APPLY_LABELS[method]
                        ratio = f"{baseline / score:.3f}x" if input_model == "JsonNode" else "—"
                        alloc_text = f"{alloc:.1f}" if alloc is not None and math.isfinite(alloc) else "n/a"
                        lines.append(f"| {size} | {mode_label} | {implementation} | {input_model} | {score:.1f} | {ratio} | {alloc_text} |")
    if diff:
        lines += ["", "## Diff output quality", "",
                  "Operation count and bytes are collected outside the timed region.",
                  "Byte counts use each implementation's serializer; they are not a normalized wire format.",
                  "", "| KB | Implementation | Input | Operations | UTF-8 bytes |",
                  "| ---: | --- | --- | ---: | ---: |"]
        for size in SIZES:
            for method in methods:
                ops, nbytes = quality[size, method]
                label, input_model = DIFF_LABELS[method]
                lines.append(f"| {size} | {label} | {input_model} | {ops} | {nbytes} |")
    args.output.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"Patch {args.profile}/{args.group}: verified {len(results)} cases.")


if __name__ == "__main__":
    main()
