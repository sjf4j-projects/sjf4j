package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.NameHints;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.WriteOperations;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.NameAllocator;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Fastjson2 compiled write generation using a shared streaming/native generator. */
final class Fastjson2WriteEmitter {

    private enum FastjsonMode {
        UTF8("Utf8"), UTF16("Utf16");

        final String suffix;

        FastjsonMode(String suffix) {
            this.suffix = suffix;
        }
    }

    private final Set<FastjsonMode> fastjsonModes = EnumSet.noneOf(FastjsonMode.class);
    private final WriteEmitter writes;

    Fastjson2WriteEmitter(WriteEmitter writes) {
        this.writes = writes;
    }

    /** Backend-specific UTF-8/UTF-16 quoted JSON literals, initialized once per Enum. */
    void emitEnumFields(JavaWriter out, Map<String, BindingValue> fields) {
        for (Map.Entry<String, BindingValue> entry : fields.entrySet()) {
            String type = entry.getKey();
            BindingValue enumValue = entry.getValue();
            for (boolean utf8 : new boolean[]{true, false}) {
                String suffix = utf8 ? "Utf8" : "Utf16";
                String field = writes.enumField(enumValue, suffix);
                String method = writes.naming().enumHelper(enumValue.type(), "init:" + suffix,
                        "init" + BindingNames.simpleType(enumValue.type()) + suffix + "Enum");
                WriteOperations.fastjson2(utf8).emitEnumField(out, type, field, method);
            }
        }
    }

    void registerWriteOutput(BindingPlan.WriteOutput output) {
        switch (output) {
            case STRING:
            case WRITER:
                fastjsonModes.add(FastjsonMode.UTF16);
                break;
            case BYTES:
            case OUTPUT_STREAM:
                fastjsonModes.add(FastjsonMode.UTF8);
                break;
            default:
                throw new AssertionError(output);
        }
    }

    /** Emits Fastjson2 code through one buffer shared by native and codec writes. */
    void emitMethod(JavaWriter out, BindingValue value, String source, String target,
                    BindingPlan.WriteOutput output, NameAllocator names) {
        boolean utf8 = output == BindingPlan.WriteOutput.BYTES
                || output == BindingPlan.WriteOutput.OUTPUT_STREAM;
        FastjsonMode mode = utf8 ? FastjsonMode.UTF8 : FastjsonMode.UTF16;
        WriteOperations ops = WriteOperations.fastjson2(utf8);
        String generator = names.newName("generator");
        String nativeGenerator = names.newName("nativeGenerator");
        // Never attach the caller-owned destination before serialization succeeds.
        // close() flushes attached writers even if a compiled helper throws.
        String create = utf8 ? "createGeneratorUtf8()" : "createGenerator()";

        out.beginBlock("try (org.sjf4j.backend.fastjson2.binding.Fastjson2Generator "
                + generator + " = this.binder." + create + ")");
        ops.emitNativeGenerator(out, generator, nativeGenerator);

        // Raw field-name shortcuts depend on writer features. The fallback
        // must use the annotation-fixed config, not binder.writeNodeAsXxx(),
        // because a caller-injected Binder may use a different null policy.
        out.beginBlock("if (!org.sjf4j.backend.fastjson2.binding.Fastjson2Binder."
                + (utf8 ? "supportsRawUtf8Names(" : "supportsRawUtf16Names(")
                + nativeGenerator + "))");
        out.line(generator + ".start();");
        out.line("org.sjf4j.binding.StreamingIO.writeNode(" + generator + ", "
                + source + ", " + writes.runtimeConfig() + ");");
        out.line(generator + ".end();");
        switch (output) {
            case STRING:
                out.line("return " + generator + ".toString();");
                break;
            case BYTES:
                out.line("return " + generator + ".toBytes();");
                break;
            case WRITER:
            case OUTPUT_STREAM:
                out.line(nativeGenerator + ".flushTo(" + target + ");");
                out.line("return;");
                break;
            default:
                throw new AssertionError(output);
        }
        out.endBlock();

        if (value.helperRequired()) {
            out.beginBlock("if (" + source + " == null)");
            ops.writeNull(out, nativeGenerator);
            out.endBlock(" else {");
            out.indent();
            out.line(fastjsonHelperName(value, mode) + "("
                    + generator + ", " + source + ");");
            out.endBlock();
        } else {
            emitNativeValue(out, value, source, mode, nativeGenerator, generator, names.newName("item"));
        }

        switch (output) {
            case STRING:
                out.line("return " + generator + ".toString();");
                break;
            case BYTES:
                out.line("return " + generator + ".toBytes();");
                break;
            case WRITER:
            case OUTPUT_STREAM:
                // Commit only after the entire JSON value was written successfully.
                out.line(nativeGenerator + ".flushTo(" + target + ");");
                break;
            default:
                throw new AssertionError(output);
        }
        out.endBlock();
    }

    private String fastjsonHelperName(BindingValue value, FastjsonMode mode) {
        return writes.naming().helper(value, "write:" + mode.suffix,
                "write" + NameHints.type(value.type()) + mode.suffix);
    }

    /** Structural code is shared; a mode-specific APT adapter emits native tokens. */
    private final class ModeOperations implements StructuralWriteEmitter.Values {
        private final FastjsonMode mode;
        private final WriteOperations ops;

        ModeOperations(FastjsonMode mode) {
            this.mode = mode;
            this.ops = WriteOperations.fastjson2(mode == FastjsonMode.UTF8);
        }

        @Override
        public boolean includeNulls() { return writes.includeNulls(); }

        @Override
        public String runtimeConfig() { return writes.runtimeConfig(); }

