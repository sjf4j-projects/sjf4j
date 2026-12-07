"""Compare exact cases by within-revision reference/SJF4J latency ratios."""
import json
import math
import sys
from pathlib import Path
from statistics import mean

group, root = sys.argv[1], Path(sys.argv[2])
labels = ("before", "runtime", "current")
expected = {"schema": 10, "map": 45, "jsonnode": 45, "pojo": 20,
            "parse": 14, "gson-write": 24, "native-jackson2-write": 12}[group]


def read(label):
    native = group.startswith("native-")
    paths = [root / f"{label}-{i}.json" for i in range(1, 4)] if native else [root / f"{label}.json"]
    results = {}
    for path in paths:
        seen = set()
        for row in json.loads(path.read_text()):
            name = row["benchmark"].rsplit(".", 1)[-1]
            params = tuple(sorted(row.get("params", {}).items()))
            key = name, params
            assert key not in seen, key
            seen.add(key)
            metric = row["primaryMetric"]
            if native:
                samples = [metric["score"]]
            else:
                raw = metric["rawData"]
                assert len(raw) == 3 and all(len(fork) == 5 for fork in raw), key
                samples = [mean(fork) for fork in raw]
            assert all(math.isfinite(v) and v > 0 for v in samples), key
            results.setdefault(key, []).extend(samples)
        assert len(seen) == expected, (path, len(seen), expected)
    assert len(results) == expected and all(len(v) == 3 for v in results.values())
    return {k: mean(sorted(v)[:2]) for k, v in results.items()}


def reference(key):
    name, params = key
    if group == "schema":
        ref = {
            "jsonNode_isValid_runtime": "jsonNode_isValid_networknt",
            "map_isValid_runtime": "map_isValid_compiled",
            "pojo_isValid_runtime": "pojo_isValid_compiled",
            "roundtrip_compiled": "roundtrip_jackson",
            "roundtrip_isValid_compiled": "roundtrip_jackson",
            "roundtrip_isValid_runtime": "roundtrip_isValid_compiled",
        }.get(name)
        return (ref, params) if ref else None
    if group == "parse":
        return ("parse_jayway", params) if name == "parse_sjf4j" else None
    if group in ("map", "jsonnode"):
        return (name.rsplit("_", 1)[0] + "_jayway", params) if not name.endswith("_jayway") else None
    if group == "pojo":
        return (name.rsplit("_", 1)[0] + "_compiled", params) if name.endswith("_runtime") else None
    if dict(params)["implementation"] == "native":
        return None
    return name, tuple((k, "native" if k == "implementation" else v) for k, v in params)


data = {label: read(label) for label in labels}
assert all(set(data[label]) == set(data["before"]) for label in labels)
print(f"# Optional ratio diagnostics: {group}")
print()
print("Best 2 of 3 forks/processes, same runner for all three revisions. Higher ratios are better. Diagnostic only; not a replacement Full baseline.")
print("Schema Map/POJO and POJO Path use Compiled latency / Runtime latency; roundtrip comparisons have distinct validation semantics.")
print()
print("| Case | Reference | Before | Runtime Optional | Change | Current | Change vs before |")
print("| --- | --- | ---: | ---: | ---: | ---: | ---: |")
for key in sorted(data["before"]):
    ref = reference(key)
    if ref is None:
        continue
    values = [data[label][ref] / data[label][key] for label in labels]
    a, b, c = values
    name, params = key
    case = name + (" " + ", ".join(f"{k}={v}" for k, v in params) if params else "")
    ref_name = ref[0] if group not in ("gson-write", "native-jackson2-write") else "native"
    print(f"| {case} | {ref_name} | {a:.3f}x | {b:.3f}x | {(b/a-1)*100:+.1f}% | {c:.3f}x | {(c/a-1)*100:+.1f}% |")
