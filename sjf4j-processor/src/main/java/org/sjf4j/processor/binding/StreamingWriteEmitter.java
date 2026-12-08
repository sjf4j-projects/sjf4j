package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.WriteOperations;

import java.util.HashSet;
import java.util.Set;

/**
 * StreamingGenerator operations for Simple and Snake. Structural traversal
 * is shared with the native writers; helper eligibility and root fallback
 * remain unchanged.
 */
final class StreamingWriteEmitter implements StructuralWriteEmitter.Values {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private final BackendSpec backend;
    private final BindingNames names;
    private final WriteEmitter writes;
    private final StructuralWriteEmitter structures;
    private final WriteOperations ops;

    StreamingWriteEmitter(BackendSpec backend, BindingNames names, WriteEmitter writes) {
        this.backend = backend;
        this.names = names;
        this.writes = writes;
        this.ops = WriteOperations.forBackend(backend.backend());
        this.structures = new StructuralWriteEmitter(this, ops, names);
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
    public void writePropertyName(JavaWriter out, BindingValue owner, int index) {
        ops.writeName(out, owner.properties().get(index).name(),
                ops.usesCompiledNames() ? writes.compiledNameField(owner, index) : null);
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

        if (value.scalar() != null) {
            ops.writeScalar(out, generator, null, value.scalar(), value.primitive(), expression);
            return;
        }
        switch (value.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, value, expression, generator, null, backend.backend(), names, writes.runtimeConfig());
                return;
            case ENUM:
                out.beginBlock("");
                out.line(value.type() + " item = " + expression + ";");
                out.beginBlock("if (item == null)");
                ops.writeNull(out, generator);
                out.endBlock(" else {");
                out.indent();
                ops.writeEnum(out, generator, null, "item", null);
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

    private void emitNullReturn(JavaWriter out) {
        out.beginBlock("if (value == null)");
        ops.writeNull(out);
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
