package org.sjf4j.processor.streaming;

import org.sjf4j.processor.code.JavaWriter;

/** Cursor operations for generated helpers that own a native Jackson 3 parser. */
public final class Jackson3NativeReadOperations {

    private static final String TOKEN = "tools.jackson.core.JsonToken";

    private Jackson3NativeReadOperations() {}

    public static void emitContainerStart(JavaWriter out, String kind) {
        out.line(TOKEN + " token = parser.currentToken();");
        out.beginBlock("if (token == null || token == " + TOKEN + ".PROPERTY_NAME)");
        out.line("token = parser.nextToken();");
        out.endBlock();
        out.beginBlock("if (token == " + TOKEN + ".VALUE_NULL)");
        out.line("return null;");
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
