package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** Native JSONReader ownership for complete statically supported read graphs. */
final class Fastjson2NativeReadOperations extends Fastjson2ReadOperations {
    private static final String SUPPORT = "org.sjf4j.backend.fastjson2.binding.Fastjson2NativeReadSupport";

    @Override
    boolean nativeOnly() {
        return true;
    }

    @Override
    boolean supportsScalar(Scalar scalar) {
        return scalar != null;
    }

    @Override
    boolean supportsSet() {
        return true;
    }

    @Override boolean supportsArray() { return true; }
    @Override boolean supportsMap() { return true; }
    @Override boolean supportsRaw() { return true; }


    @Override
    String nativeCodecRead(BindingValue value, String parser) {
        String method;
        switch (nativeCodecConstant(value)) {
            case "UUID_CODEC": method = "readUUID"; break;
            case "LOCAL_DATE": method = "readLocalDate"; break;
            case "LOCAL_TIME": method = "readLocalTime"; break;
            case "LOCAL_DATE_TIME": method = "readLocalDateTime"; break;
            case "OFFSET_DATE_TIME": method = "readOffsetDateTime"; break;
            case "ZONED_DATE_TIME": method = "readZonedDateTime"; break;
            case "INSTANT_STR": method = "readInstant"; break;
            case "OFFSET_TIME": return SUPPORT + ".readOffsetTime(" + parser + ")";
            default: throw new AssertionError("Unsupported native codec: " + value.type());
        }
        return "(" + SUPPORT + ".readIfNull(" + parser + ") ? null : " + parser + "." + method + "())";
    }

    @Override
    String nativeRawRead(String parser, BindingValue.Kind kind, boolean exactNumbers) {
        switch (kind) {
            case RAW_MAP: return SUPPORT + ".readRawObject(" + parser + ")";
            case RAW_LIST: return SUPPORT + ".readRawArray(" + parser + ")";
            case RUNTIME: return SUPPORT + ".readRaw(" + parser + ")";
            default: throw new AssertionError("Unsupported raw kind: " + kind);
        }
    }

    @Override
    void emitNativeMapLoopStart(JavaWriter out, String name) {
        out.beginBlock("while (!parser.nextIfObjectEnd())");
        out.line("String " + name + " = parser.readFieldName();");
        out.beginBlock("if (" + name + " == null)");
        out.line("throw new java.io.IOException(\"Expected map member name\");");
        out.endBlock();
    }

    @Override
    String nativeParserType() {
        return "com.alibaba.fastjson2.JSONReader";
    }

    @Override
    String nativeParser(String wrapper) {
        return wrapper + ".nativeParser()";
    }

