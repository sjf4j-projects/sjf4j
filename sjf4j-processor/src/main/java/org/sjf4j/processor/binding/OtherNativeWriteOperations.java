package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

/** Gson and JSON-P native output instructions. */
final class OtherNativeWriteOperations extends NativeWriteOperations {
    private final boolean gson;
    OtherNativeWriteOperations(boolean gson) { super(null); this.gson = gson; }
    @Override boolean characterBuffer() { return true; }
    @Override String nativeGeneratorType() {
        return gson ? "com.google.gson.stream.JsonWriter" : "jakarta.json.stream.JsonGenerator";
    }
    @Override void beginObject(JavaWriter out) { call(out, "nativeGenerator", gson ? "beginObject" : "writeStartObject", ""); }
    @Override void endObject(JavaWriter out) { call(out, "nativeGenerator", gson ? "endObject" : "writeEnd", ""); }
    @Override void beginArray(JavaWriter out) { call(out, "nativeGenerator", gson ? "beginArray" : "writeStartArray", ""); }
    @Override void endArray(JavaWriter out) { call(out, "nativeGenerator", gson ? "endArray" : "writeEnd", ""); }
    @Override void writeNull(JavaWriter out, String generator) { call(out, generator, gson ? "nullValue" : "writeNull", ""); }
    @Override void writeName(JavaWriter out, String expression) { call(out, "nativeGenerator", gson ? "name" : "writeKey", expression); }

    @Override void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        String arg = expression;
        switch (scalar) {
            case NUMBER:
                if (gson) call(out, nativeGenerator, "value", expression);
                else call(out, "org.sjf4j.backend.jsonp.binding.JsonpGenerator", "writeNativeNumber", nativeGenerator + ", " + expression);
                return;
            case CHARACTER:
                arg = primitive ? "Character.toString(" + expression + ")" : expression + ".toString()";
                break;
            case BYTE:
            case SHORT:
                if (!gson) arg = primitive ? "(int) (" + expression + ")" : expression + ".intValue()";
                break;
            case FLOAT:
                if (!primitive) arg = expression + ".doubleValue()";
                else if (!gson) arg = "(double) (" + expression + ")";
                break;
            default: break;
        }
        call(out, nativeGenerator, gson ? "value" : "write", arg);
    }

    @Override boolean nativeNumber() { return true; }
    @Override boolean nativeCodecWriter() { return true; }
    @Override String nativeCodecConstant(BindingValue value) { return standardStringCodec(value); }

    @Override void writeNativeCodec(JavaWriter out, String nativeWriter, String constant, String expression) {
        call(out, nativeWriter, gson ? "value" : "write", "UUID_CODEC".equals(constant)
                ? "org.sjf4j.value.FastUuid.toString(" + expression + ")" : expression + ".toString()");
    }

    @Override String codecRawMethod(String raw, boolean nativeWriter) {
        if (!nativeWriter) return super.codecRawMethod(raw, false);
        return super.codecRawMethod(raw, false) == null ? null : gson ? "value" : "write";
    }

    @Override void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, nativeGenerator, gson ? "value" : "write", expression + ".name()");
    }
}
