package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

import java.util.HashSet;
import java.util.Set;

/**
 * StreamingGenerator operations for Simple and Snake. Structural traversal
 * is shared with the native writers; helper eligibility and root fallback
 * remain unchanged.
 */
final class StreamingWriteEmitter implements StructuralWriteEmitter.Operations {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private final BackendSpec backend;
    private final BindingNames names;
    private final WriteEmitter writes;
    private final StructuralWriteEmitter structures;

    StreamingWriteEmitter(BackendSpec backend, BindingNames names, WriteEmitter writes) {
        this.backend = backend;
        this.names = names;
        this.writes = writes;
        this.structures = new StructuralWriteEmitter(this, names);
    }

    boolean shouldFallbackRoot(BindingValue value) {
        return !fullyConcreteGraph(value, new HashSet<>())
                && !containsAdaptedValue(value, new HashSet<>());
    }

    void emitHelper(JavaWriter out, BindingValue value) {
        out.beginBlock("private void " + names.primaryHelper(value)
                + "(" + backend.generatorType() + " generator, "
                + value.type() + " value) throws java.io.IOException");
        if (value.kind() != BindingValue.Kind.JSON_OBJECT
                && value.kind() != BindingValue.Kind.JSON_ARRAY) emitNullReturn(out);
        structures.emitHelperBody(out, value);
        out.endBlock();
    }

    @Override
    public boolean includeNulls() { return writes.includeNulls(); }

    @Override
    public String runtimeConfig() { return writes.runtimeConfig(); }

    @Override
    public boolean writesNullableValues() { return true; }

    @Override
    public boolean indexedListTraversal() { return false; }

    @Override
    public void startObject(JavaWriter out) { out.line("generator.writeObjectStart();"); }

    @Override
    public void endObject(JavaWriter out) { out.line("generator.writeObjectEnd();"); }

    @Override
    public void startArray(JavaWriter out) { out.line("generator.writeArrayStart();"); }

    @Override
    public void endArray(JavaWriter out) { out.line("generator.writeArrayEnd();"); }

    @Override
    public void writeNull(JavaWriter out) { out.line("generator.writeNull();"); }

    @Override
    public void writePropertyName(JavaWriter out, BindingValue owner, int index) {
        out.line("generator.writeName(" + (backend.usesCompiledNames()
                ? writes.compiledNameField(owner, index)
                : JavaWriter.stringLiteral(owner.properties().get(index).name())) + ");");
    }

    @Override
    public void writeDynamicName(JavaWriter out, String expression) {
        out.line("generator.writeName(" + expression + ");");
    }

    @Override
    public void writeMapName(JavaWriter out, String expression) {
        writeDynamicName(out, expression);
    }

    @Override
    public void writeValue(JavaWriter out, BindingValue value, String expression) {
        writeValue(out, value, "generator", expression);
    }

    @Override
    public void writeNonNullValue(JavaWriter out, BindingValue value, String expression) {
        writeValue(out, value, "generator", expression);
    }

    @Override
    public void writeRuntimeValue(JavaWriter out, String expression) {
        out.line(STREAMING_IO + ".writeNode(generator, " + expression + ", " + runtimeConfig() + ");");
    }

    @Override
    public boolean explicitObjectSeparators() { return true; }

    @Override
    public boolean explicitArraySeparators() { return true; }

    @Override
    public void beforeObjectMember(JavaWriter out, int ordinal) {
        if (ordinal > 0) out.line("generator.writeObjectSeparator();");
    }

    @Override
    public void beforeObjectMember(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        out.line("generator.writeObjectSeparator();");
        out.endBlock();
    }

    @Override
    public void beforeArrayElement(JavaWriter out, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        out.line("generator.writeArraySeparator();");
        out.endBlock();
    }

