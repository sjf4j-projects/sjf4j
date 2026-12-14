package org.sjf4j.processor.streaming;

import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.Scalar;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;

import java.util.function.BiConsumer;

/** Shared write semantics. Callbacks execute only during annotation processing. */
public final class TypeWriteSupport {
    private TypeWriteSupport() {}

    public static String runtimeConfig(boolean includeNulls) {
        return includeNulls ? "org.sjf4j.NodeConfig.DEFAULT" : "org.sjf4j.NodeConfig.OMIT_NULLS";
    }

    public static void writeRuntimeValue(JavaWriter out, String generator, String expression, String config) {
        out.line("org.sjf4j.binding.StreamingIO.writeNode(" + generator + ", " + expression + ", " + config + ");");
    }

    public static String propertyExpression(TypeProperty property, String owner) {
        return property.constantString() == null
                ? NodeReadEmitter.property(property.access(), owner)
                : JavaWriter.stringLiteral(property.constantString());
    }

    public static boolean nonNullScalar(TypePlan value) {
        return value.kind() == TypePlan.Kind.ENUM
                || (value.scalar() != null && value.scalar() != Scalar.NUMBER);
    }

    public static String memberPresent(TypePlan value, String expression) {
        return "java.lang.Object".equals(value.type().toString())
                ? dynamicMemberPresent(expression) : expression + " != null";
    }

    public static String dynamicMemberPresent(String expression) {
        return "!org.sjf4j.util.Optionals.isNullOrEmpty(" + expression + ")";
    }

    public static void writeOptionalMember(JavaWriter out, TypePlan value, String expression,
                                     NameAllocator locals, Runnable writeName,
                                     BiConsumer<TypePlan, String> writeContent) {
        String local = locals.newName("optional");
        out.line(value.type() + " " + local + " = " + expression + ";");
        out.beginBlock("if (" + OptionalEmitter.isPresent(value.optionalKind(), local, false) + ")");
        TypePlan child = value.elementValue();
        String content = OptionalEmitter.get(value.optionalKind(), local);
        if (child.kind() == TypePlan.Kind.OPTIONAL) {
            writeOptionalMember(out, child, content, locals, writeName, writeContent);
        } else if (child.kind() == TypePlan.Kind.RUNTIME) {
            String item = locals.newName("content");
            out.line(child.type() + " " + item + " = " + content + ";");
            out.beginBlock("if (" + dynamicMemberPresent(item) + ")");
            writeName.run();
            writeContent.accept(child, item);
            out.endBlock();
        } else {
            writeName.run();
            writeContent.accept(child, content);
        }
        out.endBlock();
    }

    public static void emitOneOf(JavaWriter out, TypePlan value, TypeNames names,
                                 String config, BiConsumer<TypePlan, String> writeContent) {
        boolean knownSubtype = false;
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
            if (subtype.compiled != null || subtype.cachedPojo) {
                knownSubtype = true;
                break;
            }
        }
        if (knownSubtype) out.line("Class<?> actualClass = value.getClass();");
        int index = 0;
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
            String metadata = names.field(value, "subtypePojo:" + index++,
                    TypeNames.fieldType(subtype.type) + "_POJO_INFO");
            if (subtype.compiled == null && !subtype.cachedPojo) continue;
            String type = subtype.type.toString();
            out.beginBlock("if (actualClass == " + type + ".class)");
            if (subtype.cachedPojo) {
                out.line("org.sjf4j.binding.StreamingIO.writePojo(generator, value, "
                        + metadata + ", " + config + ");");
            } else {
                writeContent.accept(subtype.compiled, "((" + type + ") value)");
            }
            out.line("return;");
            out.endBlock();
        }

        // Preserve runtime handling for unknown or inaccessible subtypes.
        writeRuntimeValue(out, "generator", "value", config);
    }

    public static String codecRawMethod(String raw) {
        switch (raw) {
            case "java.lang.String": return "writeStringValue";
            case "java.lang.Boolean": return "writeBooleanValue";
            case "java.lang.Byte": return "writeByteValue";
            case "java.lang.Short": return "writeShortValue";
            case "java.lang.Integer": return "writeIntValue";
            case "java.lang.Long": return "writeLongValue";
            case "java.lang.Float": return "writeFloatValue";
            case "java.lang.Double": return "writeDoubleValue";
            case "java.math.BigInteger": return "writeBigIntegerValue";
            case "java.math.BigDecimal": return "writeBigDecimalValue";
            case "java.lang.Number": return "writeNumberValue";
            default: return null;
        }
    }

    public static String codecRawArgument(String raw) {
        String value = "((" + raw + ") rawValue)";
        switch (raw) {
            case "java.lang.Byte": return value + ".byteValue()";
            case "java.lang.Short": return value + ".shortValue()";
            case "java.lang.Integer": return value + ".intValue()";
            case "java.lang.Long": return value + ".longValue()";
            case "java.lang.Float": return value + ".floatValue()";
            case "java.lang.Double": return value + ".doubleValue()";
            case "java.lang.Boolean": return value + ".booleanValue()";
            default: return value;
        }
    }

    /** Typed raw conversion guard, shared by Portable and native codec emission. */
    public static void emitCodecRaw(JavaWriter out, TypePlan value, String info,
                                    String generator, String target, String method, String config) {
        if (method == null) {
            out.line(generator + ".writeRaw(" + info + ".valueToRaw(codecValue), " + config + ");");
            return;
        }
        out.line("Object rawValue = " + info + ".valueToRaw(codecValue);");
        out.beginBlock("if (" + info + ".rawClazz == " + value.codecRawType() + ".class)");
        out.beginBlock("if (rawValue == null)");
        out.line(target + ".writeNull();");
        out.endBlock(" else {");
        out.indent();
        out.line(target + "." + method + "(" + codecRawArgument(value.codecRawType().toString()) + ");");
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        out.line(generator + ".writeRaw(rawValue, " + config + ");");
        out.endBlock();
    }
}
