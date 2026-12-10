"""Isolate Users write bytecode changes in generated JMH binders only."""
import re
import sys
from pathlib import Path

source, dest, backend, mode = sys.argv[1:]
s = Path(source).read_text()
adapter = "Jackson2Generator" if backend == "jackson2" else "Jackson3Generator"
prefix = "com.fasterxml.jackson.core" if backend == "jackson2" else "tools.jackson.core"
names = ["_writeUsers", "_writeUserList", "_writeUser", "_writeFriendList", "_writeFriend", "_writeStringList"]
def method(name):
    pattern = r"(?m)^    private (?:static )?void " + re.escape(name) + r"\([^\n]*\) throws IOException \{\n[\s\S]*?^    \}"
    matches = list(re.finditer(pattern, s))
    assert len(matches) == 1, (name, len(matches))
    return matches[0].group()
def once(old, new):
    global s
    assert s.count(old) == 1, old
    s = s.replace(old, new, 1)
def cursor_only():
    global s
    for name in names:
        old = method(name)
        assert adapter + " generator, JsonGenerator nativeGenerator" in old, name
        once(old, old.replace(adapter + " generator, JsonGenerator nativeGenerator", "JsonGenerator nativeGenerator", 1))
    for name in names:
        s, count = re.subn(r"\b" + name + r"\(generator, nativeGenerator, ", name + "(nativeGenerator, ", s)
        assert count > 0, name
    for name in names:
        assert not re.search(r"\bgenerator\b", method(name)), name
def static_helpers():
    for name in names:
        old = method(name)
        once(old, old.replace("private void ", "private static void ", 1))
def concrete():
    global s
    extra = []
    for name in names + ["_writeString", "_writeStringMemberIncludeNulls"]:
        old = method(name)
        assert "JsonGenerator nativeGenerator" in old, name
        clone = old.replace("JsonGenerator nativeGenerator", prefix + ".json.UTF8JsonGenerator nativeGenerator", 1)
        for callee in names + ["_writeString", "_writeStringMemberIncludeNulls"]:
            clone = re.sub(r"\b" + callee + r"\(", callee + "Utf8(", clone)
        extra.append(clone)
    old = "_writeUsers(generator, nativeGenerator, value);"
    once(old, "if (nativeGenerator instanceof " + prefix + ".json.UTF8JsonGenerator) {\n"
         "                            _writeUsersUtf8(generator, (" + prefix + ".json.UTF8JsonGenerator) nativeGenerator, value);\n"
         "                        } else {\n"
         "                            " + old + "\n"
         "                        }")
    assert s.rstrip().endswith("}")
    s = s.rstrip()[:-1] + "\n\n" + "\n\n".join(extra) + "\n}\n"
if mode == "cursor":
    cursor_only()
elif mode == "static":
    static_helpers()
elif mode == "concrete":
    concrete()
else:
    raise ValueError(mode)
Path(dest).parent.mkdir(parents=True, exist_ok=True)
Path(dest).write_text(s)
