package org.sjf4j.processor.binding;

import org.sjf4j.processor.code.JavaWriter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** Emits native Fastjson2 cursor and pending scalar operations. */
class Fastjson2ReadOperations extends ReadOperations {

    @Override
    ReadOperations nativeOperations() {
        return new Fastjson2NativeReadOperations();
    }

    @Override
    boolean nativeContainers() {
        return true;
    }

    @Override
    void emitObjectStart(JavaWriter out, boolean insideObject, String onNull) {
        if (insideObject) {
            out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        } else {
            emitNativeStart(out, "OBJECT_START", "nextIfObjectStart", onNull);
        }
    }

    @Override
    void emitArrayStart(JavaWriter out, boolean insideArray, String onNull) {
        if (insideArray) {
            out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        } else {
            emitNativeStart(out, "ARRAY_START", "nextIfArrayStart", onNull);
        }
    }

    private void emitNativeStart(JavaWriter out, String kind, String startMethod, String onNull) {
        out.line("com.alibaba.fastjson2.JSONReader nativeParser = parser.nativeParser();");
        out.beginBlock("if (!nativeParser." + startMethod + "())");
        out.beginBlock("if (nativeParser.nextIfNull())");
        out.line(onNull);
        out.endBlock();
        out.line("throw new org.sjf4j.exception.BindingException(\"expected token '"
                + kind + "', but got \" + nativeParser.current());");
        out.endBlock();
    }

    @Override
    void emitArrayLoopStart(JavaWriter out) {
        out.beginBlock("while (!nativeParser.nextIfArrayEnd())");
    }

    @Override
    String arrayElementReadExpression(Scalar scalar, boolean primitive, String normalRead) {
        String nativeRead = nativeScalarRead(scalar, primitive);
        return nativeRead != null ? nativeRead : normalRead;
    }

    /**
     * Native scalar path. Keep nullable wrappers, enums, custom
     * conversions, containers and fallback on the existing StreamingParser
     * contract. Raw name matching in the enclosing loop guarantees a pending
     * value; the wrapper peek cache is already clear at this point.
     */
    @Override
    String nativeScalarRead(Scalar scalar, boolean primitive) {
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


    @Override
    boolean usesNameMatcher() {
        return true;
    }

    @Override
    String matcherType() {
        return "org.sjf4j.backend.fastjson2.binding.Fastjson2NameMatcher";
    }

    @Override
    String packedNameGuardHint() {
        return "FASTJSON2_LITTLE_ENDIAN";
    }

    @Override
    boolean packedNames() {
        return true;
    }

    @Override
    void emitPackedNameGuard(JavaWriter out, String field) {
        out.line("private static final boolean " + field + " = "
                + "java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN;");
    }

    @Override
    void emitPackedObjectLoopStart(JavaWriter out) {
        out.beginBlock("while (!nativeParser.nextIfObjectEnd())");
    }

    @Override
    void emitPackedNameDispatch(JavaWriter out, List<String> names, String endianField,
                                       IntConsumer matched) {
        Map<Integer, List<Integer>> rawNames = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (!rawEligible(name)) continue;
            String literal = "\"" + name + "\":";
            int prefix = (int) pack(literal, 0, 4);
            List<Integer> group = rawNames.get(prefix);
            if (group == null) {
                group = new ArrayList<>();
                rawNames.put(prefix, group);
            }
            group.add(i);
        }
        if (rawNames.isEmpty()) return;
        // On big-endian JVMs the ordinary matcher handles every name.
        out.beginBlock("if (" + endianField + ")");
        out.beginBlock("switch (nativeParser.getRawInt())");
        for (Map.Entry<Integer, List<Integer>> entry : rawNames.entrySet()) {
            out.line("case 0x" + Integer.toHexString(entry.getKey()) + ":");
            out.indent();
            for (int index : entry.getValue()) {
                out.beginBlock("if (" + rawMatchCall(names.get(index)) + ")");
                matched.accept(index);
                out.line("continue;");
                out.endBlock();
            }
            out.line("break;");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        out.line("break;");
        out.dedent();
        out.endBlock();
        out.endBlock();
    }

    private static boolean rawEligible(String name) {
        int length = name.length();
        if (length < 2 || length > 43) return false;
        for (int i = 0; i < length; i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c >= 0x7f || c == '"' || c == '\\') return false;
        }
        return true;
    }

    private static long pack(String literal, int start, int length) {
        long result = 0;
        for (int i = 0; i < length; i++) {
            result |= (long) literal.charAt(start + i) << (8 * i);
        }
        return result;
    }

