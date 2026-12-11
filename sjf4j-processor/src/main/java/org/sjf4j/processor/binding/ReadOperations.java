package org.sjf4j.processor.binding;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.processor.code.JavaWriter;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * Binding-only read code generation strategies. Portable wrapper and native cursor
 * strategies share structural traversal in ReadEmitter; this is not a public
 * streaming abstraction for other compiled consumers.
 */
class ReadOperations {

    /** Selects the cursor strategy at compile time. */
    static ReadOperations forBackend(Backend backend) {
        return forBackend(backend, Implementation.NATIVE_FIRST);
    }

    static ReadOperations forBackend(Backend backend, Implementation implementation) {
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonReadOperations(backend, implementation == Implementation.NATIVE_FIRST);
            case FASTJSON2:
                return implementation == Implementation.NATIVE_FIRST
                        ? new Fastjson2ReadOperations() : new ReadOperations(true);
            default:
                return new ReadOperations();
        }
    }

    private final boolean keyOneOf;

    ReadOperations() {
        this(false);
    }

    ReadOperations(boolean keyOneOf) {
        this.keyOneOf = keyOneOf;
    }

    /** Semantic key-dispatch capability, independent of native cursor ownership. */
    final boolean supportsKeyOneOf() {
        return keyOneOf;
    }

    /** Returns the optional fully native cursor strategy for this backend. */
    ReadOperations nativeOperations() {
        return null;
    }

    /** Whether this strategy owns the native parser rather than a wrapper. */
    boolean nativeOnly() {
        return false;
    }

    /** Whether the native strategy can read this scalar without a wrapper. */
    boolean supportsScalar(Scalar scalar) {
        return false;
    }

    /** Whether the native strategy supports typed sets. */
    boolean supportsSet() {
        return false;
    }

    /** Native array, map and raw graph capabilities are independent of scalar support. */
    boolean supportsArray() { return false; }
    boolean supportsMap() { return false; }
    boolean supportsRaw() { return false; }

    /** Built-in codec identity required by a native read; null means unsupported. */
    String nativeCodecConstant(BindingValue value) { return nativeOnly() ? value.standardStringCodec() : null; }

    String nativeCodecRead(BindingValue value, String parser) {
        throw new UnsupportedOperationException("No native codec read");
    }

    String nativeRawRead(String parser, BindingValue.Kind kind, boolean exactNumbers) {
        throw new UnsupportedOperationException("No native raw read");
    }

    /** Native enum expression; null selects the backend's generated enum helper. */
    String nativeEnumRead(BindingValue value, String parser) { return null; }

    /** Jackson positions a physical token before a scalar/raw root read. */
    void emitNativeRootValueStart(JavaWriter out, String parser) {}

    /** Native typed map loop. */
    final void emitNativeMapLoopStart(JavaWriter out) {
        emitNativeMapLoopStart(out, "name");
    }

    void emitNativeMapLoopStart(JavaWriter out, String name) {
        throw new UnsupportedOperationException("No native map loop");
    }

    /** Concrete parser type for a native-only helper. */
    String nativeParserType() {
        throw new UnsupportedOperationException("No native parser");
    }

    /** Obtains the native parser from its wrapper. */
    String nativeParser(String wrapper) {
        throw new UnsupportedOperationException("No native parser");
    }

    /** Whether the backend needs a distinct native matcher in addition to prepared names. */
    boolean hasSeparateNativeMatcher() {
        return false;
    }

    /** Emits a distinct native matcher derived from the prepared name metadata. */
    void emitNativeMatcherField(JavaWriter out, String field, String logicalMatcher) {
        throw new UnsupportedOperationException("No native matcher");
    }

    /** Emits an invalid matcher-result branch for a native-only cursor. */
    void emitUnexpectedName(JavaWriter out) {
        throw new UnsupportedOperationException("No native matcher");
    }

    /** Whether this cursor uses compiled property-name matching. */
    boolean usesNameMatcher() {
        return false;
    }

    /** Whether matching maintains the next expected property index. */
    boolean usesExpectedNameMatch() {
        return usesNameMatcher();
    }

    /** Concrete matcher constructor type. */
    String matcherType() {
        throw new UnsupportedOperationException("No compiled name matcher");
    }

    /** Whether specialized object and array cursor operations are available. */
    boolean nativeContainers() {
        return false;
    }

    /** Enters a portable object, emitting the caller's null branch for JSON null. */
    final void emitLogicalObjectStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginObject())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters a portable array, emitting the caller's null branch for JSON null. */
    final void emitLogicalArrayStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginArray())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters or adopts an already-open object. */
    void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitLogicalObjectStart(out, onNull);
    }

    /** Enters or adopts an already-open array. */
    void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitLogicalArrayStart(out, onNull);
    }

    /** Begins an array loop with a pending element. */
    void emitArrayLoopStart(JavaWriter out) {
        out.beginBlock("while (parser.nextElement())");
    }

    /** Allows a cursor to avoid redundant checks when the child owns its boundary. */
    void emitArrayLoopStart(JavaWriter out, BindingValue element) {
        emitArrayLoopStart(out);
    }

    /** Returns a native scalar expression where supported, or the ordinary read. */
    String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        return normalRead;
    }

    /** Returns a specialized pending scalar read, or null when unavailable. */
    String nativeScalarRead(Scalar scalar, boolean primitive) {
        return null;
    }

    /** Starts or ends a document through the portable wrapper. */
    final void emitDocumentStart(JavaWriter out, String parser) {
        out.line(parser + ".start();");
    }

    final void emitDocumentEnd(JavaWriter out, String parser) {
        out.line(parser + ".end();");
    }

    /** Returns the logical type of the pending value without consuming it. */
    final String peek(String parser) {
        return parser + ".peek()";
    }

    /** Emits the pending JSON type without consuming the value. */
    void emitPeekType(JavaWriter out) {
        out.line("org.sjf4j.JsonType jsonType = " + peek("parser") + ";");
    }

    /** Consumes a pending null if present. */
    final String readIfNull(String parser) {
        return parser + ".readIfNull()";
    }

    /** Tests a pending value for null, emitting the consumer's null branch. */
    void emitNullCheck(JavaWriter out, String onNull) {
        out.beginBlock("if (" + readIfNull("parser") + ")");
        out.line(onNull);
        out.endBlock();
    }

    /** Skips exactly one portable value. */
    void emitSkip(JavaWriter out, String parser) {
        out.line(parser + ".skip();");
    }

    /** Enters a container already known to be non-null by logical type dispatch. */
    final void emitKnownContainerStart(JavaWriter out, JsonType type) {
        switch (type) {
            case OBJECT: out.line("parser.beginObject();"); break;
            case ARRAY: out.line("parser.beginArray();"); break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
    }

    /** Returns the next object name, or null at object end. */
    final String nextName(String parser) {
        return parser + ".nextName()";
    }

    /** Returns the current object name. */
    String currentName(String parser) {
        return parser + ".currentName()";
    }

    /** Starts an object loop using portable names. */
    final void emitNameLoopStart(JavaWriter out) {
        out.line("String name;");
        out.beginBlock("while ((name = " + nextName("parser") + ") != null)");
    }

    /** Returns the next logical matched name index, optionally with an expected index. */
    final String logicalNameMatch(String matcher, String expected) {
        return "parser.nextNameMatch(" + matcher + (expected == null ? "" : ", " + expected) + ")";
    }

    /** Starts a matched object loop on the selected cursor. */
    void emitMatchedNameLoopStart(JavaWriter out, String matcher, String nativeMatcher,
                                         Runnable unknownName) {
        boolean expected = usesExpectedNameMatch();
        out.line("int nameIndex;");
        if (expected) out.line("int expectedNameIndex = 0;");
        String match = logicalNameMatch(matcher, expected ? "expectedNameIndex" : null);
        out.beginBlock("while ((nameIndex = " + match + ") != " + nameEnd() + ")");
    }

    /** Matches a single discriminator; a miss leaves the actual member pending for prefix replay. */
    void emitDiscriminatorLoopStart(JavaWriter out, String matcher, String key, String endianField) {
        if (usesNameMatcher()) {
            out.line("int nameIndex;");
            out.beginBlock("while ((nameIndex = " + logicalNameMatch(matcher, "0") + ") != " + nameEnd() + ")");
        } else {
            emitNameLoopStart(out);
            out.line("int nameIndex = " + JavaWriter.stringLiteral(key) + ".equals(name) ? 0 : -1;");
        }
    }

    final String nameEnd() {
        return "org.sjf4j.binding.NameMatcher.OBJECT_END";
    }

    /** Emits the portable raw value or container expression with the chosen numeric policy. */
    final String readRaw(String parser, String config) {
        return parser + ".readRaw(" + config + ")";
    }

    final String readRawObject(String parser, String config) {
        return parser + ".readRawObject(" + config + ")";
    }

    final String readRawArray(String parser, String config) {
        return parser + ".readRawArray(" + config + ")";
    }

    /** Emits matcher metadata from names and aliases, independent of their owner. */
    final void emitMatcherField(JavaWriter out, String field, String matcherType,
                                       List<String> names, List<String[]> aliases) {
        StringBuilder line = new StringBuilder();
        line.append("private static final ").append(matcherType)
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
    void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        String type = matcherType();
        out.line("private static final " + type + " " + field + " = new " + type
                + "(" + JavaWriter.stringLiteral(key) + ");");
    }

    /** Whether packed name dispatch is available for this cursor. */
    boolean packedNames() {
        return false;
    }

    /** Suggested generated field name for the packed-name guard. */
    String packedNameGuardHint() {
        throw new UnsupportedOperationException("No packed name guard");
    }

    /** Emits the backend's byte-order guard field. */
    void emitPackedNameGuard(JavaWriter out, String field) {
        throw new UnsupportedOperationException("No packed name guard");
    }

    /** Starts an object loop using native end detection. */
    void emitPackedObjectLoopStart(JavaWriter out) {
        throw new UnsupportedOperationException("No packed object loop");
    }

    /** Emits the native name index after a packed-name miss. */
    void emitPackedFallbackMatch(JavaWriter out, String matcher) {
        throw new UnsupportedOperationException("No native packed fallback");
    }

    /** Emits native name dispatch; the callback emits the selected member read. */
    void emitPackedNameDispatch(JavaWriter out, List<String> names, String endianField,
                                       IntConsumer matched) {
        throw new UnsupportedOperationException("No packed name dispatch");
    }

    /** Whether the backend has a specialized enum read path. */
    boolean nativeEnums() {
        return false;
    }

    /** Emits metadata for a native enum reader using caller-allocated names. */
    void emitEnumFields(JavaWriter out, String type, String ordinals) {
        throw new UnsupportedOperationException("No native enum fields");
    }

    /** Emits the specialized enum read helper. */
    void emitEnumHelper(JavaWriter out, String type, String method,
                               String ordinals) {
        throw new UnsupportedOperationException("No native enum helper");
    }

    /** Returns the portable scalar read expression for a concrete parser. */
    String scalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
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
