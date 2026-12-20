package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.binding.jackson.JacksonReadOperations;
import org.sjf4j.processor.binding.fastjson2.Fastjson2ReadOperations;
import org.sjf4j.processor.type.Scalar;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.processor.code.JavaWriter;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.BooleanSupplier;

/**
 * Binding-only Native code generation strategies, including optimized wrapper reads.
 * Portable type emission does not use this class.
 */
public abstract class NativeReadOperations {

    /** Selects the cursor strategy at compile time. */
    static NativeReadOperations forBackend(Backend backend) {
        return forBackend(backend, Implementation.NATIVE_FIRST);
    }

    static NativeReadOperations forBackend(Backend backend, Implementation implementation) {
        if (implementation != Implementation.NATIVE_FIRST) return null;
        switch (backend) {
            case JACKSON2:
            case JACKSON3:
                return new JacksonReadOperations(backend);
            case FASTJSON2:
                return new Fastjson2ReadOperations();
            default:
                return null;
        }
    }

    /** Returns the optional owned native cursor strategy for this backend. */
    protected NativeReadOperations nativeOperations() {
        return null;
    }

    /** Whether this strategy owns the native parser rather than a wrapper. */
    protected boolean nativeOnly() {
        return false;
    }

    /** Identity for a specialized built-in read; null selects the ordinary raw codec path when eligible. */
    protected String nativeCodecConstant(TypePlan value) { return nativeOnly() ? value.standardStringCodec() : null; }

    protected String nativeCodecRead(TypePlan value, String parser) {
        throw new UnsupportedOperationException("No native codec read");
    }

    protected String nativeRawRead(String parser, TypePlan.Kind kind, boolean exactNumbers) {
        throw new UnsupportedOperationException("No native raw read");
    }

    /** Native enum expression; null selects the backend's generated enum helper. */
    protected String nativeEnumRead(TypePlan value, String parser) { return null; }

    /** Jackson positions a physical token before a scalar/raw root read. */
    protected void emitNativeRootValueStart(JavaWriter out, String parser) {}

    /** Native typed map loop. */
    protected final void emitNativeMapLoopStart(JavaWriter out) {
        emitNativeMapLoopStart(out, "name");
    }

    protected void emitNativeMapLoopStart(JavaWriter out, String name) {
        throw new UnsupportedOperationException("No native map loop");
    }

    /** Concrete parser type for a native-only helper. */
    protected String nativeParserType() {
        throw new UnsupportedOperationException("No native parser");
    }

    /** Obtains the native parser from its wrapper. */
    protected String nativeParser(String wrapper) {
        throw new UnsupportedOperationException("No native parser");
    }

    /** Whether the backend needs a distinct native matcher in addition to prepared names. */
    protected boolean hasSeparateNativeMatcher() {
        return false;
    }

    /** Emits a distinct native matcher derived from the prepared name metadata. */
    protected void emitNativeMatcherField(JavaWriter out, String field, String logicalMatcher) {
        throw new UnsupportedOperationException("No native matcher");
    }

    /** Emits an invalid matcher-result branch for a native-only cursor. */
    protected void emitUnexpectedName(JavaWriter out) {
        throw new UnsupportedOperationException("No native matcher");
    }

    /** Whether this cursor uses compiled property-name matching. */
    public boolean usesNameMatcher() {
        return false;
    }

    /** Whether matching maintains the next expected property index. */
    public boolean usesExpectedNameMatch() {
        return usesNameMatcher();
    }

    /** Concrete matcher constructor type. */
    protected String matcherType() {
        throw new UnsupportedOperationException("No compiled name matcher");
    }

    /** Whether specialized object and array cursor operations are available. */
    protected boolean nativeContainers() {
        return false;
    }

