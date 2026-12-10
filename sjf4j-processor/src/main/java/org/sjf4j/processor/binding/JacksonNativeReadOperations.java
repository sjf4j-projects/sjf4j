package org.sjf4j.processor.binding;

import org.sjf4j.JsonType;
import org.sjf4j.processor.code.JavaWriter;

/** Cursor operations for generated helpers that own a native Jackson parser. */
final class JacksonNativeReadOperations extends ReadOperations {

    private static final String MATCHER = "tools.jackson.core.sym.PropertyNameMatcher";
    private final boolean jackson2;
    private final String tokenType;
    private final String nameToken;
    private final String supportType;

    JacksonNativeReadOperations(boolean jackson2) {
        this.jackson2 = jackson2;
        tokenType = jackson2 ? "com.fasterxml.jackson.core.JsonToken" : "tools.jackson.core.JsonToken";
        nameToken = jackson2 ? "FIELD_NAME" : "PROPERTY_NAME";
        supportType = jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NativeReadSupport"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NativeReadSupport";
    }

    @Override
    boolean nativeOnly() {
        return true;
    }

    @Override
    boolean nativeContainers() {
        return true;
    }

    @Override
    boolean usesNameMatcher() {
        return true;
    }

    @Override
    boolean usesExpectedNameMatch() {
        return jackson2;
    }

    @Override
    boolean supportsScalar(Scalar scalar) {
        if (scalar == null) return false;
        switch (scalar) {
            case STRING:
            case BOOLEAN:
            case INT:
            case LONG:
            case FLOAT:
            case DOUBLE:
                return true;
            default:
                return false;
        }
    }