        @Override
        public void writePropertyName(JavaWriter out, BindingValue owner, int index) {
            ops.writeName(out, owner.properties().get(index).name(), writes.compiledNameField(owner, index));
        }

        @Override
        public void writeValue(JavaWriter out, BindingValue value, String expression) {
            emitNativeValue(out, value, expression, mode);
        }

        @Override
        public void writeNonNullValue(JavaWriter out, BindingValue value, String expression) {
            if (value.helperRequired()) {
                out.line(fastjsonHelperName(value, mode) + "(generator, " + expression + ");");
                return;
            }
            switch (value.kind()) {
                case VALUE_CODEC:
                    CodecWriteEmitter.emit(out, value, expression, "generator", "nativeGenerator",
                            Backend.FASTJSON2, writes.naming(), writes.runtimeConfig(), true);
                    return;
                case RUNTIME:
                    writeRuntimeValue(out, expression);
                    return;
                case ENUM:
                    ops.writeEnum(out, "generator", "nativeGenerator", expression, writes.enumField(value, mode.suffix));
                    return;
                default:
                    if (value.scalar() == null) throw new AssertionError(value.kind());
                    ops.writeScalar(out, "generator", "nativeGenerator", value.scalar(), value.primitive(), expression);
            }
        }

        @Override
        public void writeRuntimeValue(JavaWriter out, String expression) {
            out.line("org.sjf4j.binding.StreamingIO.writeNode(generator, "
                    + expression + ", " + writes.runtimeConfig() + ");");
        }

    }

    /** Every structural helper has the same (generator, value) signature. */
    private void emitNativeHelper(JavaWriter out, BindingValue value, FastjsonMode mode) {
        out.beginBlock("private void " + fastjsonHelperName(value, mode)
                + "(org.sjf4j.backend.fastjson2.binding.Fastjson2Generator generator, "
                + value.type() + " value) throws java.io.IOException");
        if (StructuralWriteEmitter.needsNativeGenerator(value, Backend.FASTJSON2)) {
            WriteOperations.fastjson2(mode == FastjsonMode.UTF8).emitNativeGenerator(out, "generator", "nativeGenerator");
        }
        ModeOperations values = new ModeOperations(mode);
        StructuralWriteEmitter structure = new StructuralWriteEmitter(values, values.ops, writes.naming());
        structure.emitHelperBody(out, value);
        out.endBlock();
    }

    private void emitNativeValue(JavaWriter out, BindingValue value,
            String expression, FastjsonMode mode) {
        emitNativeValue(out, value, expression, mode, "nativeGenerator", "generator", "item");
    }

    private void emitNativeValue(JavaWriter out, BindingValue value,
            String expression, FastjsonMode mode, String nativeGenerator, String generator, String item) {
        WriteOperations ops = WriteOperations.fastjson2(mode == FastjsonMode.UTF8);
        if (value.helperRequired()) {
            out.beginBlock("if (" + expression + " == null)");
            ops.writeNull(out, nativeGenerator);
            out.endBlock(" else {");
            out.indent();
            out.line(fastjsonHelperName(value, mode) + "(" + generator + ", " + expression + ");");
            out.endBlock();
            return;
        }

        switch (value.kind()) {
            case VALUE_CODEC:
                CodecWriteEmitter.emit(out, value, expression, generator, nativeGenerator, Backend.FASTJSON2, writes.naming(), writes.runtimeConfig());
                return;
            case RUNTIME:
            case JSON_OBJECT:
            case JSON_ARRAY:
                out.line("org.sjf4j.binding.StreamingIO.writeNode("
                        + generator + ", " + expression + ", " + writes.runtimeConfig() + ");");
                return;
            case NUMBER:
                ops.writeScalar(out, generator, nativeGenerator, value.scalar(), value.primitive(), expression);
                return;
            case STRING:
                out.line(writes.stringHelper() + "(" + nativeGenerator + ", " + expression + ");");
                return;
            case CHARACTER:
                if (value.primitive()) {
                    ops.writeScalar(out, generator, nativeGenerator, value.scalar(), true, expression);
                } else {
                    out.beginBlock("");
                    out.line("Character " + item + " = " + expression + ";");
                    out.beginBlock("if (" + item + " == null)");
                    ops.writeNull(out, nativeGenerator);
                    out.endBlock(" else {");
                    out.indent();
                    ops.writeScalar(out, generator, nativeGenerator, value.scalar(), false, item);
                    out.endBlock();
                    out.endBlock();
                }
                return;
            case ENUM:
                out.beginBlock("");
                out.line(value.type() + " " + item + " = " + expression + ";");
                out.beginBlock("if (" + item + " == null)");
                ops.writeNull(out, nativeGenerator);
                out.endBlock(" else {");
                out.indent();
                ops.writeEnum(out, generator, nativeGenerator, item, writes.enumField(value, mode.suffix));
                out.endBlock();
                out.endBlock();
                return;
            default:
                break;
        }

        if (value.scalar() == null) throw new AssertionError(value.kind());
        if (value.primitive()) {
            ops.writeScalar(out, generator, nativeGenerator, value.scalar(), true, expression);
        } else {
            out.beginBlock("");
            out.line(value.type() + " " + item + " = " + expression + ";");
            out.beginBlock("if (" + item + " == null)");
            ops.writeNull(out, nativeGenerator);
            out.endBlock(" else {");
            out.indent();
            ops.writeScalar(out, generator, nativeGenerator, value.scalar(), false, item);
            out.endBlock();
            out.endBlock();
        }
    }

    void registerHelpers(GeneratedClass generated, BindingValue value) {
        for (FastjsonMode mode : fastjsonModes) {
            generated.addHelper(fastjsonHelperName(value, mode), out -> emitNativeHelper(out, value, mode));
        }
    }
}
