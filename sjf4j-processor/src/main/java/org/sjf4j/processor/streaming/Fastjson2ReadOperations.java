package org.sjf4j.processor.streaming;

import org.sjf4j.JsonType;
import org.sjf4j.processor.code.JavaWriter;

/** Emits native Fastjson2 cursor and pending scalar operations. */
final class Fastjson2ReadOperations extends ReadOperations {

    @Override
    public boolean nativeContainers() {
        return true;
    }

    @Override
    public void emitObjectStart(JavaWriter out, boolean insideObject) {
        if (insideObject) {
            out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        } else {
            emitNativeStart(out, "OBJECT_START", "nextIfObjectStart");
        }
    }

    @Override
    public void emitArrayStart(JavaWriter out, boolean insideArray) {
        if (insideArray) {
            out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        } else {
            emitNativeStart(out, "ARRAY_START", "nextIfArrayStart");
        }
    }

    private void emitNativeStart(JavaWriter out, String kind, String startMethod) {
        out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        out.beginBlock("if (!nativeParser." + startMethod + "())");
        out.beginBlock("if (nativeParser.nextIfNull())");
        out.line("return null;");
        out.endBlock();
        out.line("throw new org.sjf4j.exception.BindingException(\"expected token '"
                + kind + "', but got \" + nativeParser.current());");
        out.endBlock();
    }

    @Override
    public void emitArrayLoopStart(JavaWriter out, JsonType nativeContainer, Scalar scalar) {
        out.beginBlock("while (!nativeParser.nextIfArrayEnd())");
    }

    @Override
    public String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        String nativeRead = nativeScalarRead(scalar, primitive);
        return nativeRead != null ? nativeRead : normalRead;
    }

    /**
     * Experimental native scalar path. Keep nullable wrappers, enums, custom
     * conversions, containers and fallback on the existing StreamingParser
     * contract. Raw name matching in the enclosing loop guarantees a pending
     * value; the wrapper peek cache is already clear at this point.
     */
    @Override
    public String nativeScalarRead(Scalar scalar, boolean primitive) {
        if (scalar == Scalar.STRING) {
            return "nativeParser.readString()";
        }
        if (scalar == null || !primitive) {
            return null;
        }
        switch (scalar) {
            case BOOLEAN:
                return "nativeParser.readBoolValue()";
            case BYTE:
                return "nativeParser.readInt8Value()";
            case SHORT:
                return "nativeParser.readInt16Value()";
            case INT:
                return "nativeParser.readInt32Value()";
            case LONG:
                return "nativeParser.readInt64Value()";
            case FLOAT:
                return "nativeParser.readFloatValue()";
            case DOUBLE:
                return "nativeParser.readDoubleValue()";
            default:
                return null;
        }
    }

}