    /**
     * Emit the native 2..43-character Fastjson2 matcher arguments at compile
     * time. After the four-byte raw prefix, the name has (length - 3)
     * remaining bytes. Each native matcher accepts 8-byte groups followed by
     * either a byte, an int, an int+byte, or an eight-byte group (which may
     * include the closing quote/colon for lengths ending in 6 or 7).
     */
    private static String rawMatchCall(String name) {
        int length = name.length();
        String literal = "\"" + name + "\":";
        StringBuilder call = new StringBuilder("nativeParser.nextIfName4Match")
                .append(length).append('(');

        int remaining = length - 3;
        int offset = 4;
        while (remaining >= 8) {
            appendRawArg(call, literal, offset, 8);
            remaining -= 8;
            offset += 8;
        }

        if (remaining == 1) {
            appendRawArg(call, literal, offset, 1);
        } else if (remaining >= 2 && remaining <= 4) {
            appendRawArg(call, literal, offset, 4);
        } else if (remaining == 5) {
            appendRawArg(call, literal, offset, 4);
            appendRawArg(call, literal, offset + 4, 1);
        } else if (remaining >= 6) {
            appendRawArg(call, literal, offset, 8);
        }

        return call.append(')').toString();
    }

    private static void appendRawArg(StringBuilder call, String literal, int offset, int bytes) {
        if (call.charAt(call.length() - 1) != '(') {
            call.append(", ");
        }
        long bits = pack(literal, offset, bytes);
        if (bytes == 1) {
            call.append("(byte) 0x").append(Long.toHexString(bits));
        } else if (bytes == 4) {
            call.append("0x").append(Long.toHexString(bits));
        } else if (bytes == 8) {
            call.append("0x").append(Long.toHexString(bits)).append('L');
        } else {
            throw new AssertionError("Unsupported raw-name argument width: " + bytes);
        }
    }

    @Override
    boolean nativeEnums() {
        return true;
    }

    @Override
    void emitEnumFields(JavaWriter out, String type, String ordinals, String byHash, String hashes) {
        out.line("private static final " + type + "[] " + ordinals
                + " = " + type + ".values();");
        out.line("private static final " + type + "[] " + byHash
                + " = " + ordinals + ".clone();");
        out.line("private static final long[] " + hashes
                + " = new long[" + ordinals + ".length];");
        out.beginBlock("static");
        out.beginBlock("for (int i = 0; i < " + ordinals + ".length; i++)");
        out.line(type + " constant = " + ordinals + "[i];");
        out.line("long hash = com.alibaba.fastjson2.util.Fnv.hashCode64(constant.name());");
        out.line("int j = i;");
        out.beginBlock("while (j > 0 && " + hashes + "[j - 1] > hash)");
        out.line(hashes + "[j] = " + hashes + "[j - 1];");
        out.line(byHash + "[j] = " + byHash + "[j - 1];");
        out.line("j--;");
        out.endBlock();
        out.line(hashes + "[j] = hash;");
        out.line(byHash + "[j] = constant;");
        out.endBlock();
        out.endBlock();
    }

    @Override
    void emitEnumHelper(JavaWriter out, String type, String method,
                               String ordinals, String byHash, String hashes) {
        out.beginBlock("private static " + type + " " + method
                + "(org.sjf4j.backend.fastjson2.binding.Fastjson2Parser parser)"
                + " throws java.io.IOException");
        out.line("return " + method + "(parser.nativeParser());");
        out.endBlock();
        out.blank();
        out.beginBlock("private static " + type + " " + method
                + "(com.alibaba.fastjson2.JSONReader nativeParser) throws java.io.IOException");
        out.beginBlock("if (nativeParser.nextIfNull())");
        out.line("return null;");
        out.endBlock();
        out.beginBlock("if (nativeParser.isString())");
        out.line("long hash = nativeParser.readValueHashCode();");
        out.line("int index = java.util.Arrays.binarySearch(" + hashes + ", hash);");
        out.beginBlock("if (index >= 0)");
        out.line("return " + byHash + "[index];");
        out.endBlock();
        out.line("throw new IllegalArgumentException("
                + "\"No enum constant \" + " + type + ".class.getName()"
                + " + \".\" + nativeParser.getString());");
        out.endBlock();
        out.beginBlock("if (nativeParser.isNumber())");
        out.line("int ordinal = nativeParser.readInt32Value();");
        out.beginBlock("if (ordinal >= 0 && ordinal < " + ordinals + ".length)");
        out.line("return " + ordinals + "[ordinal];");
        out.endBlock();
        out.line("throw new org.sjf4j.exception.BindingException("
                + "\"enum ordinal '\" + ordinal + \"' out of range for type '\""
                + " + " + type + ".class.getName() + \"'\");");
        out.endBlock();
        out.line("throw new org.sjf4j.exception.BindingException("
                + "\"cannot read enum '\" + " + type + ".class.getName()"
                + " + \"' from token '\" + nativeParser.current() + \"'\");");
        out.endBlock();
    }
}