    @Override
    void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitContainerStart(out, JsonType.OBJECT, onNull);
    }

    @Override
    void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitContainerStart(out, JsonType.ARRAY, onNull);
    }

    /** Establishes the current native value before the consumer's null branch. */
    @Override
    void emitNullCheck(JavaWriter out, String onNull) {
        emitPendingToken(out);
        out.beginBlock("if (token == null || token == " + tokenType + ".END_OBJECT || token == " + tokenType + ".END_ARRAY)");
        out.line("throw new java.io.IOException(\"Expected value but was \" + token);");
        out.endBlock();
        out.beginBlock("if (token == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
    }

    private void emitPendingToken(JavaWriter out) {
        out.line(tokenType + " token = parser.currentToken();");
        out.beginBlock("if (token == null || token == " + tokenType + "." + nameToken + ")");
        out.line("token = parser.nextToken();");
        out.endBlock();
    }

    /** Enters the requested native container or emits the caller's null branch. */
    private void emitContainerStart(JavaWriter out, JsonType type, String onNull) {
        String kind;
        switch (type) {
            case OBJECT: kind = "START_OBJECT"; break;
            case ARRAY: kind = "START_ARRAY"; break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
        emitPendingToken(out);
        out.beginBlock("if (token == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
        out.beginBlock("if (token != " + tokenType + "." + kind + ")");
        out.line("throw new java.io.IOException(\"Expected " + kind + " but was \" + token);");
        out.endBlock();
    }

    /** Starts a native array loop and rejects unexpected EOF. */
    @Override
    void emitArrayLoopStart(JavaWriter out) {
        out.line(tokenType + " elementToken;");
        out.beginBlock("while ((elementToken = parser.nextToken()) != " + tokenType + ".END_ARRAY)");
        out.beginBlock("if (elementToken == null)");
        out.line("throw new java.io.IOException(\"Unexpected EOF in array\");");
        out.endBlock();
    }

    /** Concrete parser type for a fully native helper. */
    @Override
    String nativeParserType() {
        return jackson2 ? "com.fasterxml.jackson.core.JsonParser" : "tools.jackson.core.JsonParser";
    }

    @Override
    String nativeParser(String wrapper) {
        return wrapper + ".nativeParser()";
    }

    /** Emits a native matcher derived from the portable name metadata. */
    @Override
    void emitNativeMatcherField(JavaWriter out, String field, String logicalMatcher) {
        if (jackson2) {
            out.line("private static final org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher "
                    + field + " = (org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher) "
                    + logicalMatcher + ";");
            return;
        }
        out.line("private static final tools.jackson.core.sym.PropertyNameMatcher "
                + field + " = ((org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher) "
                + logicalMatcher + ").nativeMatcher();");
    }

    /** Begins a native name loop with a pending value, including alias resolution and unknown-name skip. */
    @Override
    void emitMatchedNameLoopStart(JavaWriter out, String logicalMatcher, String nativeMatcher,
                                         Runnable unknownName) {
        if (jackson2) {
            emitJackson2NameLoop(out, nativeMatcher, unknownName);
            return;
        }
        out.line("int nameIndex;");
        out.beginBlock("while (true)");
        out.line("nameIndex = parser.nextNameMatch(" + nativeMatcher + ");");
        // Keep alias, unknown and invalid-token handling outside the successful match path.
        out.beginBlock("if (nameIndex < 0)");
        out.line("if (nameIndex == " + MATCHER + ".MATCH_END_OBJECT) break;");
        out.beginBlock("if (nameIndex != " + MATCHER + ".MATCH_UNKNOWN_NAME)");
        emitUnexpectedName(out);
        out.endBlock();
        out.line("nameIndex = " + logicalMatcher + ".fallback(parser.currentName());");
        out.beginBlock("if (nameIndex < 0)");
        out.line("parser.nextToken();");
        unknownName.run();
        out.line("continue;");
        out.endBlock();
        out.endBlock();
        // The pinned Jackson 3 API leaves the cursor on the property name.
        out.line("parser.nextToken();");
    }

    /** Uses Jackson 2's prepared expected name, with a cold fallback for other names. */
    private void emitJackson2NameLoop(JavaWriter out, String matcher, Runnable unknownName) {
        out.line("int expectedNameIndex = 0;");
        out.beginBlock("while (true)");
        out.line("int nameIndex;");
        out.beginBlock("if (expectedNameIndex < " + matcher + ".size() && parser.nextFieldName("
                + matcher + ".serializedName(expectedNameIndex)))");
        out.line("nameIndex = expectedNameIndex;");
        out.endBlock(" else {");
        out.indent();
        out.line("nameIndex = " + supportType + ".matchName(parser, " + matcher + ", expectedNameIndex);");
        out.line("if (nameIndex == org.sjf4j.binding.NameMatcher.OBJECT_END) break;");
        out.beginBlock("if (nameIndex < 0)");
        out.line("parser.nextToken();");
        unknownName.run();
        out.line("continue;");
        out.endBlock();
        out.endBlock();
        out.line("parser.nextToken();");
    }

    /** Skips the current native value, including its descendants. */
    @Override
    void emitSkip(JavaWriter out, String parser) {
        out.line(parser + ".skipChildren();");
    }

    /** Emits the unexpected matcher result branch. */
    @Override
    void emitUnexpectedName(JavaWriter out) {
        out.line("throw new java.io.IOException(\"Unexpected property matcher result \" + nameIndex);");
    }

    /** Returns the native scalar expression for the current token. */
    @Override
    String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        String nullCheck = parser + ".currentToken() == " + tokenType + ".VALUE_NULL";
        switch (scalar) {
            case STRING:
                return supportType + ".readString(" + parser + ")";
            case BOOLEAN:
                return primitive ? parser + ".getBooleanValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getBooleanValue())";
            case INT:
                return primitive ? parser + ".getIntValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getIntValue())";
            case LONG:
                return primitive ? parser + ".getLongValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getLongValue())";
            case FLOAT:
                return primitive ? parser + ".getFloatValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getFloatValue())";
            case DOUBLE:
                return primitive ? parser + ".getDoubleValue()"
                        : "(" + nullCheck +  " ? null : " + parser + ".getDoubleValue())";
            default:
                throw new AssertionError("Unsupported native Jackson scalar: " + scalar);
        }
    }
}
