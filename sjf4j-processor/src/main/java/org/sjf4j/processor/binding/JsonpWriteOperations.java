package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** JSON-P native output instructions. */
final class JsonpWriteOperations extends NativeWriteOperations {
    JsonpWriteOperations() { super(null); }
    @Override boolean characterBuffer() { return true; }
    @Override String nativeGeneratorType() {
        return "jakarta.json.stream.JsonGenerator";
    }
    @Override void beginObject(JavaWriter out) { call(out, "nativeGenerator", "writeStartObject", ""); }
    @Override void endObject(JavaWriter out) { call(out, "nativeGenerator", "writeEnd", ""); }
    @Override void beginArray(JavaWriter out) { call(out, "nativeGenerator", "writeStartArray", ""); }
    @Override void endArray(JavaWriter out) { call(out, "nativeGenerator", "writeEnd", ""); }
    @Override void writeNull(JavaWriter out, String generator) { call(out, generator, "writeNull", ""); }
    @Override void writeName(JavaWriter out, String expression) { call(out, "nativeGenerator", "writeKey", expression); }

    @Override void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        String arg = expression;
        switch (scalar) {
            case NUMBER:
                call(out, "org.sjf4j.backend.jsonp.binding.JsonpGenerator", "writeNativeNumber", nativeGenerator + ", " + expression);
                return;
            case CHARACTER:
                arg = primitive ? "Character.toString(" + expression + ")" : expression + ".toString()";
                break;
            case BYTE:
            case SHORT:
                arg = primitive ? "(int) (" + expression + ")" : expression + ".intValue()";
                break;
            case FLOAT:
                if (!primitive) arg = expression + ".doubleValue()";
                else arg = "(double) (" + expression + ")";
                break;
            default: break;
        }
        call(out, nativeGenerator, "write", arg);
    }

    @Override boolean nativeNumber() { return true; }
    @Override boolean nativeCodecWriter() { return true; }
    @Override String nativeCodecConstant(BindingValue value) { return standardStringCodec(value); }

    @Override void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        call(out, nativeWriter, "write", "UUID_CODEC".equals(constant)
                ? "org.sjf4j.value.FastUuid.toString(" + expression + ")" : expression + ".toString()");
    }

    @Override String codecRawMethod(String raw, boolean nativeWriter) {
        if (!nativeWriter) return super.codecRawMethod(raw, false);
        return super.codecRawMethod(raw, false) == null ? null : "write";
    }

    @Override void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, nativeGenerator, "write", expression + ".name()");
    }
}
