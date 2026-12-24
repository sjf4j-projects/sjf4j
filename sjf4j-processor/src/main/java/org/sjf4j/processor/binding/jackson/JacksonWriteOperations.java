package org.sjf4j.processor.binding.jackson;

import org.sjf4j.processor.binding.NativeWriteOperations;
import org.sjf4j.processor.type.Scalar;
import org.sjf4j.processor.code.JavaWriter;

/** Jackson native output instructions using the underlying JsonGenerator directly. */
public final class JacksonWriteOperations extends NativeWriteOperations {
    private final boolean jackson2;
    private final String nameType;
    private final String stringType;

    public JacksonWriteOperations(boolean jackson2) {
        super(jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2CompiledName"
                : "org.sjf4j.backend.jackson3.binding.Jackson3CompiledName", true);
        this.jackson2 = jackson2;
        String prefix = jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2"
                : "org.sjf4j.backend.jackson3.binding.Jackson3";
        nameType = prefix + "CompiledName";
        stringType = prefix + "CompiledString";
    }

    @Override protected String nativeGeneratorType() {
        return jackson2 ? "com.fasterxml.jackson.core.JsonGenerator" : "tools.jackson.core.JsonGenerator";
    }

    @Override protected boolean supportsStringMember() { return true; }
    @Override protected boolean directStringWrite() { return true; }
    @Override protected boolean encodedEnums() { return true; }
    @Override protected boolean nativeNumber() { return true; }

    private String fieldName() { return jackson2 ? "writeFieldName" : "writeName"; }

    @Override protected void beginObject(JavaWriter out) { call(out, "nativeGenerator", "writeStartObject", ""); }
    @Override protected void endObject(JavaWriter out) { call(out, "nativeGenerator", "writeEndObject", ""); }
    @Override protected void beginArray(JavaWriter out) { call(out, "nativeGenerator", "writeStartArray", ""); }
    @Override protected void endArray(JavaWriter out) { call(out, "nativeGenerator", "writeEndArray", ""); }
    @Override protected void writeNull(JavaWriter out, String generator) { call(out, generator, "writeNull", ""); }
    @Override protected void writeName(JavaWriter out, String expression) {
        call(out, "nativeGenerator", fieldName(), expression);
    }
    @Override protected void writeName(JavaWriter out, String name, String field) {
        call(out, "nativeGenerator", fieldName(), field + ".serializedName");
    }

    @Override protected void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                         Scalar scalar, boolean primitive, String expression) {
        switch (scalar) {
            case STRING: call(out, nativeGenerator, "writeString", expression); return;
            case NUMBER: call(out, nativeGenerator, "writeNumber", expression + ".toString()"); return;
            case BOOLEAN:
            case BYTE:
            case SHORT:
            case INT:
            case LONG:
            case FLOAT:
            case DOUBLE:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                call(out, nativeGenerator, scalar == Scalar.BOOLEAN ? "writeBoolean" : "writeNumber", expression);
                return;
            case CHARACTER:
                call(out, nativeGenerator, "writeString",
                        primitive ? "Character.toString(" + expression + ")" : expression + ".toString()");
                return;
            default: throw new AssertionError(scalar);
        }
    }

    @Override protected boolean nullableCharacter() { return true; }
    @Override protected void writeNullableCharacter(JavaWriter out, String nativeGenerator, String expression) {
        call(out, nativeGenerator, "writeString", expression + " == null ? null : " + expression + ".toString()");
    }

    @Override protected void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        out.line(helper + "(nativeGenerator, " + field + ", " + expression + ");");
    }

    @Override protected void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper + "(" + nativeGeneratorType()
                + " nativeGenerator, String value) throws java.io.IOException");
        call(out, "nativeGenerator", "writeString", "value");
        out.endBlock();
    }

    @Override protected void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        out.beginBlock("private static void " + helper + "(" + nativeGeneratorType()
                + " nativeGenerator, " + nameType + " name, String value) throws java.io.IOException");
        if (!includeNulls) out.beginBlock("if (value != null)");
        call(out, "nativeGenerator", fieldName(), "name.serializedName");
        call(out, "nativeGenerator", "writeString", "value");
        if (!includeNulls) out.endBlock();
        out.endBlock();
    }

    @Override protected void writeEnum(JavaWriter out, String generator, String nativeGenerator,
                                       String expression, String field) {
        call(out, nativeGenerator, "writeString", field + "[" + expression + ".ordinal()].serialized");
    }

    @Override protected void emitEnumField(JavaWriter out, String type, String field, String init) {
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
}
