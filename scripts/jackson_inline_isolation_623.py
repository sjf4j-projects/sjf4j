"""Find concrete Jackson overloads and build exact HotSpot diagnostic directives."""
import re
import sys
from pathlib import Path

if sys.argv[1] == "verify":
    backend, output = sys.argv[2:]
    output = Path(output)
    name = "writeFieldName" if backend == "jackson2" else "writeName"
    checks = {"helper": ["NativeWriteSupport::writeStringMemberIncludeNulls"],
              "name": ["UTF8JsonGenerator::" + name],
              "string": ["UTF8JsonGenerator::writeString"],
              "both": ["UTF8JsonGenerator::" + name, "UTF8JsonGenerator::writeString"]}
    lines = ["", "## Observed JIT directive matches (10KB diagnostics)", "",
             "| Variant | Target | Log entries blocked by CompileCommand |",
             "|---|---|---:|"]
    for variant, targets in checks.items():
        log = (output / f"jit-{variant}-10.log").read_text(errors="replace")
        for target in targets:
            n = sum(target in line and "disallowed by CompileCommand" in line
                    for line in log.splitlines())
            lines.append(f"| {variant} | {target} | {n if n else 'UNVERIFIED'} |")
    (output / "inline-verification.txt").write_text("\n".join(lines) + "\n")
    sys.exit(0)

backend, methods, output = sys.argv[1:]
output = Path(output)
prefix = "com.fasterxml.jackson.core" if backend == "jackson2" else "tools.jackson.core"
owner = prefix + ".json.UTF8JsonGenerator"
name = "writeFieldName" if backend == "jackson2" else "writeName"
lines = Path(methods).read_text().splitlines()
def flags(method, parameter):
    result = []
    for i, line in enumerate(lines[:-1]):
        if re.search(r"\b" + method + r"\(", line):
            desc = lines[i + 1].strip()
            if desc.startswith("descriptor: (" + parameter + ")"):
                result.append("-XX:CompileCommand=dontinline," + owner + "::" +
                              method + "," + desc.split("descriptor: ", 1)[1])
    assert result, (owner, method, parameter)
    return list(dict.fromkeys(result))
name_flags = flags(name, "L" + prefix.replace(".", "/") + "/SerializableString;")
string_flags = flags("writeString", "Ljava/lang/String;")
helper = ("-XX:CompileCommand=dontinline,org.sjf4j.backend." + backend +
          ".binding.Jackson" + backend[-1] + "NativeWriteSupport::writeStringMemberIncludeNulls")
for variant, commands in {
    "shared": [], "helper": [helper], "name": name_flags,
    "string": string_flags, "both": name_flags + string_flags
}.items():
    (output / f"flags-{variant}.txt").write_text(" ".join(commands) + "\n")
