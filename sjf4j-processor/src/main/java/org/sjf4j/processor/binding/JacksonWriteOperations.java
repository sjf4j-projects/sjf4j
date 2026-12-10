package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** Native Jackson generator instructions with prepared names and enum strings. */
final class JacksonWriteOperations extends NativeWriteOperations {
    private final String generatorType;
    private final String stringType;
    private final String generatorAdapter;
    private final String nameMethod;

    JacksonWriteOperations(boolean jackson2) {
        super(jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2CompiledName"
                : "org.sjf4j.backend.jackson3.binding.Jackson3CompiledName");
        String prefix = jackson2 ? "com.fasterxml.jackson.core" : "tools.jackson.core";
        generatorType = prefix + ".JsonGenerator";
        stringType = prefix + ".io.SerializedString";
        generatorAdapter = jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2Generator"
                : "org.sjf4j.backend.jackson3.binding.Jackson3Generator";
        nameMethod = jackson2 ? "writeFieldName" : "writeName";
    }

    @Override String nativeGeneratorType() { return generatorType; }
    @Override boolean supportsStringMember() { return true; }
    @Override boolean encodedEnums() { return true; }
    @Override boolean nativeNumber() { return true; }

    @Override void beginObject(JavaWriter out) { call(out, "nativeGenerator", "writeStartObject", ""); }
    @Override void endObject(JavaWriter out) { call(out, "nativeGenerator", "writeEndObject", ""); }
    @Override void beginArray(JavaWriter out) { call(out, "nativeGenerator", "writeStartArray", ""); }
    @Override void endArray(JavaWriter out) { call(out, "nativeGenerator", "writeEndArray", ""); }
    @Override void writeName(JavaWriter out, String expression) {
        call(out, "nativeGenerator", nameMethod, expression);
    }
    @Override void writeName(JavaWriter out, String name, String field) {
        writeName(out, field == null ? JavaWriter.stringLiteral(name) : field + ".serializedName");
    }

    @Override void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        // A root delegating directly to a structural helper owns no native local yet.
        writeNull(out, nativeGenerator == null ? generator : nativeGenerator);
    }

    @Override void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                               Scalar scalar, boolean primitive, String expression) {
        switch (scalar) {
            case STRING: call(out, nativeGenerator, "writeString", expression); return;
            case CHARACTER:
                call(out, nativeGenerator, "writeString", primitive
                        ? "Character.toString(" + expression + ")" : expression + ".toString()");
                return;
            case BOOLEAN:
                call(out, nativeGenerator, "writeBoolean", primitive ? expression : expression + ".booleanValue()");
                return;
            case BYTE:
            case SHORT:
                call(out, nativeGenerator, "writeNumber", primitive
                        ? "(short) (" + expression + ")" : expression + ".shortValue()");
                return;
            case INT: case LONG: case FLOAT: case DOUBLE:
                call(out, nativeGenerator, "writeNumber", primitive ? expression
                        : expression + "." + scalar.name().toLowerCase(java.util.Locale.ROOT) + "Value()");
                return;
            case BIG_INTEGER: case BIG_DECIMAL:
                call(out, nativeGenerator, "writeNumber", expression); return;
            case NUMBER:
                call(out, generatorAdapter, "writeNativeNumber", nativeGenerator + ", " + expression); return;
            default: throw new AssertionError(scalar);
        }
    }

    @Override boolean nullableCharacter() { return true; }
    @Override void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        call(out, nativeGenerator, "writeString", expression + " == null ? null : " + expression + ".toString()");
    }

    @Override void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        out.line(helper + "(nativeGenerator, " + field + ".serializedName, " + expression + ");");
    }

    @Override void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper + "(" + generatorType
                + " nativeGenerator, String value) throws java.io.IOException");
        call(out, "nativeGenerator", "writeString", "value");
        out.endBlock();
    }

    @Override void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        out.beginBlock("private static void " + helper + "(" + generatorType
                + " nativeGenerator, " + stringType + " name, String value) throws java.io.IOException");
        if (!includeNulls) out.beginBlock("if (value != null)");
        call(out, "nativeGenerator", nameMethod, "name");
        call(out, "nativeGenerator", "writeString", "value");
        if (!includeNulls) out.endBlock();
        out.endBlock();
    }

    @Override void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, nativeGenerator, "writeString", field + "[" + expression + ".ordinal()]");
    }

    @Override void emitEnumField(JavaWriter out, String type, String field, String init) {
        out.line("private static final " + stringType + "[] " + field + " = " + init + "();");
        out.beginBlock("private static " + stringType + "[] " + init + "()");
        out.line(type + "[] constants = " + type + ".values();");
        out.line(stringType + "[] result = new " + stringType + "[constants.length];");
        out.beginBlock("for (" + type + " constant : constants)");
        out.line("result[constant.ordinal()] = new " + stringType + "(constant.name());");
        out.endBlock();
        out.line("return result;");
        out.endBlock();
    }

    @Override boolean nativeCodecWriter() { return true; }

    @Override String codecRawMethod(String raw, boolean nativeWriter) {
        if (!nativeWriter) return super.codecRawMethod(raw, false);
        switch (raw) {
            case "java.lang.String": return "writeString";
            case "java.lang.Boolean": return "writeBoolean";
            case "java.lang.Byte": case "java.lang.Short": case "java.lang.Integer":
            case "java.lang.Long": case "java.lang.Float": case "java.lang.Double":
            case "java.math.BigInteger": case "java.math.BigDecimal": return "writeNumber";
            default: return null;
        }
    }

    @Override String nativeCodecConstant(BindingValue value) {
        return standardStringCodec(value);
    }

    @Override void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        call(out, nativeWriter, "writeString", "UUID_CODEC".equals(constant)
                ? "org.sjf4j.value.FastUuid.toString(" + expression + ")" : expression + ".toString()");
    }
}
