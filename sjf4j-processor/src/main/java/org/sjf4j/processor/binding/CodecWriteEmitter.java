package org.sjf4j.processor.binding;

import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeNames;

import org.sjf4j.processor.code.JavaWriter;

/** Generates a selected-Codec streaming path with raw-type-specialized fallback. */
final class CodecWriteEmitter {

    private CodecWriteEmitter() {}

    static boolean needsNativeWriter(TypePlan value, WriteOperations ops, boolean knownNonNull) {
        return ops.nativeCodecWriter() && (!knownNonNull || ops.nativeCodecConstant(value) != null || (value.codecRawType() != null
                && ops.codecRawMethod(value.codecRawType().toString(), true) != null));
    }

    static void emit(JavaWriter out, TypePlan value, String expression,
                     String generator, String nativeWriter, WriteOperations ops, TypeNames names,
                     String runtimeConfig, boolean knownNonNull) {
        out.beginBlock("");
        out.line(value.type() + " codecValue = " + expression + ";");
        if (!knownNonNull) {
            out.beginBlock("if (codecValue == null)");
            if (nativeWriter == null) ops.writeLogicalNull(out, generator);
            else ops.writeNull(out, nativeWriter);
            out.endBlock(" else {");
            out.indent();
        }

        String info = names.field(value, "valueInfo", TypeNames.lowerType(value.type()) + "ValueInfo");
        String constant = nativeWriter == null ? null : ops.nativeCodecConstant(value);
        if (constant != null) {
            out.beginBlock("if (" + info + ".codec == (Object) org.sjf4j.value.ValueCodec." + constant + ")");
            ops.writeNativeCodec(out, nativeWriter, constant, "codecValue");
            out.endBlock(" else if (" + info + ".streamGenerator != null) {");
            out.indent();
        } else {
            out.beginBlock("if (" + info + ".streamGenerator != null)");
        }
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
            out.beginBlock("if (rawValue == null)");
            if (nativeWriter == null) ops.writeLogicalNull(out, generator);
            else ops.writeNull(out, nativeWriter);
            out.endBlock(" else {");
            out.indent();
            ops.writeCodecRaw(out, generator, nativeWriter, value.codecRawType().toString());
            out.endBlock();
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
