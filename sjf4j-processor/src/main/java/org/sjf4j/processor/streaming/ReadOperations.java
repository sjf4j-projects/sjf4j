package org.sjf4j.processor.streaming;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * Compile-time logical read operations. Concrete backends emit native cursor
 * instructions where available. Generated code calls the concrete parser API.
 */
public class ReadOperations {

    /** Scalar operation independent of any consumer's binding plan. */
    public enum Scalar {
        STRING("String"), CHARACTER("Char"), BOOLEAN("Boolean"), BYTE("Byte"),
        SHORT("Short"), INT("Int"), LONG("Long"), FLOAT("Float"), DOUBLE("Double"),
        NUMBER("Number"), BIG_INTEGER("BigInteger"), BIG_DECIMAL("BigDecimal");

        private final String suffix;

        Scalar(String suffix) {
            this.suffix = suffix;
        }
    }

    /** Selects the cursor strategy at compile time. */
    public static ReadOperations forBackend(Backend backend) {
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonReadOperations(backend);
            case FASTJSON2:
                return new Fastjson2ReadOperations();
            default:
                return new ReadOperations();
        }
    }

    ReadOperations() {}

    /** Whether fully native helpers are available in addition to wrapper helpers. */
    public boolean fullyNative() {
        return false;
    }

    /** Whether specialized object and array cursor operations are available. */
    public boolean nativeContainers() {
        return false;
    }

    /** Enters a logical object, emitting the caller's null branch for JSON null. */
    public final void emitLogicalObjectStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginObject())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters a logical array, emitting the caller's null branch for JSON null. */
    public final void emitLogicalArrayStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginArray())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters or adopts an already-open object. */
    public void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitLogicalObjectStart(out, onNull);
    }

    /** Enters or adopts an already-open array. */
    public void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitLogicalArrayStart(out, onNull);
    }

    /** Transfers a peeked value to a child native container reader when required. */
    public void prepareDispatchedValue(JavaWriter out, JsonType nativeContainer) {}

    /**
     * Begins an array loop with a pending element. The container hint describes
     * a child reader that uses a native cursor, not merely its JSON shape.
     */
    public void emitArrayLoopStart(JavaWriter out, JsonType nativeContainer, Scalar scalar) {
        out.beginBlock("while (parser.nextElement())");
    }

    /** Returns a native scalar expression where supported, or the ordinary read. */
    public String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        return normalRead;
    }

    /** Returns a specialized pending scalar read, or null when unavailable. */
    public String nativeScalarRead(Scalar scalar, boolean primitive) {
        return null;
    }

    /** Returns a concrete matcher field type when the native path requires it. */
    public String matcherFieldType(String nativeMatcher) {
        return "org.sjf4j.binding.NameMatcher";
    }

    /** Emits the expected-name fast path for the selected cursor. */
    public String nameMatchExpression(String matcherField) {
        return "parser.nextNameMatch(" + matcherField + ", expectedNameIndex)";
    }

    /** Starts or ends a document through the logical wrapper. */
    public final void emitDocumentStart(JavaWriter out, String parser) {
        out.line(parser + ".start();");
    }

    public final void emitDocumentEnd(JavaWriter out, String parser) {
        out.line(parser + ".end();");
    }

    /** Returns the logical type of the pending value without consuming it. */
    public final String peek(String parser) {
        return parser + ".peek()";
    }

    /** Consumes a pending null if present. */
    public final String readIfNull(String parser) {
        return parser + ".readIfNull()";
    }

    /** Skips exactly one logical value. */
    public final void emitSkip(JavaWriter out, String parser) {
        out.line(parser + ".skip();");
    }

    /** Enters a container already known to be non-null by logical type dispatch. */
    public final void emitKnownContainerStart(JavaWriter out, JsonType type) {
        switch (type) {
            case OBJECT: out.line("parser.beginObject();"); break;
            case ARRAY: out.line("parser.beginArray();"); break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
    }

    /** Returns the next object name, or null at object end. */
    public final String nextName(String parser) {
        return parser + ".nextName()";
    }

    /** Returns the current object name. */
    public final String currentName(String parser) {
        return parser + ".currentName()";
    }

    /** Starts an object loop using logical names. */
    public final void emitNameLoopStart(JavaWriter out) {
        out.line("String name;");
        out.beginBlock("while ((name = " + nextName("parser") + ") != null)");
    }

    /** Returns the next logical matched name index, optionally with an expected index. */
    public final String logicalNameMatch(String matcher, String expected) {
        return "parser.nextNameMatch(" + matcher + (expected == null ? "" : ", " + expected) + ")";
    }

    /** Starts a matched object loop on the selected cursor. */
    public final void emitMatchedNameLoopStart(JavaWriter out, String matcher, boolean nativeObject,
                                               boolean expected) {
        out.line("int nameIndex;");
        if (expected) out.line("int expectedNameIndex = 0;");
        String match = nativeObject ? nameMatchExpression(matcher)
                : logicalNameMatch(matcher, expected ? "expectedNameIndex" : null);
        out.beginBlock("while ((nameIndex = " + match + ") != " + nameEnd() + ")");
    }

    public final String nameEnd() {
        return "org.sjf4j.binding.NameMatcher.OBJECT_END";
    }

    /** Emits the logical raw value or container expression with the chosen numeric policy. */
    public final String readRaw(String parser, String config) {
        return parser + ".readRaw(" + config + ")";
    }

    public final String readRawObject(String parser, String config) {
        return parser + ".readRawObject(" + config + ")";
    }

    public final String readRawArray(String parser, String config) {
        return parser + ".readRawArray(" + config + ")";
    }

    /** Emits matcher metadata from names and aliases, independent of their owner. */
    public final void emitMatcherField(JavaWriter out, String field, String matcherType,
                                       List<String> names, List<String[]> aliases) {
        StringBuilder line = new StringBuilder();
        line.append("private static final ").append(matcherFieldType(matcherType))
                .append(' ').append(field).append(" = new ").append(matcherType)
                .append("(new String[]{");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) line.append(", ");
            line.append(JavaWriter.stringLiteral(names.get(i)));
        }
        line.append("}, new String[][]{");
        for (int i = 0; i < aliases.size(); i++) {
            if (i > 0) line.append(", ");
            line.append('{');
            String[] group = aliases.get(i);
            for (int j = 0; j < group.length; j++) {
                if (j > 0) line.append(", ");
                line.append(JavaWriter.stringLiteral(group[j]));
            }
            line.append('}');
        }
        line.append("});");
        out.line(line.toString());
    }

    /** Emits a single-name matcher for a supported native discriminator path. */
    public void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        throw new UnsupportedOperationException("No native discriminator matcher");
    }

    /** Whether packed name dispatch is available for this cursor. */
    public boolean packedNames() {
        return false;
    }

    /** Emits the backend's byte-order guard field. */
    public void emitPackedNameGuard(JavaWriter out, String field) {
        throw new UnsupportedOperationException("No packed name guard");
    }

    /** Starts an object loop using native end detection. */
    public void emitPackedObjectLoopStart(JavaWriter out) {
        throw new UnsupportedOperationException("No packed object loop");
    }

    /** Emits native name dispatch; the callback emits the selected member read. */
    public void emitPackedNameDispatch(JavaWriter out, List<String> names, String endianField,
                                       IntConsumer matched) {
        throw new UnsupportedOperationException("No packed name dispatch");
    }

    /** Whether the backend has a specialized enum read path. */
    public boolean nativeEnums() {
        return false;
    }

    /** Emits metadata for a native enum reader using caller-allocated names. */
    public void emitEnumFields(JavaWriter out, String type, String ordinals, String byHash, String hashes) {
        throw new UnsupportedOperationException("No native enum fields");
    }

    /** Emits the specialized enum read helper. */
    public void emitEnumHelper(JavaWriter out, String type, String method,
                               String ordinals, String byHash, String hashes) {
        throw new UnsupportedOperationException("No native enum helper");
    }

    /** Returns the logical scalar read expression for a concrete parser. */
    public final String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        String suffix = scalar.suffix;
        switch (scalar) {
            case NUMBER:
                if (exactNumbers) suffix += "Exact";
                break;
            case STRING:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                break;
            default:
                if (primitive) suffix += "Value";
        }
        return parser + ".read" + suffix + "()";
    }
}
