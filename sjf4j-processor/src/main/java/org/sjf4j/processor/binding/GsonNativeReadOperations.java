package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** Native Gson JsonReader traversal; no streaming wrapper calls inside the graph. */
final class GsonNativeReadOperations extends ReadOperations {
    private static final String SUPPORT = "org.sjf4j.backend.gson.binding.GsonNativeReadSupport";

    @Override boolean nativeOnly() { return true; }
    @Override boolean nativeContainers() { return true; }
    @Override boolean supportsScalar(Scalar scalar) { return true; }
    @Override boolean supportsSet() { return true; }
    @Override boolean supportsArray() { return true; }
    @Override boolean supportsMap() { return true; }
    @Override boolean supportsRaw() { return true; }
    @Override boolean nativeEnums() { return true; }
    @Override String nativeParserType() { return "com.google.gson.stream.JsonReader"; }
    @Override String nativeParser(String wrapper) { return wrapper + ".nativeParser()"; }

    @Override void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) {
            emitNullCheck(out, onNull);
            out.line("parser.beginObject();");
        }
    }
    @Override void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) {
            emitNullCheck(out, onNull);
            out.line("parser.beginArray();");
        }
    }
    @Override void emitNullCheck(JavaWriter out, String onNull) {
        out.beginBlock("if (" + SUPPORT + ".readIfNull(parser))");
        out.line(onNull);
        out.endBlock();
    }
    @Override void emitNativeMapLoopStart(JavaWriter out) {
        emitLoop(out, "endObject");
        out.line("String name = parser.nextName();");
    }
    @Override void emitArrayLoopStart(JavaWriter out) {
        emitLoop(out, "endArray");
    }
    private void emitLoop(JavaWriter out, String end) {
        out.beginBlock("while (true)");
        out.beginBlock("if (!parser.hasNext())");
        out.line("parser." + end + "();");
        out.line("break;");
        out.endBlock();
    }
    @Override void emitSkip(JavaWriter out, String parser) {
        out.line(SUPPORT + ".skip(" + parser + ");");
    }

    @Override String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        String read;
        switch (scalar) {
            case STRING: return SUPPORT + ".readString(" + parser + ")";
            case CHARACTER: return SUPPORT + (primitive ? ".readCharValue(" : ".readChar(") + parser + ")";
            case BOOLEAN: read = parser + ".nextBoolean()"; break;
            case BYTE: read = "org.sjf4j.util.Numbers.toByte(" + parser + ".nextInt())"; break;
            case SHORT: read = "org.sjf4j.util.Numbers.toShort(" + parser + ".nextInt())"; break;
            case INT: read = parser + ".nextInt()"; break;
            case LONG: read = parser + ".nextLong()"; break;
            case FLOAT: read = "org.sjf4j.util.Numbers.toFloat(" + parser + ".nextDouble())"; break;
            case DOUBLE: read = parser + ".nextDouble()"; break;
            case NUMBER: read = "org.sjf4j.util.Numbers.parseNumber" + (exactNumbers ? "Exact" : "") + "(" + parser + ".nextString())"; break;
            case BIG_INTEGER: read = "new java.math.BigInteger(" + parser + ".nextString())"; break;
            case BIG_DECIMAL: read = "new java.math.BigDecimal(" + parser + ".nextString())"; break;
            default: throw new AssertionError(scalar);
        }
        return primitive ? read : "(" + SUPPORT + ".readIfNull(" + parser + ") ? null : " + read + ")";
    }

    @Override String nativeEnumRead(BindingValue value, String parser) {
        return SUPPORT + ".readEnum(" + parser + ", " + value.type() + ".class)";
    }
    @Override String nativeCodecConstant(BindingValue value) { return WriteOperations.standardStringCodec(value); }
    @Override String nativeCodecRead(BindingValue value, String parser) {
        String method;
        switch (nativeCodecConstant(value)) {
            case "UUID_CODEC": method = "readUuid"; break;
            case "LOCAL_DATE": method = "readLocalDate"; break;
            case "LOCAL_TIME": method = "readLocalTime"; break;
            case "LOCAL_DATE_TIME": method = "readLocalDateTime"; break;
            case "INSTANT_STR": method = "readInstant"; break;
            case "OFFSET_DATE_TIME": method = "readOffsetDateTime"; break;
            case "OFFSET_TIME": method = "readOffsetTime"; break;
            case "ZONED_DATE_TIME": method = "readZonedDateTime"; break;
            default: throw new AssertionError(value.type());
        }
        return SUPPORT + "." + method + "(" + parser + ")";
    }
    @Override String nativeRawRead(String parser, BindingValue.Kind kind, boolean exactNumbers) {
        String method;
        switch (kind) {
            case RAW_MAP: method = "readRawObject"; break;
            case RAW_LIST: method = "readRawArray"; break;
            case RUNTIME: method = "readRaw"; break;
            default: throw new AssertionError(kind);
        }
        return SUPPORT + "." + method + "(" + parser + ", " + exactNumbers + ")";
    }
}
