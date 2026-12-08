package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.WriteOperations;
import org.sjf4j.processor.code.NameAllocator;

/**
 * Gson and JSON-P write adapters for the shared compile-time structural
 * traversal. Only native token operations differ; generated code does not
 * depend on StructuralWriteEmitter at runtime.
 */
final class OtherNativeWriteEmitter implements StructuralWriteEmitter.Values {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private final BackendSpec backend;
    private final BindingNames names;
    private final WriteEmitter writes;
    private final StructuralWriteEmitter structures;
    private final WriteOperations ops;

    OtherNativeWriteEmitter(BackendSpec backend, BindingNames names, WriteEmitter writes) {
        this.backend = backend;
        this.names = names;
        this.writes = writes;
        this.ops = WriteOperations.forBackend(backend.backend());
        this.structures = new StructuralWriteEmitter(this, ops, names);
    }

    /** Handles Gson/JSON-P root scalars without the streaming-only emitter. */
    void emitRoot(JavaWriter out, BindingValue value, String expression,
                  String generator, NameAllocator names) {
        if (value.helperRequired()) {
            out.beginBlock("if (" + expression + " == null)");
            out.line(generator + ".writeNull();");
            out.endBlock(" else {");
            out.indent();
            out.line(this.names.primaryHelper(value) + "(" + generator + ", " + expression + ");");
            out.endBlock();
            return;
        }

        String nativeGenerator = names.newName("nativeGenerator");
        if (StructuralWriteEmitter.needsNativeValue(value, backend.backend(), false)) {
            ops.emitNativeGenerator(out, generator, nativeGenerator);
        }
        emitValue(out, value, expression, generator, nativeGenerator, names);
    }

    /** All structural helpers share the (generator, value) signature. */
    void emitHelper(JavaWriter out, BindingValue value) {
        out.beginBlock("private void " + this.names.primaryHelper(value) + "("
                + backend.generatorType() + " generator, " + value.type()
                + " value) throws java.io.IOException");
        if (StructuralWriteEmitter.needsNativeGenerator(value, backend.backend())) {
            ops.emitNativeGenerator(out, "generator", "nativeGenerator");
        }
        structures.emitHelperBody(out, value);
        out.endBlock();
    }

    @Override
    public boolean includeNulls() { return writes.includeNulls(); }

    @Override
    public String runtimeConfig() { return writes.runtimeConfig(); }

    @Override
    public void writePropertyName(JavaWriter out, BindingValue owner, int index) {
        ops.writeName(out, owner.properties().get(index).name(), null);
    }

    @Override
    public void writeRuntimeValue(JavaWriter out, String expression) {
        out.line(STREAMING_IO + ".writeNode(generator, " + expression
                + ", " + writes.runtimeConfig() + ");");
    }

    @Override
    public void writeValue(JavaWriter out, BindingValue child, String expression) {
        emitValue(out, child, expression, "generator", "nativeGenerator", null);
    }

    @Override
    public void writeNonNullValue(JavaWriter out, BindingValue value, String expression) {
        if (value.helperRequired()) {
            out.line(this.names.primaryHelper(value) + "(generator, " + expression + ");");
            return;
        }
        switch (value.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, value, expression, "generator", null,
                        backend.backend(), names, writes.runtimeConfig(), true);
                return;
            case RUNTIME:
                writeRuntimeValue(out, expression);
                return;
            case ENUM:
                ops.writeEnum(out, "generator", "nativeGenerator", expression, null);
                return;
            default:
                if (value.scalar() == null) throw new AssertionError(value.kind());
                ops.writeScalar(out, "generator", "nativeGenerator", value.scalar(), value.primitive(), expression);
        }
    }

    private void emitValue(JavaWriter out, BindingValue child, String expression,
                           String generator, String nativeGenerator, NameAllocator names) {
        // Method parameters are reserved for root values; helpers use their local scope.
        String item = names == null ? "item" : names.newName("item");
        if (child.helperRequired()) {
            out.beginBlock("if (" + expression + " == null)");
            out.line(generator + ".writeNull();");
            out.endBlock(" else {");
            out.indent();
            out.line(this.names.primaryHelper(child) + "(" + generator + ", " + expression + ");");
            out.endBlock();
            return;
        }

        if (child.kind() == BindingValue.Kind.STRING) {
            out.line(this.names.sharedHelper("writeString") + "(" + nativeGenerator + ", " + expression + ");");
            return;
        }
        switch (child.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, child, expression, generator, null, backend.backend(), this.names, writes.runtimeConfig());
                return;
            case RUNTIME:
                out.line(STREAMING_IO + ".writeNode(" + generator + ", " + expression
                        + ", " + writes.runtimeConfig() + ");");
                return;
            case NUMBER:
                ops.writeScalar(out, generator, nativeGenerator, child.scalar(), child.primitive(), expression);
                return;
            case ENUM:
            case CHARACTER:
                if (child.primitive()) {
                    ops.writeScalar(out, generator, nativeGenerator, child.scalar(), true, expression);
                } else {
                    out.beginBlock("");
                    out.line(child.type() + " " + item + " = " + expression + ";");
                    out.beginBlock("if (" + item + " == null)");
                    ops.writeNull(out, nativeGenerator);
                    out.endBlock(" else {");
                    out.indent();
                    if (child.kind() == BindingValue.Kind.ENUM) {
                        ops.writeEnum(out, generator, nativeGenerator, item, null);
                    } else {
                        ops.writeScalar(out, generator, nativeGenerator, child.scalar(), false, item);
                    }
                    out.endBlock();
                    out.endBlock();
                }
                return;
            default:
                break;
        }

        if (child.primitive()) {
            ops.writeScalar(out, generator, nativeGenerator, child.scalar(), true, expression);
        } else {
            out.beginBlock("");
            out.line(child.type() + " " + item + " = " + expression + ";");
            out.beginBlock("if (" + item + " == null)");
            ops.writeNull(out, nativeGenerator);
            out.endBlock(" else {");
            out.indent();
            ops.writeScalar(out, generator, nativeGenerator, child.scalar(), false, item);
            out.endBlock();
            out.endBlock();
        }
    }
}
