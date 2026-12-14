package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.Scalar;

import org.sjf4j.processor.code.JavaWriter;

/** Jackson native output through the concrete backend generator, with prepared names and strings. */
final class JacksonWriteOperations extends WriteOperations {
    private final String generatorType;
    private final String nameType;
    private final String stringType;

    JacksonWriteOperations(boolean jackson2) {
        super(jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2CompiledName"
                : "org.sjf4j.backend.jackson3.binding.Jackson3CompiledName");
        String prefix = jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2"
                : "org.sjf4j.backend.jackson3.binding.Jackson3";
        generatorType = prefix + "Generator";
        nameType = prefix + "CompiledName";
        stringType = prefix + "CompiledString";
    }

    @Override boolean directOutput() { return true; }
    @Override boolean writesNullableValues() { return false; }
    @Override boolean indexedListTraversal() { return true; }
    @Override boolean explicitObjectSeparators() { return false; }
    @Override boolean explicitArraySeparators() { return false; }
    @Override boolean supportsStringMember() { return true; }
    @Override boolean encodedEnums() { return true; }

    @Override void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        switch (scalar) {
            case STRING: call(out, generator, "writeString", expression); return;
            case NUMBER: call(out, generator, "writeNumber", expression); return;
            case BIG_INTEGER: call(out, generator, "writeBigIntegerValue", expression); return;
            case BIG_DECIMAL: call(out, generator, "writeBigDecimalValue", expression); return;
            default: super.writeScalar(out, generator, nativeGenerator, scalar, true, expression);
        }
    }

    @Override boolean nullableCharacter() { return true; }
    @Override void writeNullableCharacter(JavaWriter out, String generator, String expression) {
        call(out, generator, "writeChar", expression);
    }

    @Override void writeStringMember(JavaWriter out, String helper, String field, String expression) {
        out.line(helper + "(generator, " + field + ", " + expression + ");");
    }

    @Override void emitStringHelper(JavaWriter out, String helper) {
        out.beginBlock("private static void " + helper + "(" + generatorType
                + " generator, String value) throws java.io.IOException");
        call(out, "generator", "writeString", "value");
        out.endBlock();
    }

    @Override void emitStringMemberHelper(JavaWriter out, String helper, boolean includeNulls) {
        out.beginBlock("private static void " + helper + "(" + generatorType
                + " generator, " + nameType + " name, String value) throws java.io.IOException");
        if (!includeNulls) out.beginBlock("if (value != null)");
        call(out, "generator", "writeName", "name");
        call(out, "generator", "writeString", "value");
        if (!includeNulls) out.endBlock();
        out.endBlock();
    }

    @Override void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, generator, "writeEncodedString", field + "[" + expression + ".ordinal()]");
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

    @Override String codecRawMethod(String raw, boolean nativeWriter) {
        if (nativeWriter) return null;
        switch (raw) {
            case "java.lang.String": return "writeString";
            case "java.math.BigInteger": return "writeBigInteger";
            case "java.math.BigDecimal": return "writeBigDecimal";
            default: return super.codecRawMethod(raw, false);
        }
    }
}
