package org.sjf4j.processor.binding.fastjson2;

import org.sjf4j.processor.binding.NativeWriteOperations;

import org.sjf4j.processor.type.Scalar;

import org.sjf4j.processor.code.JavaWriter;

/** Fastjson2 native output instructions for a UTF-8 or UTF-16 writer. */
public final class Fastjson2WriteOperations extends NativeWriteOperations {
    private final boolean utf8;
    public Fastjson2WriteOperations(boolean utf8) {
        super("org.sjf4j.backend.fastjson2.binding.Fastjson2CompiledName", true);
        this.utf8 = utf8;
    }
    @Override protected boolean bufferedOutput() { return true; }
    @Override protected boolean encodedEnums() { return true; }
    @Override protected String modeSuffix() { return utf8 ? "Utf8" : "Utf16"; }
    @Override protected NativeWriteOperations forOutput(boolean utf8) {
        return this.utf8 == utf8 ? this : new Fastjson2WriteOperations(utf8);
    }
    @Override protected void writeHelperNull(JavaWriter out, String generator, String nativeGenerator) {
        writeNull(out, nativeGenerator);
    }
    @Override protected String bufferedResult(String generator) {
        return generator + (utf8 ? ".toBytes()" : ".toString()");
    }

    @Override protected String nativeGeneratorType() { return "com.alibaba.fastjson2.JSONWriter"; }
    @Override protected void beginObject(JavaWriter out) { call(out, "nativeGenerator", "startObject", ""); }
    @Override protected void endObject(JavaWriter out) { call(out, "nativeGenerator", "endObject", ""); }
    @Override protected void beginArray(JavaWriter out) { call(out, "nativeGenerator", "startArray", ""); }
    @Override protected void endArray(JavaWriter out) { call(out, "nativeGenerator", "endArray", ""); }
    @Override protected boolean explicitArraySeparators() { return true; }
    @Override protected void beforeArrayElement(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " != 0)");
        call(out, "nativeGenerator", "writeComma", "");
        out.endBlock();
    }
    @Override protected void writeName(JavaWriter out, String expression) {
        call(out, "nativeGenerator", "writeName", expression);
        call(out, "nativeGenerator", "writeColon", "");
    }

    /** Native name APIs already insert object separators. */
    @Override protected void writeName(JavaWriter out, String name, String field) {
        if (fixedRawName(name)) {
            int length = name.length();
            String args = field + ".rawName0";
            if (length == 9) args += ", (int) " + field + ".rawName1";
            else if (length > 9) args += ", " + field + ".rawName1";
            call(out, "nativeGenerator", "writeName" + length + "Raw", args);
        } else {
            call(out, "nativeGenerator", "writeNameRaw", field + (utf8 ? ".rawNameUtf8" : ".rawNameUtf16"));
        }
    }

    private static boolean fixedRawName(String name) {
        int length = name.length();
        if (length < 2 || length > 16) return false;
        for (int i = 0; i < length; i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c > 0x7E || c == '"' || c == '\\') return false;
        }
        return true;
    }

    @Override protected void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        if (scalar == Scalar.NUMBER) {
            call(out, "org.sjf4j.backend.fastjson2.binding.Fastjson2Generator", "writeNativeNumber", nativeGenerator + ", " + expression);
            return;
        }
        if (scalar == Scalar.CHARACTER) {
            call(out, nativeGenerator, "writeString", primitive
                    ? "Character.toString(" + expression + ")" : expression + ".toString()");
            return;
        }
        String method;
        String suffix = "";
        switch (scalar) {
            case STRING: method = "writeString"; break;
            case BOOLEAN: method = "writeBool"; suffix = ".booleanValue()"; break;
            case BYTE: method = "writeInt8"; suffix = ".byteValue()"; break;
            case SHORT: method = "writeInt16"; suffix = ".shortValue()"; break;
            case INT: method = "writeInt32"; suffix = ".intValue()"; break;
            case LONG: method = "writeInt64"; suffix = ".longValue()"; break;
            case FLOAT: method = "writeFloat"; suffix = ".floatValue()"; break;
            case DOUBLE: method = "writeDouble"; suffix = ".doubleValue()"; break;
            case BIG_INTEGER: method = "writeBigInt"; break;
            case BIG_DECIMAL: method = "writeDecimal"; break;
            default: throw new AssertionError(scalar);
        }
        call(out, nativeGenerator, method, expression + (primitive ? "" : suffix));
    }

    @Override protected void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        String encoded = field + "[" + expression + ".ordinal()]";
        if (utf8) call(out, nativeGenerator, "writeRaw", encoded);
        else {
            out.line("char[] encoded = " + encoded + ";");
            call(out, nativeGenerator, "writeRaw", "encoded, 0, encoded.length");
        }
    }

    @Override protected void emitEnumField(JavaWriter out, String type, String field, String init) {
        String elementType = utf8 ? "byte" : "char";
        out.line("private static final " + elementType + "[][] " + field
                + " = " + init + "();");
        out.beginBlock("private static " + elementType + "[][] " + init + "()");
        out.line(type + "[] constants = " + type + ".values();");
        out.line(elementType + "[][] result = new " + elementType + "[constants.length][];");
        out.line("org.sjf4j.binding.simple.SimpleJsonBinder jsonStrings = "
                + "new org.sjf4j.binding.simple.SimpleJsonBinder();");
        out.beginBlock("for (" + type + " constant : constants)");
        out.line("String quoted = jsonStrings.writeNodeAsString(constant.name());");
        out.line("result[constant.ordinal()] = " + (utf8
                ? "quoted.getBytes(java.nio.charset.StandardCharsets.UTF_8);"
                : "quoted.toCharArray();"));
        out.endBlock();
        out.line("return result;");
        out.endBlock();
    }

    @Override protected boolean nativeNumber() { return true; }
    @Override protected boolean nativeCodecWriter() { return true; }


    @Override protected void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        String method;
        switch (constant) {
            case "UUID_CODEC": method = "writeUUID"; break;
            case "LOCAL_DATE": method = "writeLocalDate"; break;
            case "INSTANT_STR": method = "writeInstant"; break;
            case "LOCAL_DATE_TIME":
                call(out, nativeWriter, "writeString", expression + ".toString()");
                return;
            case "LOCAL_TIME": method = "writeNativeLocalTime"; break;
            case "OFFSET_DATE_TIME": method = "writeNativeOffsetDateTime"; break;
            case "OFFSET_TIME": method = "writeNativeOffsetTime"; break;
            case "ZONED_DATE_TIME": method = "writeNativeZonedDateTime"; break;
            default: throw new AssertionError(constant);
        }
        if (method.startsWith("writeNative")) {
            call(out, "org.sjf4j.backend.fastjson2.binding.Fastjson2Generator", method,
                    nativeWriter + ", " + expression);
        } else {
            call(out, nativeWriter, method, expression);
        }
    }

    @Override protected String codecRawMethod(String raw, boolean nativeWriter) {
        if (!nativeWriter) return super.codecRawMethod(raw, false);
        switch (raw) {
            case "java.lang.String": return "writeString";
            case "java.lang.Boolean": return "writeBool";
            case "java.lang.Byte": return "writeInt8";
            case "java.lang.Short": return "writeInt16";
            case "java.lang.Integer": return "writeInt32";
            case "java.lang.Long": return "writeInt64";
            case "java.lang.Float": return "writeFloat";
            case "java.lang.Double": return "writeDouble";
            case "java.math.BigInteger": return "writeBigInt";
            case "java.math.BigDecimal": return "writeDecimal";
            default: return null;
        }
    }

    @Override protected String bufferedGeneratorType() {
        return "org.sjf4j.backend.fastjson2.binding.Fastjson2Generator";
    }

    @Override protected String createBufferedGenerator() {
        return utf8 ? "createGeneratorUtf8()" : "createGenerator()";
    }

    @Override protected String supportsEncodedNames(String nativeGenerator) {
        return "org.sjf4j.backend.fastjson2.binding.Fastjson2Binder."
                + (utf8 ? "supportsRawUtf8Names(" : "supportsRawUtf16Names(") + nativeGenerator + ")";
    }

    @Override protected void flushBufferedOutput(JavaWriter out, String nativeGenerator, String target) {
        call(out, nativeGenerator, "flushTo", target);
    }
}