    void writeValue(JavaWriter out, BindingValue value, String generator, String expression) {
        if (value.helperRequired()) {
            // Dynamic containers without adapted descendants have no generated
            // helper. A mixed compiled parent can still reach them.
            if (!requiresWriteHelper(value)) {
                out.line(STREAMING_IO + ".writeNode(" + generator + ", "
                        + expression + ", " + writes.runtimeConfig() + ");");
                return;
            }
            // All remaining helpers use the same (generator, value) convention.
            out.line(names.primaryHelper(value) + "(" + generator + ", " + expression + ");");
            return;
        }

        switch (value.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, value, expression, generator, null, backend.backend(), names, writes.runtimeConfig());
                return;
            case STRING:
                out.line(generator + ".writeString(" + expression + ");");
                return;

            case CHARACTER:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Char");
                return;

            case BOOLEAN:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Boolean");
                return;

            case BYTE:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Byte");
                return;

            case SHORT:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Short");
                return;

            case INT:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Int");
                return;

            case LONG:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Long");
                return;

            case FLOAT:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Float");
                return;

            case DOUBLE:
                emitPrimitiveOrBoxed(out, value, generator, expression, "Double");
                return;

            case NUMBER:
                out.line(generator + ".writeNumber(" + expression + ");");
                return;

            case BIG_INTEGER:
                out.line(generator + ".writeBigInteger(" + expression + ");");
                return;

            case BIG_DECIMAL:
                out.line(generator + ".writeBigDecimal(" + expression + ");");
                return;

            case ENUM:
                out.beginBlock("");
                out.line(value.type() + " item = " + expression + ";");
                out.beginBlock("if (item == null)");
                out.line(generator + ".writeNull();");
                out.endBlock(" else {");
                out.indent();
                out.line(generator + ".writeStringValue(item.name());");
                out.endBlock();
                out.endBlock();
                return;

            case RUNTIME:
                out.line(STREAMING_IO + ".writeNode(" + generator + ", "
                        + expression + ", " + writes.runtimeConfig() + ");");
                return;

            default:
                throw new AssertionError("Unsupported write kind " + value.kind());
        }
    }

    private void emitPrimitiveOrBoxed(JavaWriter out, BindingValue value, String generator,
                                      String expression, String suffix) {
        out.line(generator + (value.primitive()
                ? ".write" + suffix + "Value(" : ".write" + suffix + "(") + expression + ");");
    }

    private void emitNullReturn(JavaWriter out) {
        out.beginBlock("if (value == null)");
        out.line("generator.writeNull();");
        out.line("return;");
        out.endBlock();
    }

    /** Preserve the existing streaming helper eligibility. */
    boolean requiresWriteHelper(BindingValue value) {
        return fullyConcreteGraph(value, new HashSet<>())
                || containsAdaptedValue(value, new HashSet<>());
    }

    /** Streaming-only backends may need helpers for adapted descendants. */
    private boolean containsAdaptedValue(BindingValue value, Set<BindingValue> visited) {
        if (!visited.add(value)) return false;
        switch (value.kind()) {
            case VALUE_CODEC:
            case ONE_OF:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return true;
            case POJO:
                for (BindingProperty property : value.properties()) {
                    if (containsAdaptedValue(property.value(), visited)) return true;
                }
                return false;
            case LIST:
            case SET:
                return containsAdaptedValue(value.elementValue(), visited);
            case MAP:
                return containsAdaptedValue(value.mapValue(), visited);
            default:
                return false;
        }
    }

    private boolean fullyConcreteGraph(BindingValue value, Set<BindingValue> visited) {
        if (!visited.add(value)) return true;
        switch (value.kind()) {
            case RUNTIME:
            case ONE_OF:
            case NUMBER:
            case VALUE_CODEC:
            case JOJO:
            case JSON_OBJECT:
            case JSON_ARRAY:
                return false;
            case POJO:
                for (BindingProperty p : value.properties()) {
                    if (!fullyConcreteGraph(p.value(), visited)) return false;
                }
                return true;
            case LIST:
            case SET:
                return fullyConcreteGraph(value.elementValue(), visited);
            case MAP:
                return fullyConcreteGraph(value.mapValue(), visited);
            default:
                return true;
        }
    }
}
