package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.streaming.WriteOperations;

/** Generates a selected-Codec streaming path with raw-type-specialized fallback. */
final class CodecWriteEmitter {

    private CodecWriteEmitter() {}

    static void emit(JavaWriter out, BindingValue value, String expression,
                     String generator, String nativeWriter, Backend backend, BindingNames names,
                     String runtimeConfig) {
        emit(out, value, expression, generator, nativeWriter, backend, names, runtimeConfig, false);
    }

    static boolean needsNativeWriter(BindingValue value, Backend backend, boolean knownNonNull) {
        WriteOperations ops = WriteOperations.forBackend(backend);
        return ops.nativeCodecWriter() && (!knownNonNull || (value.codecRawType() != null
                && ops.codecRawMethod(value.codecRawType().toString(), true) != null));
    }

    static void emit(JavaWriter out, BindingValue value, String expression,
                     String generator, String nativeWriter, Backend backend, BindingNames names,
                     String runtimeConfig, boolean knownNonNull) {
        WriteOperations ops = WriteOperations.forBackend(backend);
        out.beginBlock("");
        out.line(value.type() + " codecValue = " + expression + ";");
        if (!knownNonNull) {
            out.beginBlock("if (codecValue == null)");
            if (nativeWriter == null) ops.writeLogicalNull(out, generator);
            else ops.writeNull(out, nativeWriter);
            out.endBlock(" else {");
            out.indent();
        }

        String info = names.field(value, "valueInfo", BindingNames.lowerType(value.type()) + "ValueInfo");
        out.beginBlock("if (" + info + ".streamGenerator != null)");
        out.line(info + ".streamGenerator.write(" + generator + ", codecValue);");
        out.endBlock(" else {");
        out.indent();
        String method = value.codecRawType() == null ? null
                : ops.codecRawMethod(value.codecRawType().toString(), nativeWriter != null);
        if (method == null) {
            ops.writeRaw(out, generator, info + ".valueToRaw(codecValue)", runtimeConfig);
        } else {
            out.line("Object rawValue = " + info + ".valueToRaw(codecValue);");
            out.beginBlock("if (" + info + ".rawClazz == "
                    + value.codecRawType() + ".class)");
            ops.writeCodecRaw(out, generator, nativeWriter, value.codecRawType().toString());
            out.endBlock(" else {");
            out.indent();
            // A different registered codec may use a different raw type.
            // Do not force the compiler's selected shape.
            ops.writeRaw(out, generator, "rawValue", runtimeConfig);
            out.endBlock();
        }
        out.endBlock();
        if (!knownNonNull) out.endBlock();
        out.endBlock();
    }
}
