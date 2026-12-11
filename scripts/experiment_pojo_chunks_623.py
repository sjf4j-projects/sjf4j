"""Split only the generated Users.User writer at whole-member boundaries."""
import re
import sys
from pathlib import Path

src, dest, width = sys.argv[1:]
width = int(width)
assert width in (4, 8, 12)
s = Path(src).read_text()
pat = r"(?m)^    private void _writeUser(\([^\n]*\) throws IOException) \{\n([\s\S]*?)^    \}"
matches = list(re.finditer(pat, s))
assert len(matches) == 1
m = matches[0]
sig = m.group(1)
lines = m.group(2).splitlines(keepends=True)
assert lines[0].strip() == "nativeGenerator.writeStartObject();"
assert lines[-1].strip() == "nativeGenerator.writeEndObject();"
body = lines[1:-1]

# Each property starts with either its local getter or a direct primitive name.
# Container null branches stay inside the same chunk.
starts = []
for i, line in enumerate(body):
    if re.fullmatch(r"        (?:String|List<[^>]+>) \w+ = value\.get\w+\(\);\n", line) or re.fullmatch(r"        nativeGenerator\.write(?:FieldName|Name)\(USER_\w+\);\n", line):
        starts.append(i)
assert len(starts) == 22 and starts[0] == 0, starts
starts.append(len(body))
members = ["".join(body[a:b]) for a,b in zip(starts,starts[1:])]
assert "".join(members) == "".join(body)
assert all(x.count("{") == x.count("}") for x in members)
chunks = [members[i:i+width] for i in range(0,len(members),width)]
root = "    private void _writeUser" + sig + " {\n" + lines[0]
helpers = []
for i, chunk in enumerate(chunks,1):
    name = "_writeUserPart" + str(i)
    assert name not in s
    root += "        " + name + "(generator, nativeGenerator, value);\n"
    helpers.append("    private void " + name + sig + " {\n" + "".join(chunk) + "    }")
root += lines[-1] + "    }"
out = s[:m.start()] + root + "\n\n" + "\n\n".join(helpers) + s[m.end():]
dest = Path(dest)
dest.parent.mkdir(parents=True, exist_ok=True)
dest.write_text(out)
print(f"Split 22 properties into {[len(c) for c in chunks]}")
