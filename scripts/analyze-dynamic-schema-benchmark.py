"""Validate complete JMH results and report within-run latency ratios."""
import itertools
import json
import math
import pathlib
import statistics
import sys


def load(path, expected, params, unit, profile):
    rows = json.loads(path.read_text(encoding="utf-8"))
    results = {}
    for row in rows:
        key = (row["benchmark"].rsplit(".", 1)[-1],
               *(row["params"][name] for name in params))
        if key in results:
            raise ValueError(f"Duplicate case: {key}")
        metric = row["primaryMetric"]
        score = metric["score"]
        if metric["scoreUnit"] != unit or not math.isfinite(score) or score <= 0:
            raise ValueError(f"Invalid metric: {key}")
        if profile != "smoke":
            forks = 3 if profile == "full" else 1
            iterations = 5 if profile == "full" or unit == "ms/op" else 3
            raw = metric["rawData"]
            if len(raw) != forks or any(len(fork) != iterations for fork in raw):
                raise ValueError(f"Incomplete measurements: {key}")
            if any(not math.isfinite(v) or v <= 0 for fork in raw for v in fork):
                raise ValueError(f"Invalid raw measurements: {key}")
            if profile == "full":
                score = statistics.mean(sorted(statistics.mean(fork) for fork in raw)[:2])
        results[key] = score
    if set(results) != expected:
        raise ValueError(f"Unexpected or missing cases: {set(results) ^ expected}")
    return results


def main():
    directory = pathlib.Path(sys.argv[1])
    profile = sys.argv[2]
    if profile not in {"smoke", "quick", "full"}:
        raise ValueError(profile)
    shapes = ("simple", "nested")
    inputs = ("valid", "invalid")
    methods = ("runtime", "apt", "dynamic", "networknt")
    v = load(directory / "validation.json", set(itertools.product(methods, shapes, inputs)),
             ("shape", "input"), "ns/op", profile)
    c = load(directory / "compilation.json",
             set(itertools.product(("formulate", "formulateParsed", "compile"), shapes)), ("shape",), "ms/op", profile)
    print(f"# Dynamic Schema — {profile}")
    print()
    if profile == "smoke":
        print("All 16 validation and 6 compilation cases completed. Smoke timings are not a performance result.")
        return
    print("Best 2 Mean (3 forks)." if profile == "full" else "Diagnostic JMH mean (1 fork).")
    print()
    print("| Schema | Input | NetworkNT / Runtime | NetworkNT / APT | NetworkNT / Dynamic | APT / Dynamic |")
    print("| --- | --- | ---: | ---: | ---: | ---: |")
    for shape, inp in itertools.product(shapes, inputs):
        n, r, a, d = (v[(m, shape, inp)] for m in ("networknt", "runtime", "apt", "dynamic"))
        print(f"| {shape} | {inp} | {n/r:.2f}x | {n/a:.2f}x | {n/d:.2f}x | {a/d:.2f}x |")
    print()
    print("| Schema | Runtime preparation: parse + plan (ms) | Pure planning (ms) | Dynamic compilation (ms) | Break-even calls (valid) |")
    print("| --- | ---: | ---: | ---: | ---: |")
    for shape in shapes:
        f, plan, comp = (c[(m, shape)] for m in ("formulate", "formulateParsed", "compile"))
        saved = v[("runtime", shape, "valid")] - v[("dynamic", shape, "valid")]
        extra = max(0.0, comp - f)
        calls = str(math.ceil(extra * 1e6 / saved)) if saved > 0 else "not reached"
        print(f"| {shape} | {f:.3f} | {plan:.3f} | {comp:.3f} | {calls} |")
    print()
    print("Ratios >1 favor the denominator. Runtime preparation includes JSON parsing; pure planning starts from a parsed schema. Break-even is an estimate from these timings.")


if __name__ == "__main__":
    main()
