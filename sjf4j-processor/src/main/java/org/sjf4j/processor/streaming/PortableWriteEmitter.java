package org.sjf4j.processor.streaming;

import org.sjf4j.annotation.Backend;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.Scalar;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;
import org.sjf4j.processor.type.TypeProperty;

import java.util.function.Predicate;

/** Emits recursive writes through the common StreamingGenerator contract. */
public final class PortableWriteEmitter {

    private final TypeNames names;
    private final StreamingMetadataEmitter metadata;
    private final String compiledNameType;
    private final boolean includeNulls;
    private final boolean directOutput;
    private final Predicate<TypePlan> writeHelper;
    private final String generatorType;

    public PortableWriteEmitter(CompilationContext context, TypeNames names,
                                Backend backend, boolean includeNulls, boolean directOutput,
                                Predicate<TypePlan> writeHelper, String generatorType) {
        this.names = names;
        this.metadata = new StreamingMetadataEmitter(context, names);
        this.compiledNameType = StreamingMetadataEmitter.compiledNameType(backend);
        this.includeNulls = includeNulls;
        this.directOutput = directOutput;
        this.writeHelper = writeHelper;
        this.generatorType = generatorType;
    }

    public void register(GeneratedClass generated, TypePlan value) {
        if (value.kind() == TypePlan.Kind.ONE_OF) {
            metadata.emitOneOfWriteMetadata(value, generated);
        }
        if (value.isCodec()) {
            metadata.emitCodecMetadata(value, generated);
            return;
        }
        if (!value.helperRequired() || !writeHelper.test(value)) return;
        if (value.kind() == TypePlan.Kind.POJO || value.kind() == TypePlan.Kind.JOJO) {
            StreamingMetadataEmitter.prepareCompiledNames(names, value);
            StreamingMetadataEmitter.registerCompiledNames(generated, names, value, compiledNameType);
        }
        generated.addHelper(names.primaryHelper(value), out -> emitHelper(out, value));
    }

    public void registerStringHelper(GeneratedClass generated) {
        String helper = names.sharedHelper("writeString");
        generated.addHelper(helper, out -> {
            out.beginBlock("private static void " + helper + "(" + generatorType
                    + " generator, String value) throws java.io.IOException");
            call(out, "generator", "writeString", "value");
            out.endBlock();
        });
    }

    private String runtimeConfig() {
        return includeNulls ? "org.sjf4j.NodeConfig.DEFAULT" : "org.sjf4j.NodeConfig.OMIT_NULLS";
    }

    private void writeRuntimeValue(JavaWriter out, String generator, String expression) {
        out.line("org.sjf4j.binding.StreamingIO.writeNode(" + generator + ", " + expression + ", " + runtimeConfig() + ");");
    }