    /** Enters a portable object, emitting the caller's null branch for JSON null. */
    protected final void emitLogicalObjectStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginObject())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters a portable array, emitting the caller's null branch for JSON null. */
    protected final void emitLogicalArrayStart(JavaWriter out, String onNull) {
        out.beginBlock("if (!parser.beginArray())");
        out.line(onNull);
        out.endBlock();
    }

    /** Enters or adopts an already-open object. */
    protected void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (!insideObject) emitLogicalObjectStart(out, onNull);
    }

    /** Enters or adopts an already-open array. */
    protected void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (!insideArray) emitLogicalArrayStart(out, onNull);
    }

    /** Begins an array loop with a pending element. */
    protected void emitArrayLoopStart(JavaWriter out) {
        out.beginBlock("while (parser.nextElement())");
    }

    /** Allows a cursor to avoid redundant checks when the child owns its boundary. */
    protected void emitArrayLoopStart(JavaWriter out, TypePlan element) {
        emitArrayLoopStart(out);
    }

    /** Returns a native scalar expression where supported, or the ordinary read. */
    protected String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        return normalRead;
    }

    /** Returns a specialized pending scalar read, or null when unavailable. */
    protected String nativeScalarRead(Scalar scalar, boolean primitive) {
        return null;
    }

    /** Returns the logical type of the pending value without consuming it. */
    protected final String peek(String parser) {
        return parser + ".peek()";
    }

    /** Emits the pending JSON type without consuming the value. */
    protected void emitPeekType(JavaWriter out) {
        out.line("org.sjf4j.JsonType jsonType = " + peek("parser") + ";");
    }

    /** Consumes a pending null if present. */
    protected final String readIfNull(String parser) {
        return parser + ".readIfNull()";
    }

    /** Tests a selected object property for null before reading its value. */
    protected void emitPropertyNullCheck(JavaWriter out, String onNull) {
        emitNullCheck(out, onNull);
    }

    /** Tests a pending value for null, emitting the consumer's null branch. */
    protected void emitNullCheck(JavaWriter out, String onNull) {
        out.beginBlock("if (" + readIfNull("parser") + ")");
        out.line(onNull);
        out.endBlock();
    }

    /** Skips exactly one portable value. */
    protected void emitSkip(JavaWriter out, String parser) {
        out.line(parser + ".skip();");
    }

    /** Enters a container already known to be non-null by logical type dispatch. */
    protected final void emitKnownContainerStart(JavaWriter out, JsonType type) {
        switch (type) {
            case OBJECT: out.line("parser.beginObject();"); break;
            case ARRAY: out.line("parser.beginArray();"); break;
            default: throw new IllegalArgumentException("Not a container: " + type);
        }
    }

    /** Returns the next object name, or null at object end. */
    protected final String nextName(String parser) {
        return parser + ".nextName()";
    }

    /** Returns the current object name. */
    public String currentName(String parser) {
        return parser + ".currentName()";
    }

    /** Starts an object loop using portable names. */
    protected final void emitNameLoopStart(JavaWriter out) {
        out.line("String name;");
        out.beginBlock("while ((name = " + nextName("parser") + ") != null)");
    }

    /** Returns the next logical matched name index, optionally with an expected index. */
    protected final String logicalNameMatch(String matcher, String expected) {
        return "parser.nextNameMatch(" + matcher + (expected == null ? "" : ", " + expected) + ")";
    }

    /** Starts a matched object loop on the selected cursor. */
    protected void emitMatchedNameLoopStart(JavaWriter out, String matcher, String nativeMatcher,
                                         BooleanSupplier unknownName) {
        boolean expected = usesExpectedNameMatch();
        out.line("int nameIndex;");
        if (expected) out.line("int expectedNameIndex = 0;");
        String match = logicalNameMatch(matcher, expected ? "expectedNameIndex" : null);
        out.beginBlock("while ((nameIndex = " + match + ") != " + nameEnd() + ")");
    }

    /** Matches a single discriminator; a miss leaves the actual member pending for prefix replay. */
    protected void emitDiscriminatorLoopStart(JavaWriter out, String matcher, String key, String endianField) {
        if (usesNameMatcher()) {
            out.line("int nameIndex;");
            out.beginBlock("while ((nameIndex = " + logicalNameMatch(matcher, "0") + ") != " + nameEnd() + ")");
        } else {
            emitNameLoopStart(out);
            out.line("int nameIndex = " + JavaWriter.stringLiteral(key) + ".equals(name) ? 0 : -1;");
        }
    }

    protected final String nameEnd() {
        return "org.sjf4j.binding.NameMatcher.OBJECT_END";
    }

    /** Emits the portable raw value or container expression with the chosen numeric policy. */
    protected final String readRaw(String parser, String config) {
        return parser + ".readRaw(" + config + ")";
    }

    protected final String readRawObject(String parser, String config) {
        return parser + ".readRawObject(" + config + ")";
    }

    protected final String readRawArray(String parser, String config) {
        return parser + ".readRawArray(" + config + ")";
    }

    /** Emits matcher metadata from names and aliases, independent of their owner. */
    protected final void emitMatcherField(JavaWriter out, String field, String matcherType,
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
    protected void emitDiscriminatorMatcher(JavaWriter out, String field, String key) {
        String type = matcherType();
        out.line("private static final " + type + " " + field + " = new " + type
                + "(" + JavaWriter.stringLiteral(key) + ");");
    }

    /** Whether packed name dispatch is available for this cursor. */
    protected boolean packedNames() {
        return false;
    }

    /** Suggested generated field name for the packed-name guard. */
    protected String packedNameGuardHint() {
        throw new UnsupportedOperationException("No packed name guard");
    }

    /** Emits the backend's byte-order guard field. */
    protected void emitPackedNameGuard(JavaWriter out, String field) {
        throw new UnsupportedOperationException("No packed name guard");
    }

    /** Starts an object loop using native end detection. */
    protected void emitPackedObjectLoopStart(JavaWriter out) {
        throw new UnsupportedOperationException("No packed object loop");
    }

    /** Emits the native name index after a packed-name miss. */
    protected void emitPackedFallbackMatch(JavaWriter out, String matcher) {
        throw new UnsupportedOperationException("No native packed fallback");
    }

    /** Emits native name dispatch; the callback emits the selected member read. */
    protected void emitPackedNameDispatch(JavaWriter out, List<String> names, String endianField,
                                       IntConsumer matched) {
        throw new UnsupportedOperationException("No packed name dispatch");
    }

    /** Whether the backend has a specialized enum read path. */
    protected boolean nativeEnums() {
        return false;
    }

    /** Emits metadata for a native enum reader using caller-allocated names. */
    protected void emitEnumFields(JavaWriter out, String type, String ordinals) {
        throw new UnsupportedOperationException("No native enum fields");
    }

    /** Emits the specialized enum read helper. */
    protected void emitEnumHelper(JavaWriter out, String type, String method,
                               String ordinals) {
        throw new UnsupportedOperationException("No native enum helper");
    }

    /** Returns a backend-specific scalar read expression for a native parser. */
    protected String nativeCursorScalarRead(String parser, Scalar scalar, boolean primitive, boolean exactNumbers) {
        throw new UnsupportedOperationException("No native scalar read");
    }

}
