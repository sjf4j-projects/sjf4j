package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

/**
 * Shared Jackson 2/3 native cursor generation. The processor selects the
 * concrete API names once; the generated code contains no backend dispatch.
 */
final class JacksonReadEmitter implements NativeReadEmitter {

    private final boolean jackson2;
    private final String parserType;
    private final String tokenType;

    JacksonReadEmitter(Backend backend) {
        jackson2 = backend == Backend.JACKSON2;
        String prefix = jackson2 ? "com.fasterxml.jackson.core." : "tools.jackson.core.";
        parserType = prefix + "JsonParser";
        tokenType = prefix + "JsonToken";
    }

    @Override
    public void emitObjectStart(JavaWriter out, boolean insideObject) {
        emitNativeStart(out, "START_OBJECT", insideObject);
    }

    @Override
    public void emitArrayStart(JavaWriter out, boolean insideArray) {
        emitNativeStart(out, "START_ARRAY", insideArray);
    }

    String matcherFieldType(String nativeMatcher) {
        return jackson2 ? nativeMatcher : "org.sjf4j.binding.NameMatcher";
    }

    String nameMatchExpression(String matcherField) {
        return jackson2
                ? matcherField + ".matchNext(nativeParser, expectedNameIndex)"
                : "parser.nextNameMatch(" + matcherField + ", expectedNameIndex)";
    }

    /** Enter from a field name, array element or document root, or adopt an open container. */
    private void emitNativeStart(JavaWriter out, String kind, boolean inside) {
        out.line(parserType + " nativeParser = parser.nativeParser();");
        if (inside) return;
        out.beginBlock("if (nativeParser.currentToken() != " + tokenType + "." + kind + ")");
        out.beginBlock("if (nativeParser.currentToken() == " + tokenType + ".VALUE_NULL)");
        out.line("return null;");
        out.endBlock();
        out.beginBlock("if (nativeParser.nextToken() != " + tokenType + "." + kind + ")");
        out.beginBlock("if (nativeParser.currentToken() == " + tokenType + ".VALUE_NULL)");
        out.line("return null;");
        out.endBlock();
        out.line("throw new java.io.IOException(\"expected " + kind
                + " but was \" + nativeParser.currentToken());");
        out.endBlock();
        out.endBlock();
    }

    /** Native container readers need the current token without wrapper lookahead. */
    private static String nativeContainer(BindingValue value) {
        switch (value.kind()) {
            case POJO:
            case JOJO:
                return value.properties().isEmpty() ? null : "readObjectStart";
            case ARRAY:
            case LIST:
            case SET:
                return "readArrayStart";
            default:
                return null;
        }
    }

    @Override
    public void prepareDispatchedValue(JavaWriter out, BindingValue value) {
        String start = nativeContainer(value);
        if (start != null) out.line("parser." + start + "();");
    }

    /** Native array loops advance once. Wrapped scalar/runtime reads adopt that token. */
    @Override
    public void emitArrayLoopStart(JavaWriter out, BindingValue element) {
        out.beginBlock("while (nativeParser.nextToken() != " + tokenType + ".END_ARRAY)");
        if (nativeContainer(element) == null && element.kind() != BindingValue.Kind.STRING) {
            out.line("parser.reuseCurrentToken();");
        }
    }

    @Override
    public String arrayElementReadExpression(BindingValue element, String normalRead) {
        return element.kind() == BindingValue.Kind.STRING
                ? "parser.readCurrentString()" : normalRead;
    }
}
