package org.sjf4j.processor.streaming;

import org.sjf4j.processor.code.JavaWriter;

/** Gson and JSON-P native output instructions. */
final class OtherNativeWriteOperations extends NativeWriteOperations {
    private final boolean gson;
    OtherNativeWriteOperations(boolean gson) { super(null); this.gson = gson; }
    @Override public boolean characterBuffer() { return true; }
    @Override public String nativeGeneratorType() {
        return gson ? "com.google.gson.stream.JsonWriter" : "jakarta.json.stream.JsonGenerator";
    }
    @Override public void beginObject(JavaWriter out) { call(out, "nativeGenerator", gson ? "beginObject" : "writeStartObject", ""); }
    @Override public void endObject(JavaWriter out) { call(out, "nativeGenerator", gson ? "endObject" : "writeEnd", ""); }
    @Override public void beginArray(JavaWriter out) { call(out, "nativeGenerator", gson ? "beginArray" : "writeStartArray", ""); }
    @Override public void endArray(JavaWriter out) { call(out, "nativeGenerator", gson ? "endArray" : "writeEnd", ""); }
    @Override public void writeNull(JavaWriter out, String generator) { call(out, generator, gson ? "nullValue" : "writeNull", ""); }
    @Override public void writeName(JavaWriter out, String expression) { call(out, "nativeGenerator", gson ? "name" : "writeKey", expression); }

    @Override public void writeScalar(JavaWriter out, String generator, String nativeGenerator,
                                      Scalar scalar, boolean primitive, String expression) {
        String arg = expression;
        switch (scalar) {
            case NUMBER: call(out, generator, "writeNumber", expression); return;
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

    @Override public void writeEnum(JavaWriter out, String generator, String nativeGenerator, String expression, String field) {
        call(out, nativeGenerator, gson ? "value" : "write", expression + ".name()");
    }
}