    @Override
    void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitStart(out, "nextIfObjectStart", "OBJECT_START", onNull);
        // The shared packed-name emitter refers to nativeParser.
        out.line(nativeParserType() + " nativeParser = parser;");
    }

    @Override
    void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitStart(out, "nextIfArrayStart", "ARRAY_START", onNull);
    }

    private void emitStart(JavaWriter out, String method, String kind, String onNull) {
        out.beginBlock("if (!parser." + method + "())");
        out.beginBlock("if (parser.nextIfNull())");
        out.line(onNull);
        out.endBlock();
        out.line("throw new org.sjf4j.exception.BindingException(\"expected token '" + kind
                + "', but got \" + parser.current());");
        out.endBlock();
    }

    @Override
    void emitArrayLoopStart(JavaWriter out) {
        out.beginBlock("while (!parser.nextIfArrayEnd())");
        out.line(SUPPORT + ".requireArrayElement(parser);");
    }

    @Override
    void emitArrayLoopStart(JavaWriter out, BindingValue element) {
        if (element.scalar() == Scalar.STRING) {
            // A quoted string is already a valid value start. Keep the full
            // boundary check on the null, coercion and malformed-input paths.
            out.beginBlock("while (!parser.nextIfArrayEnd())");
            out.beginBlock("if (parser.current() != '\"')");
            out.line(SUPPORT + ".requireArrayElement(parser);");
            out.endBlock();
            return;
        }
        switch (element.kind()) {
            case POJO:
            case LIST:
            case SET:
            case OPTIONAL:
                // Their entry/null checks already reject missing values and invalid delimiters.
                out.beginBlock("while (!parser.nextIfArrayEnd())");
                break;
            default:
                // Scalars and enums may accept coercions; retain the explicit value-start check.
                emitArrayLoopStart(out);
        }
    }

    @Override
    String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        return normalRead;
    }

    @Override
    void emitPeekType(JavaWriter out) {
        out.line("org.sjf4j.JsonType jsonType;");
        out.beginBlock("switch (parser.current())");
        out.line("case '{': jsonType = org.sjf4j.JsonType.OBJECT; break;");
        out.line("case '[': jsonType = org.sjf4j.JsonType.ARRAY; break;");
        out.line("case '\"': jsonType = org.sjf4j.JsonType.STRING; break;");
        out.line("case 't': case 'f': jsonType = org.sjf4j.JsonType.BOOLEAN; break;");
        out.line("case 'n': jsonType = org.sjf4j.JsonType.NULL; break;");
        out.line("case '-': case '0': case '1': case '2': case '3': case '4': case '5': case '6': case '7': case '8': case '9': jsonType = org.sjf4j.JsonType.NUMBER; break;");
        out.line("default: throw new java.io.IOException(\"Expected value but was \" + parser.current());");
        out.endBlock();
    }

    @Override
    void emitNullCheck(JavaWriter out, String onNull) {
        out.beginBlock("if (" + SUPPORT + ".readIfNull(parser))");
        out.line(onNull);
        out.endBlock();
    }

    @Override
    void emitSkip(JavaWriter out, String parser) {
        out.line(SUPPORT + ".skip(" + parser + ");");
    }

    @Override
    String currentName(String parser) {
        return parser + ".getFieldName()";
    }

    @Override
    void emitDiscriminatorLoopStart(JavaWriter out, String matcher, String key, String endianField) {
        emitPackedObjectLoopStart(out);
        String packed = packedNameMatch(key, endianField);
        if (packed != null) {
            out.line("int nameIndex;");
            out.beginBlock("if (" + packed + ")");
            out.line("nameIndex = 0;");
            out.endBlock(" else {");
            out.indent();
            out.line("nameIndex = " + matcher + ".matchName(parser);");
            out.endBlock();
        } else {
            emitPackedFallbackMatch(out, matcher);
        }
    }

    @Override
    void emitPackedFallbackMatch(JavaWriter out, String matcher) {
        out.line("int nameIndex = " + matcher + ".matchName(parser);");
    }

    @Override
    void emitUnexpectedName(JavaWriter out) {
        out.line("throw new java.io.IOException(\"Unexpected property matcher result \" + nameIndex);");
    }

    @Override
    String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        switch (scalar) {
            case STRING: return parser + ".readString()";
            case CHARACTER:
                return SUPPORT + (primitive ? ".readCharValue(" : ".readChar(") + parser + ")";
            case NUMBER: return parser + ".readNumber()";
            case BIG_INTEGER: return parser + ".readBigInteger()";
            case BIG_DECIMAL: return parser + ".readBigDecimal()";
            default:
                String suffix;
                switch (scalar) {
                    case BOOLEAN: suffix = "BoolValue"; break;
                    case BYTE: suffix = "Int8Value"; break;
                    case SHORT: suffix = "Int16Value"; break;
                    case INT: suffix = "Int32Value"; break;
                    case LONG: suffix = "Int64Value"; break;
                    case FLOAT: suffix = "FloatValue"; break;
                    case DOUBLE: suffix = "DoubleValue"; break;
                    default: throw new AssertionError("Unsupported native Fastjson2 scalar: " + scalar);
                }
                String read = parser + ".read" + suffix + "()";
                return primitive ? read : "(" + SUPPORT + ".readIfNull(" + parser + ") ? null : " + read + ")";
        }
    }
}
