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
        return scalar != null && scalar != Scalar.CHARACTER;
    }

    @Override
    boolean supportsSet() {
        return true;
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
    void emitNativeMatcherField(JavaWriter out, String field, String logicalMatcher) {
        // Packed dispatch uses the same prepared hash matcher as the hybrid path.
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
    void emitPackedFallbackMatch(JavaWriter out, String matcher) {
        out.line("int nameIndex = ((org.sjf4j.backend.fastjson2.binding.Fastjson2NameMatcher) "
                + matcher + ").matchName(parser);");
    }

    @Override
    void emitUnexpectedName(JavaWriter out) {
        out.line("throw new java.io.IOException(\"Unexpected property matcher result \" + nameIndex);");
    }

    @Override
    String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        switch (scalar) {
            case STRING: return parser + ".readString()";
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
