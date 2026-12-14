package org.sjf4j.processor.type;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeWriteEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.creator.CreatorEmitter;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

/**
 * Emits backend-independent reads from the portable StreamingParser contract.
 *
 * <p>Binding owns cursor selection and Native specializations. This emitter
 * owns the recursive Portable realization of a shared TypePlan.</p>
 */
public final class PortableReadEmitter {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private final CompilationContext context;
    private final TypeNames names;
    private final boolean exactNumbers;
    private final String parserType;
    private final PortableReadCursor cursor;

    public PortableReadEmitter(CompilationContext context, TypeNames names,
                               boolean exactNumbers, String parserType, PortableReadCursor cursor) {
        this.context = context;
        this.names = names;
        this.exactNumbers = exactNumbers;
        this.parserType = parserType;
        this.cursor = cursor;
    }

    public void registerHelper(GeneratedClass generated, TypePlan value) {
        generated.addHelper(names.primaryHelper(value), out -> emitHelper(out, value));
    }

    public void registerOneOfHelpers(GeneratedClass generated, TypePlan value) {
        String helper = names.primaryHelper(value);
        if (value.oneOfByJsonType()) {
            generated.addHelper(helper, out -> emitOneOfJsonTypeRead(out, value));
            return;
        }
        generated.addHelper(helper, out -> emitOneOfReadHelper(out, value));
        for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
            int index = i;
            generated.addHelper(oneOfContentName(value, index),
                    out -> emitOneOfSubtypeContent(out, value,
                            value.oneOfSubtypes().get(index).compiled, index));
        }
    }

    public String matcherFieldName(TypePlan value) {
        return names.field(value, "matcher", TypeNames.fieldType(value.type()) + "_NAME_MATCHER");
    }

    public String readExpression(TypePlan value, String parser) {
        if (value.helperRequired()) return names.primaryHelper(value) + "(" + parser + ")";
        Scalar scalar = value.scalar();
        if (scalar != null) return scalarRead(parser, scalar, value.primitive());

        switch (value.kind()) {
            case VALUE_CODEC:
                Scalar rawScalar = value.codecRawScalar();
                String info = names.field(value, "valueInfo",
                        TypeNames.lowerType(value.type()) + "ValueInfo");
                String runtimeRead = STREAMING_IO + ".readValueCodec(" + parser + ", "
                        + info + ", " + readConfig() + ")";
                String codecRead;
                if (rawScalar == null) {
                    codecRead = runtimeRead;
                } else {
                    String rawClass = value.codecRawType().toString();
                    codecRead = "(" + info + ".rawClazz == " + rawClass + ".class ? "
                            + info + ".rawToValue("
                            + scalarRead(parser, rawScalar, false) + ") : " + runtimeRead + ")";
                }
                codecRead = "(" + info + ".streamParser != null ? "
                        + "(" + parser + ".readIfNull() ? null : "
                        + info + ".streamParser.read(" + parser + ")) : " + codecRead + ")";
                if (value.valueFormat() == null && value.valuePattern() == null) {
                    String set = names.field(value, "valueSet",
                            TypeNames.lowerType(value.type()) + "ValueSet");
                    String selected = STREAMING_IO + ".readValueSet(" + parser + ", "
                            + value.type() + ".class, " + value.type() + ".class, "
                            + set + ", " + readConfig() + ")";
                    return "(" + value.type() + ") (" + set + ".multiples ? "
                            + selected + " : " + codecRead + ")";
                }
                return "(" + value.type() + ") " + codecRead;

            case ENUM:
                return enumRead(parser, value.type().toString(), exactNumbers);

            case ONE_OF:
                if (value.oneOfKey() != null || value.oneOfByJsonType()) {
                    return names.primaryHelper(value) + "(" + parser + ")";
                }
                return (context.types.isObject(value.type()) ? "" : "(" + value.type() + ") ")
                        + "org.sjf4j.binding.OneOfIO.readOneOf(" + parser + ", "
                        + names.field(value, "oneOfInfo",
                        TypeNames.fieldType(value.type()) + "_ONE_OF_INFO") + ", " + readConfig() + ")";

            case RAW_MAP:
                return rawReadExpression(value, parser, true);

            case RAW_LIST:
                return rawReadExpression(value, parser, false);

            case RUNTIME:
                if (context.types.isObject(value.type())) return parser + ".readRaw(" + readConfig() + ")";
                return "(" + value.type() + ") " + STREAMING_IO + ".readNode(" + parser + ", "
                        + context.typeUtils.erasure(value.type()) + ".class, " + readConfig() + ")";

            default:
                throw new AssertionError("Unsupported Portable read kind " + value.kind());
        }
    }

    /** Shared property assignment used by both Portable and Native POJO readers. */
    public void emitPropertyReadExpression(JavaWriter out, TypeProperty property,
                                           String owner, String expression) {
        int index = property.creatorIndex();
        if (index < 0) {
            int pending = property.pendingIndex();
            if (pending >= 0) {
                out.line(names.creatorLocal(property) + " = " + expression + ";");
                out.line(names.pendingFlag(property) + " = true;");
            } else {
                out.line(NodeWriteEmitter.property(property.access(), owner, expression) + ";");
            }
            return;
        }
        boolean wide = property.creatorCount() > 64;
        String flag = wide ? "seen[" + index + "]" : "seen";
        String condition = wide ? flag : "(seen & (1L << " + index + ")) != 0L";
        out.beginBlock("if (" + condition + ")");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("duplicate creator argument assignment for '" + property.name() + "'")
                + ");");
        out.endBlock();
        out.line(wide ? flag + " = true;" : "seen |= (1L << " + index + ");");
        out.line(names.creatorLocal(property) + " = " + expression + ";");
    }

    public void emitOneOfPrefixReplay(JavaWriter out, TypePlan subtype) {
        out.beginBlock("for (int prefixIndex = 0; prefixIndex < prefixSize; prefixIndex++)");
        out.line("Object prefixRaw = prefixValues[prefixIndex];");
        out.beginBlock("switch (prefixNames[prefixIndex])");
        for (TypeProperty property : subtype.properties()) {
            out.line("case " + JavaWriter.stringLiteral(property.name()) + ":");
            for (String alias : property.aliases()) {
                out.line("case " + JavaWriter.stringLiteral(alias) + ":");
            }
            out.indent();
            out.beginBlock("");
            emitPropertyReadExpression(out, property, "value",
                    readOneOfPrefixValue(out, property.value(), "prefixRaw"));
            out.endBlock();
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

    public void emitDuplicateOneOfCheck(JavaWriter out, String discriminator, String name) {
        if (discriminator == null) return;
        out.beginBlock("if (" + JavaWriter.stringLiteral(discriminator) + ".equals(" + name + "))");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("duplicate oneOf discriminator key '" + discriminator + "'")
                + ");");
        out.endBlock();
    }

    public static String primitiveDefault(TypePlan value) {
        switch (value.kind()) {
            case BOOLEAN: return "false";
            case LONG: return "0L";
            case FLOAT: return "0f";
            case DOUBLE: return "0d";
            default: return "0";
        }
    }

    private void emitHelper(JavaWriter out, TypePlan value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + parserType + " parser) throws java.io.IOException");
        switch (value.kind()) {
            case OPTIONAL:
                emitOptional(out, value);
                break;
            case EXTERNAL:
                emitExternal(out, value);
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value, false, null);
                break;
            case JSON_OBJECT:
            case JSON_ARRAY:
                emitJsonContainer(out, value);
                break;
            case ARRAY:
                emitArray(out, value);
                break;
            case LIST:
                emitCollection(out, value, CompiledNodeKind.ARRAY_LIST);
                break;
            case SET:
                emitCollection(out, value, CompiledNodeKind.ARRAY_SET);
                break;
            case MAP:
                emitMap(out, value);
                break;
            default:
                throw new AssertionError("No Portable read helper for " + value.kind());
        }
        out.endBlock();
    }

    private void emitJsonContainer(JavaWriter out, TypePlan value) {
        boolean object = value.kind() == TypePlan.Kind.JSON_OBJECT;
        out.line("return " + STREAMING_IO + (object ? ".readJsonObject" : ".readJsonArray")
                + "(parser, " + readConfig() + ");");
    }

    private void emitOneOfJsonTypeRead(JavaWriter out, TypePlan value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + parserType + " parser) throws java.io.IOException");
        out.line("org.sjf4j.JsonType jsonType = parser.peek();");
        out.beginBlock("switch (jsonType)");
        out.line("case NULL:");
        out.indent();
        out.line("parser.readIfNull();");
        out.line("return null;");
        out.dedent();
        for (TypePlan.OneOfSubtype subtype : value.oneOfSubtypes()) {
            out.line("case " + subtype.jsonType.name() + ":");
            out.indent();
            out.line("return " + readExpression(subtype.compiled, "parser") + ";");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        if (value.oneOfFallbackNull()) {
            out.line("parser.skip();");
            out.line("return null;");
        } else {
            out.line("throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("oneOf mapping does not support jsonType=")
                    + " + jsonType + " + JavaWriter.stringLiteral(" for type '" + value.type() + "'") + ");");
        }
        out.dedent();
        out.endBlock();
        out.endBlock();
    }

    private void emitOneOfReadHelper(JavaWriter out, TypePlan value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + parserType + " parser) throws java.io.IOException");
        if (value.oneOfFallbackNull()) {
            out.line("org.sjf4j.JsonType jsonType = parser.peek();");
            out.beginBlock("if (jsonType != org.sjf4j.JsonType.OBJECT)");
            out.line("parser.skip();");
            out.line("return null;");
            out.endBlock();
        }
        out.beginBlock("if (!parser.beginObject())");
        out.line("return null;");
        out.endBlock();

        out.line("String[] prefixNames = null;");
        out.line("Object[] prefixValues = null;");
        out.line("int prefixSize = 0;");
        cursor.emitDiscriminatorLoopStart(out,
                cursor.usesNameMatcher() ? discriminatorMatcherFieldName(value) : null,
                value.oneOfKey());
        out.beginBlock("if (nameIndex == 0)");
        out.line("Object discriminator = parser.readRaw(" + readConfig() + ");");
        out.beginBlock("if (discriminator != null)");
        out.beginBlock("switch (String.valueOf(discriminator))");
        for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
            TypePlan.OneOfSubtype subtype = value.oneOfSubtypes().get(i);
            for (String when : subtype.when) {
                out.line("case " + JavaWriter.stringLiteral(when) + ":");
            }
            out.indent();
            out.line("return " + oneOfContentName(value, i)
                    + "(parser, prefixNames, prefixValues, prefixSize, discriminator);");
            out.dedent();
        }
        out.endBlock();
        out.endBlock();
        if (value.oneOfFallbackNull()) {
            out.beginBlock("while (parser.nextName() != null)");
            out.line("parser.skip();");
            out.endBlock();
            out.line("return null;");
        } else {
            out.beginBlock("if (discriminator == null)");
            out.line("throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("not found value for discriminator key '" + value.oneOfKey() + "'")
                    + ");");
            out.endBlock();
            out.line("throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("oneOf discriminator has no matching mapping: value='")
                    + " + discriminator + " + JavaWriter.stringLiteral("'") + ");");
        }
        out.endBlock();

        out.beginBlock("if (prefixNames == null)");
        out.line("prefixNames = new String[4];");
        out.line("prefixValues = new Object[4];");
        out.endBlock(" else if (prefixSize == prefixNames.length) {");
        out.indent();
        out.line("prefixNames = java.util.Arrays.copyOf(prefixNames, prefixSize << 1);");
        out.line("prefixValues = java.util.Arrays.copyOf(prefixValues, prefixSize << 1);");
        out.endBlock();
        out.line("prefixNames[prefixSize] = "
                + (cursor.usesNameMatcher() ? cursor.currentName("parser") : "name") + ";");
        out.line("prefixValues[prefixSize++] = parser.readRaw(" + readConfig() + ");");
        out.endBlock();
        if (value.oneOfFallbackNull()) {
            out.line("return null;");
        } else {
            out.line("throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("not found value for discriminator key '" + value.oneOfKey() + "'")
                    + ");");
        }
        out.endBlock();
    }

    private String discriminatorMatcherFieldName(TypePlan value) {
        return names.field(value, "discriminator",
                TypeNames.fieldType(value.type()) + "_DISCRIMINATOR_MATCHER");
    }

    private String oneOfContentName(TypePlan value, int index) {
        return names.helper(value, "subtypeContent:" + index,
                "read" + TypeNames.simpleType(value.oneOfSubtypes().get(index).type) + "Content");
    }

    private void emitOneOfSubtypeContent(JavaWriter out, TypePlan owner,
                                         TypePlan subtype, int index) {
        out.beginBlock("private " + subtype.type() + " " + oneOfContentName(owner, index)
                + "(" + parserType + " parser, String[] prefixNames, "
                + "Object[] prefixValues, int prefixSize, Object discriminator) throws java.io.IOException");
        emitPojo(out, subtype, true, owner.oneOfKey());
        out.endBlock();
    }

    private String readOneOfPrefixValue(JavaWriter out, TypePlan value, String raw) {
        String numeric = "org.sjf4j.util.Numbers.";
        String decoded = null;
        switch (value.kind()) {
            case STRING: return "(String) " + raw;
            case BOOLEAN: return "(Boolean) " + raw;
            case NUMBER: return "(Number) " + raw;
            case BYTE: decoded = numeric + "toByte((Number) " + raw + ")"; break;
            case SHORT: decoded = numeric + "toShort((Number) " + raw + ")"; break;
            case INT: decoded = numeric + "toInt((Number) " + raw + ")"; break;
            case LONG: decoded = numeric + "toLong((Number) " + raw + ")"; break;
            case FLOAT: decoded = numeric + "toFloat((Number) " + raw + ")"; break;
            case DOUBLE: decoded = numeric + "toDouble((Number) " + raw + ")"; break;
            case BIG_INTEGER: decoded = numeric + "toBigInteger((Number) " + raw + ")"; break;
            case BIG_DECIMAL: decoded = numeric + "toBigDecimal((Number) " + raw + ")"; break;
            case VALUE_CODEC:
                String codec = names.field(value, "valueInfo",
                        TypeNames.lowerType(value.type()) + "ValueInfo");
                if (value.valueFormat() == null && value.valuePattern() == null
                        && context.metadata.stableCodecRawType(value.type(), null) == null) {
                    String set = names.field(value, "valueSet",
                            TypeNames.lowerType(value.type()) + "ValueSet");
                    out.line("org.sjf4j.value.ValueInfo prefixCodec = " + raw + " != null && "
                            + set + ".multiples ? " + set
                            + ".selectForRead(org.sjf4j.JsonType.of(" + raw + "), null) : " + codec + ";");
                    codec = "prefixCodec";
                }
                return "(" + value.type() + ") " + codec + ".rawToValue("
                        + raw + " instanceof Number && Number.class.isAssignableFrom(" + codec + ".rawClazz)"
                        + " ? " + numeric + "to((Number) " + raw + ", " + codec + ".rawClazz)"
                        + " : " + raw + ")";
            case ONE_OF:
                if (value.oneOfOwner() != null) {
                    return "(" + raw + " == null ? null : (" + value.type()
                            + ") org.sjf4j.binding.OneOfIO.convertRawOneOf("
                            + raw + ", " + OneOfEmitter.infoSource(context, value)
                            + ", " + readConfig() + "))";
                }
                break;
            case RUNTIME:
                if (context.types.isObject(value.type())) return raw;
                break;
            default:
                break;
        }
        if (decoded != null) {
            return value.primitive() ? decoded : "(" + raw + " == null ? null : " + decoded + ")";
        }
        TypeMirror erased = context.typeUtils.erasure(value.type());
        if (context.typeUtils.isSameType(value.type(), erased)) {
            return "(" + value.type() + ") org.sjf4j.node.NodeMapper.convert("
                    + raw + ", " + erased + ".class, false, " + readConfig() + ")";
        }
        out.line("@SuppressWarnings(\"unchecked\")");
        out.line(value.type() + " prefixValue = (" + value.type()
                + ") org.sjf4j.node.NodeMapper.convert(" + raw
                + ", new org.sjf4j.TypeReference<" + value.type() + ">() {}.getType(), false, "
                + readConfig() + ");");
        return "prefixValue";
    }

    private void emitPojo(JavaWriter out, TypePlan value, boolean insideObject,
                          String consumedDiscriminator) {
        if (!value.noArgsCreator()) {
            emitCreator(out, value, insideObject, consumedDiscriminator);
            return;
        }
        if (!insideObject) emitObjectStart(out);
        out.line(value.type() + " value = " + CreatorEmitter.expression(value.creator(),
                java.util.Collections.emptyList(), false) + ";");
        if (consumedDiscriminator != null) emitOneOfPrefixReplay(out, value);
        emitObjectProperties(out, value, consumedDiscriminator, false);
        out.line("return value;");
    }

    private void emitCreator(JavaWriter out, TypePlan value, boolean insideObject,
                             String consumedDiscriminator) {
        if (!insideObject) emitObjectStart(out);
        names.prepareCreatorLocals(value);
        int argCount = value.creator().parameterTypes().size();
        String[] argumentNames = new String[argCount];
        int pendingCount = 0;
        for (TypeProperty property : value.properties()) {
            if (property.creatorIndex() >= 0) {
                String local = names.creatorLocal(property);
                argumentNames[property.creatorIndex()] = local;
                out.line(property.value().type() + " " + local + " = "
                        + (property.value().primitive() ? primitiveDefault(property.value()) : "null") + ";");
            } else if (property.pendingIndex() >= 0) {
                pendingCount++;
                out.line(property.value().type() + " " + names.creatorLocal(property) + " = "
                        + (property.value().primitive() ? primitiveDefault(property.value()) : "null") + ";");
                out.line("boolean " + names.pendingFlag(property) + " = false;");
            }
        }
        if (argCount != 0) {
            out.line(argCount <= 64 ? "long seen = 0L;"
                    : "boolean[] seen = new boolean[" + argCount + "];");
        }
        if (consumedDiscriminator != null) {
            for (TypeProperty property : value.properties()) {
                int index = property.creatorIndex();
                if (index < 0) continue;
                boolean matches = consumedDiscriminator.equals(property.name());
                if (!matches) {
                    for (String alias : property.aliases()) {
                        if (consumedDiscriminator.equals(alias)) {
                            matches = true;
                            break;
                        }
                    }
                }
                if (!matches) continue;
                if (property.value().kind() != TypePlan.Kind.STRING) {
                    throw new AssertionError("Compiled discriminator creator argument must be String");
                }
                out.line(names.creatorLocal(property) + " = String.valueOf(discriminator);");
                out.line(argCount <= 64 ? "seen |= (1L << " + index + ");"
                        : "seen[" + index + "] = true;");
            }
            emitOneOfPrefixReplay(out, value);
        }

        emitObjectProperties(out, value, consumedDiscriminator, true);
        String creation = CreatorEmitter.expression(value.creator(), java.util.Arrays.asList(argumentNames), false);
        if (pendingCount == 0) {
            out.line("return " + creation + ";");
            return;
        }
        out.line(value.type() + " value = " + creation + ";");
        for (TypeProperty property : value.properties()) {
            if (property.pendingIndex() < 0) continue;
            out.beginBlock("if (" + names.pendingFlag(property) + ")");
            out.line(NodeWriteEmitter.property(property.access(), "value", names.creatorLocal(property)) + ";");
            out.endBlock();
        }
        out.line("return value;");
    }

    private void emitObjectProperties(JavaWriter out, TypePlan value,
                                      String consumedDiscriminator, boolean creator) {
        if (cursor.usesNameMatcher() && !value.properties().isEmpty()) {
            cursor.emitMatchedNameLoopStart(out, matcherFieldName(value), () -> {
                emitDuplicateOneOfCheck(out, consumedDiscriminator, cursor.currentName("parser"));
                emitUnknownObjectProperty(out, value, cursor.currentName("parser"));
            });
            emitMatchedPojoProperty(out, value, true, consumedDiscriminator);
        } else {
            out.line("String name;");
            out.beginBlock("while ((name = parser.nextName()) != null)");
            emitStringPojoProperty(out, value, consumedDiscriminator);
        }
        out.endBlock();
    }

    private void emitMatchedPojoProperty(JavaWriter out, TypePlan value,
                                         boolean updateExpected, String consumedDiscriminator) {
        out.beginBlock("switch (nameIndex)");
        int index = 0;
        for (TypeProperty property : value.properties()) {
            int propertyIndex = index++;
            out.line("case " + propertyIndex + ":");
            out.indent();
            if (updateExpected && cursor.usesExpectedNameMatch()) {
                out.line("expectedNameIndex = " + (propertyIndex + 1) + ";");
            }
            emitPropertyReadExpression(out, property, "value",
                    readExpression(property.value(), "parser"));
            out.line("break;");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        emitDuplicateOneOfCheck(out, consumedDiscriminator, cursor.currentName("parser"));
        emitUnknownObjectProperty(out, value, cursor.currentName("parser"));
        out.line("break;");
        out.dedent();
        out.endBlock();
    }

    private void emitStringPojoProperty(JavaWriter out, TypePlan value,
                                        String consumedDiscriminator) {
        out.beginBlock("switch (name)");
        for (TypeProperty property : value.properties()) {
            out.line("case " + JavaWriter.stringLiteral(property.name()) + ":");
            out.indent();
            emitPropertyReadExpression(out, property, "value",
                    readExpression(property.value(), "parser"));
            out.line("break;");
            out.dedent();
            for (String alias : property.aliases()) {
                out.line("case " + JavaWriter.stringLiteral(alias) + ":");
                out.indent();
                emitPropertyReadExpression(out, property, "value",
                        readExpression(property.value(), "parser"));
                out.line("break;");
                out.dedent();
            }
        }
        out.line("default:");
        out.indent();
        emitDuplicateOneOfCheck(out, consumedDiscriminator, "name");
        emitUnknownObjectProperty(out, value, "name");
        out.line("break;");
        out.dedent();
        out.endBlock();
    }

    private void emitUnknownObjectProperty(JavaWriter out, TypePlan value, String nameExpression) {
        if (value.kind() != TypePlan.Kind.JOJO || !value.readDynamic()) {
            out.line("parser.skip();");
            return;
        }
        out.line("String unknownName = " + nameExpression + ";");
        if (!value.ignoredNames().isEmpty()) {
            StringBuilder condition = new StringBuilder();
            for (String name : value.ignoredNames()) {
                if (condition.length() > 0) condition.append(" || ");
                condition.append(JavaWriter.stringLiteral(name)).append(".equals(unknownName)");
            }
            out.beginBlock("if (" + condition + ")");
            out.line("parser.skip();");
            out.endBlock(" else {");
            out.indent();
        }
        out.line("java.util.LinkedHashMap<String, Object> dynamic = org.sjf4j.InternalAccess.dynamicMembers(value);");
        out.beginBlock("if (dynamic == null)");
        out.line("dynamic = new java.util.LinkedHashMap<>();");
        out.line("org.sjf4j.InternalAccess.dynamicMembers(value, dynamic);");
        out.endBlock();
        out.line("dynamic.put(unknownName, parser.readRaw(" + readConfig() + "));");
        if (!value.ignoredNames().isEmpty()) out.endBlock();
    }

    private void emitOptional(JavaWriter out, TypePlan value) {
        CompiledNodeKind kind = value.optionalKind();
        TypePlan child = value.elementValue();
        out.beginBlock("if (parser.readIfNull())");
        out.line("return " + OptionalEmitter.empty(kind) + ";");
        out.endBlock();
        String expression = readExpression(child, "parser");
        out.line("return " + OptionalEmitter.wrap(kind, expression,
                kind != CompiledNodeKind.OPTIONAL) + ";");
    }

    private void emitExternal(JavaWriter out, TypePlan value) {
        String adapter = value.externalAdapter();
        String type = value.type().toString();
        String cast = context.typeUtils.isSameType(value.type(),
                context.metadata.externalNode(value.type()).nodeType) ? "" : "(" + type + ") ";
        String classLiteral = context.typeUtils.erasure(value.type()) + ".class";
        TypePlan child = value.elementValue();
        out.line("org.sjf4j.JsonType jsonType = parser.peek();");
        out.beginBlock("switch (jsonType)");
        out.beginBlock("case NULL:");
        out.line("parser.readIfNull();");
        out.line("return null;");
        out.endBlock();
        out.line("case STRING: return " + cast + adapter + ".createValueNode("
                + scalarRead("parser", Scalar.STRING, false) + ");");
        out.line("case NUMBER: return " + cast + adapter + ".createValueNode("
                + scalarRead("parser", Scalar.NUMBER, false) + ");");
        out.line("case BOOLEAN: return " + cast + adapter + ".createValueNode("
                + scalarRead("parser", Scalar.BOOLEAN, true) + ");");
        out.beginBlock("case OBJECT:");
        out.line("parser.beginObject();");
        out.line(type + " value = " + cast + adapter + ".createObjectNode(" + classLiteral + ");");
        out.line("String name;");
        out.beginBlock("while ((name = parser.nextName()) != null)");
        out.line(adapter + ".putInObject(value, name, " + readExpression(child, "parser") + ");");
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.beginBlock("case ARRAY:");
        out.line("parser.beginArray();");
        out.line(type + " value = " + cast + adapter + ".createArrayNode(" + classLiteral + ");");
        out.beginBlock("while (parser.nextElement())");
        out.line(adapter + ".addInArray(value, " + readExpression(child, "parser") + ");");
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.line("default: throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("unsupported external input for '" + type + "'") + ");");
        out.endBlock();
    }

    private void emitArray(JavaWriter out, TypePlan value) {
        out.beginBlock("if (!parser.beginArray())");
        out.line("return null;");
        out.endBlock();
        String erased = context.typeUtils.erasure(value.type()).toString();
        String allocation = erased.replaceFirst("\\[\\]", "[8]");
        boolean cast = !erased.equals(value.type().toString());
        if (cast) out.line("@SuppressWarnings(\"unchecked\")");
        out.line(value.type() + " value = " + (cast ? "(" + value.type() + ") " : "")
                + "new " + allocation + ";");
        out.line("int size = 0;");
        out.beginBlock("while (parser.nextElement())");
        out.beginBlock("if (size == value.length)");
        out.line("value = java.util.Arrays.copyOf(value, size << 1);");
        out.endBlock();
        TypePlan element = value.elementValue();
        out.line("value[size++] = " + readExpression(element, "parser") + ";");
        out.endBlock();
        out.line("return size == value.length ? value : java.util.Arrays.copyOf(value, size);");
    }

    private void emitCollection(JavaWriter out, TypePlan value, CompiledNodeKind kind) {
        out.beginBlock("if (!parser.beginArray())");
        out.line("return null;");
        out.endBlock();
        out.line(value.type() + " value = " + CreatorEmitter.defaultContainer(kind, "") + ";");
        TypePlan element = value.elementValue();
        out.beginBlock("while (parser.nextElement())");
        out.line("value.add(" + readExpression(element, "parser") + ");");
        out.endBlock();
        out.line("return value;");
    }

    private void emitMap(JavaWriter out, TypePlan value) {
        emitObjectStart(out);
        out.line(value.type() + " value = "
                + CreatorEmitter.defaultContainer(CompiledNodeKind.OBJECT_MAP, "") + ";");
        out.line("String name;");
        out.beginBlock("while ((name = parser.nextName()) != null)");
        out.line("value.put(name, " + readExpression(value.mapValue(), "parser") + ");");
        out.endBlock();
        out.line("return value;");
    }

    private void emitObjectStart(JavaWriter out) {
        out.beginBlock("if (!parser.beginObject())");
        out.line("return null;");
        out.endBlock();
    }

    private String scalarRead(String parser, Scalar scalar, boolean primitive) {
        return scalarRead(parser, scalar, primitive, exactNumbers);
    }

    public static String scalarRead(String parser, Scalar scalar,
                                     boolean primitive, boolean exactNumbers) {
        String suffix = scalar.suffix;
        switch (scalar) {
            case NUMBER:
                if (exactNumbers) suffix += "Exact";
                break;
            case STRING:
            case BIG_INTEGER:
            case BIG_DECIMAL:
                break;
            default:
                if (primitive) suffix += "Value";
        }
        return parser + ".read" + suffix + "()";
    }

    public static String enumRead(String parser, String enumType, boolean exactNumbers) {
        String config = exactNumbers
                ? "org.sjf4j.NodeConfig.EXACT_NUMBERS"
                : "org.sjf4j.NodeConfig.DEFAULT";
        return "(" + enumType + ") " + STREAMING_IO + ".readEnum("
                + parser + ", " + enumType + ".class, " + config + ")";
    }

    private String rawReadExpression(TypePlan value, String parser, boolean map) {
        String expression = map ? parser + ".readRawObject(" + readConfig() + ")"
                : parser + ".readRawArray(" + readConfig() + ")";
        TypeElement container = context.elements.getTypeElement(map ? "java.util.Map" : "java.util.List");
        TypeMirror object = context.elements.getTypeElement("java.lang.Object").asType();
        TypeMirror sourceType = map
                ? context.typeUtils.getDeclaredType(container,
                        context.elements.getTypeElement("java.lang.String").asType(), object)
                : context.typeUtils.getDeclaredType(container, object);
        return context.typeUtils.isAssignable(sourceType, value.type())
                ? expression : "(" + value.type() + ") " + expression;
    }

    private String readConfig() {
        return exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "org.sjf4j.NodeConfig.DEFAULT";
    }
}
