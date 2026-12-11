"""Benchmark-only source overlays; each experiment starts from shared support."""
import re
import sys
from pathlib import Path

src, support_src, output, backend, variant = sys.argv[1:]
src, support_src, output = map(Path, (src, support_src, output))
s, support = src.read_text(), support_src.read_text()
cls = "Jackson2NativeWriteSupport" if backend == "jackson2" else "Jackson3NativeWriteSupport"
name = "writeFieldName" if backend == "jackson2" else "writeName"
def replace_once(text, old, new):
    assert text.count(old) == 1, old
    return text.replace(old, new, 1)
if variant == "nullbranch":
    support = replace_once(support,
        "        generator." + name + "(name);\n        generator.writeString(value);\n    }",
        "        generator." + name + "(name);\n"
        "        if (value == null) generator.writeNull();\n"
        "        else generator.writeString(value);\n    }")
elif variant == "scalar":
    for field, getter, typ, operation in [
        ("INDEX", "Index", "int", "writeNumber"),
        ("AGE", "Age", "int", "writeNumber"),
        ("IS_ACTIVE", "IsActive", "boolean", "writeBoolean"),
        ("LATITUDE", "Latitude", "double", "writeNumber"),
        ("LONGITUDE", "Longitude", "double", "writeNumber"),
    ]:
        method = "write" + typ.capitalize() + "Member"
        old = "        nativeGenerator." + name + "(USER_" + field + ");\n" + \
              "        nativeGenerator." + operation + "(value.get" + getter + "());"
        s = replace_once(s, old, "        " + cls + "." + method +
            "(nativeGenerator, USER_" + field + ", value.get" + getter + "());")
    methods = []
    for typ, op in [("int", "writeNumber"), ("boolean", "writeBoolean"), ("double", "writeNumber")]:
        methods.append("    public static void write" + typ.capitalize() +
            "Member(JsonGenerator generator, SerializedString name, " + typ + " value) throws IOException {\n"
            "        generator." + name + "(name);\n        generator." + op + "(value);\n    }\n")
    support = support.rstrip()[:-1] + "\n" + "\n".join(methods) + "}\n"
elif variant == "list":
    old = "        List<String> tags = value.getTags();\n" \
        "        if (tags == null) {\n" \
        "            nativeGenerator." + name + "(USER_TAGS);\n" \
        "            nativeGenerator.writeNull();\n" \
        "        } else {\n" \
        "            nativeGenerator." + name + "(USER_TAGS);\n" \
        "            _writeStringList(generator, nativeGenerator, tags);\n" \
        "        }"
    s = replace_once(s, old, "        " + cls +
        ".writeStringListMemberIncludeNulls(nativeGenerator, USER_TAGS, value.getTags());")
    support = support.rstrip()[:-1] + """
    public static void writeStringListMemberIncludeNulls(JsonGenerator generator, SerializedString name,
                                                        java.util.List<String> value) throws IOException {
        generator.""" + name + """(name);
        if (value == null) {
            generator.writeNull();
            return;
        }
        generator.writeStartArray();
        if (value instanceof java.util.RandomAccess) {
            for (int i = 0, n = value.size(); i < n; i++) {
                generator.writeString(value.get(i));
            }
        } else {
            for (String element : value) {
                generator.writeString(element);
            }
        }
        generator.writeEndArray();
    }
}
"""
else:
    raise ValueError(variant)
output.mkdir(parents=True, exist_ok=True)
(output / src.name).write_text(s)
(output / support_src.name).write_text(support)
