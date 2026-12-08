package org.sjf4j.processor.streaming;

import org.sjf4j.JsonType;
import org.sjf4j.processor.code.JavaWriter;

/** Cursor operations for generated helpers that own a native Jackson 3 parser. */
public final class Jackson3NativeReadOperations {

    private static final String TOKEN = "tools.jackson.core.JsonToken";
    private static final String MATCHER = "tools.jackson.core.sym.PropertyNameMatcher";

    private Jackson3NativeReadOperations() {}

    /** Enters the requested native container or emits the caller's null branch. */
    public static void emitContainerStart(JavaWriter out, JsonType type, String onNull) {
        String kind;
        switch (type) {
            case OBJECT: kind = "START_OBJECT"; break;
            case ARRAY: kind = "START_ARRAY"; break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
        out.line(TOKEN + " token = parser.currentToken();");
        out.beginBlock("if (token == null || token == " + TOKEN + ".PROPERTY_NAME)");
        out.line("token = parser.nextToken();");
        out.endBlock();
        out.beginBlock("if (token == " + TOKEN + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
        out.beginBlock("if (token != " + TOKEN + "." + kind + ")");
        out.line("throw new java.io.IOException(\"Expected " + kind + " but was \" + token);");
        out.endBlock();
    }

    /** Starts a native array loop and rejects unexpected EOF. */
    public static void emitArrayLoopStart(JavaWriter out) {
        out.line(TOKEN + " elementToken;");
        out.beginBlock("while ((elementToken = parser.nextToken()) != " + TOKEN + ".END_ARRAY)");
        out.beginBlock("if (elementToken == null)");
        out.line("throw new java.io.IOException(\"Unexpected EOF in array\");");
        out.endBlock();
    }

    /** Concrete parser type for a fully native helper. */
    public static String parserType() {
        return "tools.jackson.core.JsonParser";
    }

    public static String nativeParser(String wrapper) {
        return wrapper + ".nativeParser()";
    }

    /** Emits a native matcher derived from the logical name metadata. */
    public static void emitMatcherField(JavaWriter out, String field, String logicalMatcher) {
        out.line("private static final tools.jackson.core.sym.PropertyNameMatcher "
                + field + " = ((org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher) "
                + logicalMatcher + ").nativeMatcher();");
    }

    /** Begins a native name loop with a pending value, including alias resolution and unknown-name skip. */
    public static void emitMatchedNameLoopStart(JavaWriter out, String nativeMatcher, String logicalMatcher, Runnable unknownName) {
        out.line("int nameIndex;");
        out.beginBlock("while ((nameIndex = parser.nextNameMatch("
                + nativeMatcher + ")) != " + MATCHER + ".MATCH_END_OBJECT)");
        // nextNameMatchAndToken was introduced in Jackson 3.3. Reproduce its
        // successful-match semantics using the Jackson 3.1 API.
        out.beginBlock("if (nameIndex >= 0)");
        out.line("parser.nextToken();");
        out.endBlock();

        // Only primary names are part of the native quad matcher; aliases must
        // still resolve through SJF4J's declared name metadata.
        out.beginBlock("if (nameIndex == " + MATCHER + ".MATCH_UNKNOWN_NAME)");
        out.line("int aliasIndex = " + logicalMatcher
                + ".fallback(parser.currentName());");
        out.beginBlock("if (aliasIndex < 0)");
        out.line("parser.nextToken();");
        unknownName.run();
        out.line("continue;");
        out.endBlock();
        out.line("nameIndex = aliasIndex;");
        out.line("parser.nextToken();");
        out.endBlock();

    }

    /** Skips the current native value, including its descendants. */
    public static void emitSkip(JavaWriter out) {
        out.line("parser.skipChildren();");
    }

    /** Emits the unexpected matcher result branch. */
    public static void emitUnexpectedName(JavaWriter out) {
        out.line("throw new java.io.IOException(\"Unexpected property matcher result \" + nameIndex);");
    }

    /** Returns the native scalar expression for the current token. */
    public static String scalarRead(ReadOperations.Scalar scalar, boolean primitive) {
        String nullCheck = "parser.currentToken() == " + TOKEN + ".VALUE_NULL";
        switch (scalar) {
            case STRING:
                return "org.sjf4j.backend.jackson3.binding.Jackson3NativeReadSupport.readString(parser)";
            case BOOLEAN:
                return primitive ? "parser.getBooleanValue()"
                        : "(" + nullCheck + " ? null : parser.getBooleanValue())";
            case INT:
                return primitive ? "parser.getIntValue()"
                        : "(" + nullCheck + " ? null : parser.getIntValue())";
            case LONG:
                return primitive ? "parser.getLongValue()"
                        : "(" + nullCheck + " ? null : parser.getLongValue())";
            case FLOAT:
                return primitive ? "parser.getFloatValue()"
                        : "(" + nullCheck + " ? null : parser.getFloatValue())";
            case DOUBLE:
                return primitive ? "parser.getDoubleValue()"
                        : "(" + nullCheck + " ? null : parser.getDoubleValue())";
            default:
                throw new AssertionError("Unsupported native Jackson3 scalar: " + scalar);
        }
    }
}
