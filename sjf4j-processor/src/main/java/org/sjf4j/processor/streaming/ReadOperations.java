package org.sjf4j.processor.streaming;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;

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

    /** Whether specialized object and array cursor operations are available. */
    public boolean nativeContainers() {
        return false;
    }

    /** Enters a logical object, returning null from the generated helper for JSON null. */
    public final void emitLogicalObjectStart(JavaWriter out) {
        out.beginBlock("if (!parser.beginObject())");
        out.line("return null;");
        out.endBlock();
    }

    /** Enters a logical array, returning null from the generated helper for JSON null. */
    public final void emitLogicalArrayStart(JavaWriter out) {
        out.beginBlock("if (!parser.beginArray())");
        out.line("return null;");
        out.endBlock();
    }

    /** Enters or adopts an already-open object. */
    public void emitObjectStart(JavaWriter out, boolean insideObject) {
        if (!insideObject) emitLogicalObjectStart(out);
    }

    /** Enters or adopts an already-open array. */
    public void emitArrayStart(JavaWriter out, boolean insideArray) {
        if (!insideArray) emitLogicalArrayStart(out);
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