    private void emitHelper(JavaWriter out, TypePlan value) {
        out.beginBlock("private void " + names.primaryHelper(value) + "(" + generatorType
                + " generator, " + value.type() + " value) throws java.io.IOException");
        if (!directOutput && value.kind() != TypePlan.Kind.OPTIONAL
                && value.kind() != TypePlan.Kind.JSON_OBJECT && value.kind() != TypePlan.Kind.JSON_ARRAY) {
            out.beginBlock("if (value == null)");
            call(out, "generator", "writeNull", "");
            out.line("return;");
            out.endBlock();
        }
        switch (value.kind()) {
            case OPTIONAL:
                emitOptional(out, value);
                break;
            case JSON_OBJECT:
            case JSON_ARRAY:
                writeRuntimeValue(out, "generator", "value");
                break;
            case ONE_OF:
                emitOneOf(out, value);
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value);
                break;
            case ARRAY:
                emitArray(out, value);
                break;
            case LIST:
            case SET:
                emitIterable(out, value);
                break;
            case MAP:
                emitMap(out, value);
                break;
            default:
                throw new AssertionError(value.kind());
        }
        out.endBlock();
    }

    public void writeValue(JavaWriter out, TypePlan value, String expression, String generator,
                           String item, boolean knownNonNull) {
        if (value.kind() == TypePlan.Kind.OPTIONAL || value.helperRequired()) {
            if (value.kind() != TypePlan.Kind.OPTIONAL && !writeHelper.test(value)) {
                writeRuntimeValue(out, generator, expression);
                return;
            }
            boolean guard = directOutput && value.kind() != TypePlan.Kind.OPTIONAL && !knownNonNull;
            if (guard) {
                out.beginBlock("if (" + expression + " == null)");
                call(out, generator, "writeNull", "");
                out.endBlock(" else {");
                out.indent();
            }
            out.line(names.primaryHelper(value) + "(" + generator + ", " + expression + ");");
            if (guard) out.endBlock();
            return;
        }
        switch (value.kind()) {
            case VALUE_CODEC:
                emitCodec(out, value, expression, generator, knownNonNull);
                return;
            case RUNTIME:
            case JSON_OBJECT:
            case JSON_ARRAY:
                writeRuntimeValue(out, generator, expression);
                return;
            default:
                break;
        }

        Scalar scalar = value.scalar();
        boolean enumeration = value.kind() == TypePlan.Kind.ENUM;
        if (scalar == null && !enumeration) throw new AssertionError("Unsupported write kind " + value.kind());
        if (!enumeration && (!directOutput || knownNonNull || value.primitive() || scalar == Scalar.NUMBER)) {
            call(out, generator, scalarMethod(scalar, value.primitive()), expression);
            return;
        }
        if (scalar == Scalar.STRING) {
            out.line(names.sharedHelper("writeString") + "(" + generator + ", " + expression + ");");
            return;
        }
        if (enumeration && knownNonNull) {
            call(out, generator, "writeStringValue", expression + ".name()");
            return;
        }

        out.beginBlock("");
        out.line(value.type() + " " + item + " = " + expression + ";");
        out.beginBlock("if (" + item + " == null)");
        call(out, generator, "writeNull", "");
        out.endBlock(" else {");
        out.indent();
        if (enumeration) call(out, generator, "writeStringValue", item + ".name()");
        else call(out, generator, scalarMethod(scalar, false), item);
        out.endBlock();
        out.endBlock();
    }

    static String scalarMethod(Scalar scalar, boolean primitive) {
        switch (scalar) {
            case STRING:
            case NUMBER:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                return "write" + scalar.suffix;
            default:
                return "write" + scalar.suffix + (primitive ? "Value" : "");
        }
    }

    private void writeValue(JavaWriter out, TypePlan value, String expression, boolean knownNonNull) {
        writeValue(out, value, expression, "generator", "item", knownNonNull);
    }

    private void emitOptional(JavaWriter out, TypePlan value) {
        out.beginBlock("if (!" + OptionalEmitter.isPresent(value.optionalKind(), "value", false) + ")");
        call(out, "generator", "writeNull", "");
        out.line("return;");
        out.endBlock();
        writeValue(out, value.elementValue(), OptionalEmitter.get(value.optionalKind(), "value"), true);
    }

    private void writeOptionalMember(JavaWriter out, TypePlan value, String expression,
                                     NameAllocator locals, Runnable writeName) {
        String local = locals.newName("optional");
        out.line(value.type() + " " + local + " = " + expression + ";");
        out.beginBlock("if (" + OptionalEmitter.isPresent(value.optionalKind(), local, false) + ")");
        TypePlan child = value.elementValue();
        String content = OptionalEmitter.get(value.optionalKind(), local);
        if (child.kind() == TypePlan.Kind.OPTIONAL) {
            writeOptionalMember(out, child, content, locals, writeName);
        } else if (child.kind() == TypePlan.Kind.RUNTIME) {
            String item = locals.newName("content");
            out.line(child.type() + " " + item + " = " + content + ";");
            out.beginBlock("if (" + dynamicMemberPresent(item) + ")");
            writeName.run();
            writeValue(out, child, item, true);
            out.endBlock();
        } else {
            writeName.run();
            writeValue(out, child, content, true);
        }
        out.endBlock();
    }

    private void emitPojo(JavaWriter out, TypePlan value) {
        NameAllocator locals = names.propertyLocals("generator", "nativeGenerator", "value",
                "memberCount", "entry", "dynamicValue", "item", "element", "codecValue",
                "rawValue", "encoded");
        call(out, "generator", "beginObject", "");
        if (!includeNulls) out.line("int memberCount = 0;");
        int index = 0;
        for (TypeProperty property : value.properties()) {
            TypePlan child = property.value();
            String expr = property.constantString() == null
                    ? NodeReadEmitter.property(property.access(), "value")
                    : JavaWriter.stringLiteral(property.constantString());
            int position = index++;
            if (child.kind() == TypePlan.Kind.OPTIONAL && !includeNulls) {
                writeOptionalMember(out, child, expr, locals, () -> emitPropertyName(out, value, position));
            } else if (includeNulls) {
                emitPropertyName(out, value, position);
                writeValue(out, child, expr, false);
            } else if (property.constantString() != null) {
                emitPropertyName(out, value, position);
                writeValue(out, child, expr, directOutput);
            } else if (!child.primitive()) {
                String propertyVar = locals.newName(NameHints.lowerCamel(property.name()));
                out.line(child.type() + " " + propertyVar + " = " + expr + ";");
                out.beginBlock("if (" + memberPresent(child, propertyVar) + ")");
                emitPropertyName(out, value, position);
                writeValue(out, child, propertyVar, directOutput
                        && (nonNullScalar(child) || child.helperRequired() || child.isCodec()));
                out.endBlock();
            } else {
                emitPropertyName(out, value, position);
                writeValue(out, child, expr, false);
            }
        }
        if (value.kind() == TypePlan.Kind.JOJO && value.writeDynamic()) {
            if (includeNulls) out.line("int memberCount = " + index + ";");
            out.beginBlock("for (java.util.Map.Entry<String, Object> entry : value.dynamicMembers().entrySet())");
            out.line("Object dynamicValue = entry.getValue();");
            if (!includeNulls) out.beginBlock("if (" + dynamicMemberPresent("dynamicValue") + ")");
            beforeSeparator(out, "Object", "memberCount++");
            call(out, "generator", "writeName", "entry.getKey()");
            writeRuntimeValue(out, "generator", "dynamicValue");
            if (!includeNulls) out.endBlock();
            out.endBlock();
        }
        call(out, "generator", "endObject", "");
    }

    private void emitPropertyName(JavaWriter out, TypePlan owner, int index) {
        if (includeNulls) {
            if (index > 0) call(out, "generator", "writeObjectSeparator", "");
        } else {
            beforeSeparator(out, "Object", "memberCount++");
        }
        call(out, "generator", "writeName", names.preparedName(owner, index));
    }

    private static void beforeSeparator(JavaWriter out, String kind, String ordinal) {
        out.beginBlock("if (" + ordinal + " > 0)");
        call(out, "generator", "write" + kind + "Separator", "");
        out.endBlock();
    }

    private static boolean nonNullScalar(TypePlan value) {
        return value.kind() == TypePlan.Kind.ENUM
                || (value.scalar() != null && value.scalar() != Scalar.NUMBER);
    }

    private void emitArray(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginArray", "");
        out.beginBlock("for (int i = 0; i < value.length; i++)");
        beforeSeparator(out, "Array", "i");
        writeValue(out, value.elementValue(), "value[i]", false);
        out.endBlock();
        call(out, "generator", "endArray", "");
    }

    private void emitIterable(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginArray", "");
        out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        beforeSeparator(out, "Array", "elementCount++");
        writeValue(out, value.elementValue(), "element", false);
        out.endBlock();
        call(out, "generator", "endArray", "");
    }

    private void emitMap(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginObject", "");
        out.line("int memberCount = 0;");
        out.beginBlock("for (java.util.Map.Entry<?, ?> entry : value.entrySet())");
        out.line("Object mapValue = entry.getValue();");
        TypePlan child = value.mapValue();
        String mapExpression = "java.lang.Object".equals(child.type().toString())
                ? "mapValue" : "((" + child.type() + ") mapValue)";
        if (!includeNulls && child.kind() == TypePlan.Kind.OPTIONAL) {
            NameAllocator locals = names.propertyLocals("generator", "nativeGenerator", "value",
                    "entry", "mapValue", "memberCount", "item", "codecValue", "rawValue", "encoded");
            writeOptionalMember(out, child, mapExpression, locals, () -> emitMapName(out));
        } else {
            if (!includeNulls) out.beginBlock("if (" + memberPresent(child, "mapValue") + ")");
            emitMapName(out);
            writeValue(out, child, mapExpression, directOutput && !includeNulls);
            if (!includeNulls) out.endBlock();
        }
        out.endBlock();
        call(out, "generator", "endObject", "");
    }

    private static void emitMapName(JavaWriter out) {
        beforeSeparator(out, "Object", "memberCount++");
        call(out, "generator", "writeName", "(String) entry.getKey()");
    }

    private static String memberPresent(TypePlan value, String expression) {
        return "java.lang.Object".equals(value.type().toString())
                ? dynamicMemberPresent(expression) : expression + " != null";
    }

    private static String dynamicMemberPresent(String expression) {
        return "!org.sjf4j.util.Optionals.isNullOrEmpty(" + expression + ")";
    }

    private void emitOneOf(JavaWriter out, TypePlan value) {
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
                        + metadata + ", " + runtimeConfig() + ");");
            } else {
                writeValue(out, subtype.compiled, "((" + type + ") value)", directOutput);
            }
            out.line("return;");
            out.endBlock();
        }

        // Preserve runtime handling for unknown or inaccessible subtypes.
        writeRuntimeValue(out, "generator", "value");
    }

    private void emitCodec(JavaWriter out, TypePlan value, String expression,
                           String generator, boolean knownNonNull) {
        out.beginBlock("");
        out.line(value.type() + " codecValue = " + expression + ";");
        if (!knownNonNull) {
            out.beginBlock("if (codecValue == null)");
            call(out, generator, "writeNull", "");
            out.endBlock(" else {");
            out.indent();
        }

        String info = names.field(value, "valueInfo", TypeNames.lowerType(value.type()) + "ValueInfo");
        out.beginBlock("if (" + info + ".streamGenerator != null)");
        out.line(info + ".streamGenerator.write(" + generator + ", codecValue);");
        out.endBlock(" else {");
        out.indent();
        String method = value.codecRawType() == null ? null : codecRawMethod(value.codecRawType().toString());
        if (method == null) {
            call(out, generator, "writeRaw", info + ".valueToRaw(codecValue), " + runtimeConfig());
        } else {
            out.line("Object rawValue = " + info + ".valueToRaw(codecValue);");
            out.beginBlock("if (" + info + ".rawClazz == " + value.codecRawType() + ".class)");
            out.beginBlock("if (rawValue == null)");
            call(out, generator, "writeNull", "");
            out.endBlock(" else {");
            out.indent();
            call(out, generator, method, codecRawArgument(value.codecRawType().toString()));
            out.endBlock();
            out.endBlock(" else {");
            out.indent();
            call(out, generator, "writeRaw", "rawValue, " + runtimeConfig());
            out.endBlock();
        }
        out.endBlock();
        if (!knownNonNull) out.endBlock();
        out.endBlock();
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

    private static void call(JavaWriter out, String generator, String method, String arguments) {
        out.line(generator + "." + method + "(" + arguments + ");");
    }
}
