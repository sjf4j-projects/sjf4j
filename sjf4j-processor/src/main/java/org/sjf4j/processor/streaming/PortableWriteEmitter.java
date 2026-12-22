package org.sjf4j.processor.streaming;

import org.sjf4j.annotation.Backend;
import org.sjf4j.processor.CompilationContext;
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

import static org.sjf4j.processor.streaming.TypeWriteSupport.*;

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
        if (directOutput) {
            String member = names.sharedHelper("writeStringMember");
            generated.addHelper(member, out -> {
                if (includeNulls) {
                    out.beginBlock("private static void " + member + "(" + generatorType
                            + " generator, org.sjf4j.binding.CompiledName name, String value, boolean separated) throws java.io.IOException");
                    call(out, "generator", "writeName", "name, separated");
                    call(out, "generator", "writeString", "value");
                } else {
                    out.beginBlock("private static int " + member + "(" + generatorType
                            + " generator, org.sjf4j.binding.CompiledName name, String value, int count) throws java.io.IOException");
                    out.beginBlock("if (value != null)");
                    call(out, "generator", "writeName", "name, count > 0");
                    call(out, "generator", "writeString", "value");
                    out.line("return count + 1;");
                    out.endBlock();
                    out.line("return count;");
                }
                out.endBlock();
            });
        }
    }

    private String runtimeConfig() {
        return TypeWriteSupport.runtimeConfig(includeNulls);
    }

    private void writeRuntimeValue(JavaWriter out, String generator, String expression) {
        TypeWriteSupport.writeRuntimeValue(out, generator, expression, runtimeConfig());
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
                TypeWriteSupport.emitOneOf(out, value, names, runtimeConfig(),
                        (child, expression) -> writeValue(out, child, expression, directOutput));
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value);
                break;
            case ARRAY:
                emitArray(out, value);
                break;
            case LIST:
                emitList(out, value);
                break;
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
        if (value.kind() == TypePlan.Kind.WIRE_VALUE) {
            if (knownNonNull) {
                call(out, generator, "writeWireValue", expression);
            } else {
                out.beginBlock("if (" + expression + " == null)");
                call(out, generator, "writeNull", "");
                out.endBlock(" else {");
                out.indent();
                call(out, generator, "writeWireValue", expression);
                out.endBlock();
            }
            return;
        }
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
        TypeWriteSupport.writeOptionalMember(out, value, expression, locals, writeName,
                (child, content) -> writeValue(out, child, content, true));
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
            String expr = propertyExpression(property, "value");
            int position = index++;
            if (directOutput && child.kind() == TypePlan.Kind.STRING) {
                String member = names.sharedHelper("writeStringMember");
                String args = "generator, " + names.preparedName(value, position) + ", " + expr + ", ";
                if (includeNulls) {
                    out.line(member + "(" + args + (position > 0) + ");");
                } else {
                    out.line("memberCount = " + member + "(" + args + "memberCount);");
                }
            } else if (child.kind() == TypePlan.Kind.OPTIONAL && !includeNulls) {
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

    private void emitArray(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginArray", "");
        out.beginBlock("for (int i = 0; i < value.length; i++)");
        beforeSeparator(out, "Array", "i");
        writeValue(out, value.elementValue(), "value[i]", false);
        out.endBlock();
        call(out, "generator", "endArray", "");
    }

    private void emitList(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginArray", "");
        out.beginBlock("if (value instanceof java.util.RandomAccess)");
        out.beginBlock("for (int i = 0, n = value.size(); i < n; i++)");
        beforeSeparator(out, "Array", "i");
        out.line(value.elementValue().type() + " element = value.get(i);");
        writeValue(out, value.elementValue(), "element", false);
        out.endBlock();
        out.endBlock(" else {");
        out.indent();
        emitIterableElements(out, value);
        out.endBlock();
        call(out, "generator", "endArray", "");
    }

    private void emitIterable(JavaWriter out, TypePlan value) {
        call(out, "generator", "beginArray", "");
        emitIterableElements(out, value);
        call(out, "generator", "endArray", "");
    }

    private void emitIterableElements(JavaWriter out, TypePlan value) {
        out.line("int elementCount = 0;");
        out.beginBlock("for (" + value.elementValue().type() + " element : value)");
        beforeSeparator(out, "Array", "elementCount++");
        writeValue(out, value.elementValue(), "element", false);
        out.endBlock();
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
        TypeWriteSupport.emitCodecRaw(out, value, info, generator, generator, method, runtimeConfig());
        out.endBlock();
        if (!knownNonNull) out.endBlock();
        out.endBlock();
    }

    private static void call(JavaWriter out, String generator, String method, String arguments) {
        out.line(generator + "." + method + "(" + arguments + ");");
    }
}
