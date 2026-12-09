package org.sjf4j.processor.streaming;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

/**
 * Shared Jackson 2/3 native cursor generation. The processor selects the
 * concrete API names once; the generated code contains no backend dispatch.
 */
final class JacksonReadOperations extends ReadOperations {

    private final boolean jackson2;
    private final String parserType;
    private final String tokenType;

    JacksonReadOperations(Backend backend) {
        jackson2 = backend == Backend.JACKSON2;
        String prefix = jackson2 ? "com.fasterxml.jackson.core." : "tools.jackson.core.";
        parserType = prefix + "JsonParser";
        tokenType = prefix + "JsonToken";
    }

    @Override
    public ReadOperations nativeOperations() {
        return jackson2 ? null : new Jackson3NativeReadOperations();
    }

    @Override
    public boolean usesNameMatcher() {
        return true;
    }

    @Override
    public String matcherType() {
        return jackson2 ? "org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher"
                : "org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher";
    }

    @Override
    public boolean nativeContainers() {
        return true;
    }

    @Override
    public void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        emitNativeStart(out, "START_OBJECT", insideObject, onNull);
    }

    @Override
    public void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        emitNativeStart(out, "START_ARRAY", insideArray, onNull);
    }

    @Override
    public String matcherFieldType(String nativeMatcher) {
        return jackson2 ? nativeMatcher : "org.sjf4j.binding.NameMatcher";
    }

    @Override
    public String nameMatchExpression(String matcherField) {
        return jackson2
                ? matcherField + ".matchNext(nativeParser, expectedNameIndex)"
                : "parser.nextNameMatch(" + matcherField + ", expectedNameIndex)";
    }

    @Override
    public boolean supportsDiscriminatorMatcher() {
        return jackson2;
    }

    @Override
    public void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        if (!jackson2) throw new UnsupportedOperationException("No native discriminator matcher");
        out.line("private static final org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher "
                + field + " = new org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher("
                + JavaWriter.stringLiteral(key) + ");");
    }

    /** Enter from a field name, array element or document root, or adopt an open container. */
    private void emitNativeStart(JavaWriter out, String kind, boolean inside, String onNull) {
        out.line(parserType + " nativeParser = parser.nativeParser();");
        if (inside) return;
        out.beginBlock("if (nativeParser.currentToken() != " + tokenType + "." + kind + ")");
        out.beginBlock("if (nativeParser.currentToken() == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
        out.beginBlock("if (nativeParser.nextToken() != " + tokenType + "." + kind + ")");
        out.beginBlock("if (nativeParser.currentToken() == " + tokenType + ".VALUE_NULL)");
        out.line(onNull);
        out.endBlock();
        out.line("throw new java.io.IOException(\"expected " + kind
                + " but was \" + nativeParser.currentToken());");
        out.endBlock();
        out.endBlock();
    }

    @Override
    public void prepareDispatchedValue(JavaWriter out, JsonType nativeContainer) {
        if (nativeContainer == JsonType.OBJECT) out.line("parser.beginObject();");
        else if (nativeContainer == JsonType.ARRAY) out.line("parser.beginArray();");
    }

    /** Native array loops advance once. Wrapped scalar/runtime reads adopt that token. */
    @Override
    public void emitArrayLoopStart(JavaWriter out, JsonType nativeContainer, Scalar scalar) {
        out.beginBlock("while (nativeParser.nextToken() != " + tokenType + ".END_ARRAY)");
        if (nativeContainer == null && scalar != Scalar.STRING) {
            out.line("parser.reuseCurrentToken();");
        }
    }

    @Override
    public String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        return scalar == Scalar.STRING
                ? "parser.readCurrentString()" : normalRead;
    }
}
