package org.sjf4j.processor.streaming;

import org.sjf4j.processor.code.JavaWriter;

/** Jackson native output instructions. */
final class JacksonWriteOperations extends NativeWriteOperations {
    private final boolean jackson2;
    private final String prefix;
    JacksonWriteOperations(boolean jackson2) {
        super(jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2CompiledName"
                : "org.sjf4j.backend.jackson3.binding.Jackson3CompiledName");
        this.jackson2 = jackson2;
        this.prefix = jackson2 ? "com.fasterxml.jackson.core." : "tools.jackson.core.";
    }

    @Override public boolean encodedEnums() { return true; }
    @Override public boolean nullableCharacter() { return true; }
    @Override public void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        call(out, nativeGenerator, "writeString", expression + " == null ? null : " + expression + ".toString()");
    }

    @Override public String nativeGeneratorType() { return prefix + "JsonGenerator"; }
    @Override public void beginObject(JavaWriter out) { call(out, "nativeGenerator", "writeStartObject", ""); }
    @Override public void endObject(JavaWriter out) { call(out, "nativeGenerator", "writeEndObject", ""); }
    @Override public void beginArray(JavaWriter out) { call(out, "nativeGenerator", "writeStartArray", ""); }
    @Override public void endArray(JavaWriter out) { call(out, "nativeGenerator", "writeEndArray", ""); }
    @Override public boolean supportsStringMember() { return true; }

    @Override public void writeName(JavaWriter out, String expression) {
        call(out, "nativeGenerator", jackson2 ? "writeFieldName" : "writeName", expression);
    }

    @Override public void writeName(JavaWriter out, String name, String field) {
        writeName(out, field + ".serializedName");
    }

    @Override public void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        out.line(helper + "(nativeGenerator, " + field + ".serializedName, " + expression + ");");
    }

    @Override public void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        switch (scalar) {
            case NUMBER: call(out, generator, "writeNumber", expression); return;
            case STRING: call(out, nativeGenerator, "writeString", expression); return;
            case CHARACTER:
                call(out, nativeGenerator, "writeString", primitive
                        ? "Character.toString(" + expression + ")" : expression + ".toString()");
                return;
            case BOOLEAN: call(out, nativeGenerator, "writeBoolean", expression); return;
            default: call(out, nativeGenerator, "writeNumber", expression);
        }
    }

    @Override public void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, nativeGenerator, "writeString", field + "[" + expression + ".ordinal()]");
    }

    @Override public void emitEnumField(JavaWriter out, String type, String field, String init) {
        String encoded = prefix + "io.SerializedString";
        out.line("private static final " + encoded + "[] " + field
                + " = " + init + "();");
        out.beginBlock("private static " + encoded + "[] " + init + "()");
        out.line(type + "[] constants = " + type + ".values();");
        out.line(encoded + "[] result = new " + encoded + "[constants.length];");
        out.beginBlock("for (" + type + " constant : constants)");
        out.line("result[constant.ordinal()] = new " + encoded + "(constant.name());");
        out.endBlock();
        out.line("return result;");
        out.endBlock();
    }

    @Override public void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        String nameType = jackson2 ? prefix + "SerializableString" : prefix + "io.SerializedString";
        out.beginBlock("private static void " + helper + "(" + nativeGeneratorType()
                + " nativeGenerator, " + nameType + " name, String value) throws java.io.IOException");
        if (!includeNulls) out.beginBlock("if (value != null)");
        writeName(out, "name");
        call(out, "nativeGenerator", "writeString", "value");
        if (!includeNulls) out.endBlock();
        out.endBlock();
    }

    @Override public boolean nativeCodecWriter() { return true; }

    @Override public String codecRawMethod(String raw, boolean nativeWriter) {
        if (!nativeWriter) return super.codecRawMethod(raw, false);
        switch (raw) {
            case "java.lang.String": return "writeString";
            case "java.lang.Boolean": return "writeBoolean";
            case "java.lang.Byte":
            case "java.lang.Short":
            case "java.lang.Integer":
            case "java.lang.Long":
            case "java.lang.Float":
            case "java.lang.Double":
            case "java.math.BigInteger":
            case "java.math.BigDecimal": return "writeNumber";
            default: return null;
        }
    }

    @Override public String codecRawArgument(String raw, boolean nativeWriter) {
        if (nativeWriter && ("java.lang.Byte".equals(raw) || "java.lang.Short".equals(raw))) {
            return "((" + raw + ") rawValue).intValue()";
        }
        return super.codecRawArgument(raw, nativeWriter);
    }
}
