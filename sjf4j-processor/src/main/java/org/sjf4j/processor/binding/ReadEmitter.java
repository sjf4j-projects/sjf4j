package org.sjf4j.processor.binding;

import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.property.PropertyAccess;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

/** Emits direct concrete-parser binding code. */
final class ReadEmitter {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";
    private static final String NAME_MATCHER = "org.sjf4j.binding.NameMatcher";

    private final CompilationContext context;
    private final BackendSpec backend;
    private final BindingNames names;
    private final boolean exactNumbers;
    private final Jackson2ReadEmitter jackson2;
    private final Jackson3ReadEmitter jackson3;
    private final Jackson3NativeReadEmitter jackson3Native;
    private final Fastjson2ReadEmitter fastjson2;
    private final NativeReadEmitter nativeRead;

    ReadEmitter(CompilationContext context, BackendSpec backend, BindingNames names,
                boolean exactNumbers) {
        this.context = context;
        this.backend = backend;
        this.names = names;
        this.exactNumbers = exactNumbers;
        this.jackson2 = backend.backend() == Backend.JACKSON2
                ? new Jackson2ReadEmitter() : null;
        this.jackson3 = backend.backend() == Backend.JACKSON3
                ? new Jackson3ReadEmitter() : null;
        this.jackson3Native = jackson3 == null ? null : new Jackson3NativeReadEmitter(names);
        this.fastjson2 = backend.backend() == Backend.FASTJSON2
                ? new Fastjson2ReadEmitter(names) : null;
        this.nativeRead = jackson2 != null ? jackson2
                : jackson3 != null ? jackson3 : fastjson2;
    }

    void registerEnums(BindingValue value) {
        if (fastjson2 != null) fastjson2.register(value);
    }

    void emitEnumFields(GeneratedClass generated) {
        if (fastjson2 == null || !fastjson2.hasEnums()) return;
        generated.addField(out -> fastjson2.emitFields(out));
        fastjson2.registerHelpers(generated);
    }

    boolean usesNameMatcher() {
        return backend.usesNameMatcher();
    }

    void emitMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled) {
        BindingPlan plan = compiled.plan();
        BindingValue value = compiled.value();

        BindingSource.beginOverride(out, plan.method());
        String input = BindingSource.parameterName(plan, 0);
        NameAllocator names = NameAllocator.forMethod(plan.method().declaration());
        String parser = names.newName("parser");

        out.beginBlock("try (" + backend.parserType() + " " + parser
                + " = this.binder.createParser(" + input + "))");
        emitReadBody(out, plan, value, parser, names);
        out.endBlock();

        BindingSource.endOverride(out, plan);
    }

    private void emitReadBody(JavaWriter out, BindingPlan plan, BindingValue value,
                              String parser, NameAllocator names) {
        String result = names.newName("result");

        out.line(parser + ".start();");

        String expression = nativeJackson3Input(plan) && value.helperRequired()
                && supportsJackson3Native(value)
                ? jackson3Native.helperName(value) + "(" + parser + ".nativeParser())"
                : readExpression(value, parser);
        out.line(plan.valueType() + " " + result + " = " + expression + ";");

        out.line(parser + ".end();");
        out.line("return " + result + ";");
    }

    /**
     * Compile-time selection only for measured UTF-8 sources: byte[] and
     * InputStream. String/Reader and external JsonParser inputs retain their
     * original compiled wrapper semantics.
     */
    private boolean nativeJackson3Input(BindingPlan plan) {
        javax.lang.model.type.TypeMirror input =
                plan.method().type().getParameterTypes().get(0);
        if ("byte[]".equals(input.toString())) return true;
        javax.lang.model.element.TypeElement stream =
                context.elements.getTypeElement("java.io.InputStream");
        return stream != null && context.typeUtils.isAssignable(
                input, stream.asType());
    }

    private boolean supportsJackson3Native(BindingValue value) {
        return jackson3Native != null && jackson3Native.supports(value);
    }

    void emitNameMatcherField(JavaWriter out, BindingValue value) {
        if (!backend.usesNameMatcher() ||
                (value.kind() != BindingValue.Kind.POJO && value.kind() != BindingValue.Kind.JOJO) ||
                value.properties().isEmpty()) {
            return;
        }

        StringBuilder line = new StringBuilder();
        line.append("private static final ")
                .append(jackson2 != null ? backend.matcherType() : NAME_MATCHER)
                .append(' ')
                .append(matcherFieldName(value))
                .append(" = new ")
                .append(backend.matcherType())
                .append("(new String[]{");

        for (int i = 0; i < value.properties().size(); i++) {
            if (i > 0) line.append(", ");
            line.append(JavaWriter.stringLiteral(value.properties().get(i).name()));
        }
        line.append("}, new String[][]{");
        for (int i = 0; i < value.properties().size(); i++) {
            if (i > 0) line.append(", ");
            line.append('{');
            String[] aliases = value.properties().get(i).aliases();
            for (int j = 0; j < aliases.length; j++) {
                if (j > 0) line.append(", ");
                line.append(JavaWriter.stringLiteral(aliases[j]));
            }
            line.append('}');
        }
        line.append("});");
        out.line(line.toString());
        if (supportsJackson3Native(value)) {
            out.line("private static final tools.jackson.core.sym.PropertyNameMatcher "
                    + jackson3Native.matcherFieldName(value) + " = "
                    + "((org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher) "
                    + matcherFieldName(value) + ").nativeMatcher();");
        }
    }

    void emitHelper(JavaWriter out, BindingValue value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + backend.parserType() + " parser) throws java.io.IOException");

        switch (value.kind()) {
            case EXTERNAL:
                emitExternal(out, value);
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value);
                break;
            case JSON_OBJECT:
                out.line("return " + STREAMING_IO + ".readJsonObject(parser, " + readConfig() + ");");
                break;
            case JSON_ARRAY:
                out.line("return " + STREAMING_IO + ".readJsonArray(parser, " + readConfig() + ");");
                break;

            case ARRAY:
                emitArray(out, value);
                break;

            case LIST:
                emitList(out, value);
                break;

            case SET:
                emitSet(out, value);
                break;

            case MAP:
                emitMap(out, value);
                break;

            default:
                throw new AssertionError("No read helper for " + value.kind());
        }

        out.endBlock();
    }

    void registerHelpers(GeneratedClass generated, BindingValue value) {
        generated.addHelper(names.primaryHelper(value), out -> emitHelper(out, value));
        if (supportsJackson3Native(value)) {
            generated.addHelper(jackson3Native.helperName(value),
                    out -> jackson3Native.emitHelper(out, value, this));
        }
        if (fastjson2 != null && value.creator() == null
                && (value.kind() == BindingValue.Kind.POJO || value.kind() == BindingValue.Kind.JOJO)
                && !value.properties().isEmpty()) {
            generated.addHelper(fastjson2.fallbackMethod(value),
                    out -> fastjson2.emitFallback(out, value, this));
        }
    }

    /** Dispatch on the next JSON token, then reuse the normal compiled reader. */
    void emitOneOfJsonTypeRead(JavaWriter out, BindingValue value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + backend.parserType() + " parser) throws java.io.IOException");
        out.line("org.sjf4j.JsonType jsonType = parser.peekToken().jsonType();");
        out.beginBlock("switch (jsonType)");
        out.line("case NULL:");
        out.indent();
        out.line("parser.nextIfNull();");
        out.line("return null;");
        out.dedent();
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            BindingValue child = subtype.compiled;
            out.line("case " + subtype.jsonType.name() + ":");
            out.indent();
            // Jackson native container helpers start on the current token and
            // require that the wrapper has no pending lookahead.
            if (jackson2 != null || jackson3 != null) {
                switch (child.kind()) {
                    case POJO:
                    case JOJO:
                        if (!child.properties().isEmpty()) out.line("parser.readObjectStart();");
                        break;
                    case ARRAY:
                    case LIST:
                    case SET:
                        out.line("parser.readArrayStart();");
                        break;
                    default:
                        break;
                }
            }
            out.line("return " + readExpression(child, "parser") + ";");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        if (value.oneOfFallbackNull()) {
            out.line("parser.skipNode();");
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

    /** Compile CURRENT/key OneOf without depending on discriminator position. */
    void emitOneOfReadHelper(JavaWriter out, BindingValue value) {
        out.beginBlock("private " + value.type() + " " + names.primaryHelper(value)
                + "(" + backend.parserType() + " parser) throws java.io.IOException");
        out.beginBlock("if (!parser.nextIfObjectStart())");
        out.beginBlock("if (parser.nextIfNull())");
        out.line("return null;");
        out.endBlock();
        if (value.oneOfFallbackNull()) {
            out.line("parser.skipNode();");
            out.line("return null;");
        } else {
            out.line("parser.readObjectStart();");
        }
        out.endBlock();

        // The usual discriminator-first layout allocates nothing for buffering.
        // Earlier names retain their actual JSON order for duplicate detection.
        out.line("String[] prefixNames = null;");
        out.line("Object[] prefixValues = null;");
        out.line("int prefixSize = 0;");
        out.line("int nameIndex;");
        out.beginBlock("while ((nameIndex = parser.nextNameMatch("
                + names.field(value, "discriminator", BindingNames.fieldType(value.type()) + "_DISCRIMINATOR_MATCHER") + ", 0)) != " + NAME_MATCHER + ".OBJECT_END)");
        out.beginBlock("if (nameIndex == 0)");
        out.line("Object discriminator = parser.readRaw(" + readConfig() + ");");
        out.beginBlock("if (discriminator != null)");
        out.beginBlock("switch (String.valueOf(discriminator))");
        for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
            BindingValue.OneOfSubtype subtype = value.oneOfSubtypes().get(i);
            for (String when : subtype.when) {
                out.line("case " + JavaWriter.stringLiteral(when) + ":");
            }
            out.indent();
            out.line("return " + names.helper(value, "subtypeContent:" + i,
                    "read" + BindingNames.simpleType(subtype.type) + "Content")
                    + "(parser, prefixNames, prefixValues, prefixSize, discriminator);");
            out.dedent();
        }
        out.endBlock(); // switch
        out.endBlock(); // if non-null
        if (value.oneOfFallbackNull()) {
            out.beginBlock("while (!parser.nextIfObjectEnd())");
            out.line("parser.nextName();");
            out.line("parser.skipNode();");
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
        out.endBlock(); // if discriminator

        out.beginBlock("if (prefixNames == null)");
        out.line("prefixNames = new String[4];");
        out.line("prefixValues = new Object[4];");
        out.endBlock(" else if (prefixSize == prefixNames.length) {");
        out.indent();
        out.line("prefixNames = java.util.Arrays.copyOf(prefixNames, prefixSize << 1);");
        out.line("prefixValues = java.util.Arrays.copyOf(prefixValues, prefixSize << 1);");
        out.endBlock();
        out.line("prefixNames[prefixSize] = parser.currentName();");
        out.line("prefixValues[prefixSize++] = parser.readRaw(" + readConfig() + ");");
        out.endBlock(); // while

        if (value.oneOfFallbackNull()) {
            out.line("return null;");
        } else {
            out.line("throw new org.sjf4j.exception.BindingException("
                    + JavaWriter.stringLiteral("not found value for discriminator key '" + value.oneOfKey() + "'")
                    + ");");
        }
        out.endBlock();
    }

    /** Continue parsing after the discriminator; replay only the raw prefix. */
    void emitOneOfSubtypeContent(JavaWriter out, BindingValue owner,
                                 BindingValue subtype, int index) {
        out.beginBlock("private " + subtype.type() + " " + names.helper(owner,
                "subtypeContent:" + index, "read" + BindingNames.simpleType(subtype.type()) + "Content")
                + "(" + backend.parserType()
                + " parser, String[] prefixNames, Object[] prefixValues, int prefixSize,"
                + " Object discriminator) throws java.io.IOException");
        emitPojo(out, subtype, true, owner.oneOfKey());
        out.endBlock();
    }

    /** Reuse normal property assignment and Creator duplicate checks for buffered fields. */
    private void emitOneOfPrefixReplay(JavaWriter out, BindingValue subtype) {
        out.beginBlock("for (int prefixIndex = 0; prefixIndex < prefixSize; prefixIndex++)");
        out.line("Object prefixRaw = prefixValues[prefixIndex];");
        out.beginBlock("switch (prefixNames[prefixIndex])");
        for (BindingProperty property : subtype.properties()) {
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
        out.line("break;"); // unknown fields do not belong to compiled POJOs
        out.dedent();
        out.endBlock(); // switch
        out.endBlock(); // for
    }

    /** Keep scalar prefix conversions direct; delegate complex raw nodes to Runtime. */
    private String readOneOfPrefixValue(JavaWriter out, BindingValue value, String raw) {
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
                        BindingNames.lowerType(value.type()) + "ValueInfo");
                if (value.valueFormat() == null && value.valuePattern() == null
                        && context.metadata.stableCodecRawType(value.type(), null) == null) {
                    String set = names.field(value, "valueSet",
                            BindingNames.lowerType(value.type()) + "ValueSet");
                    out.line("org.sjf4j.value.ValueInfo prefixCodec = " + raw + " != null && "
                            + set + ".multiples ? " + set
                            + ".selectForRead(org.sjf4j.JsonType.of(" + raw + "), null) : " + codec + ";");
                    codec = "prefixCodec";
                }
                // Preserve numeric normalization for the selected raw class.
                return "(" + value.type() + ") " + codec + ".rawToValue("
                        + raw + " instanceof Number && Number.class.isAssignableFrom(" + codec + ".rawClazz)"
                        + " ? " + numeric + "to((Number) " + raw + ", " + codec + ".rawClazz)"
                        + " : " + raw + ")";
            case ONE_OF:
                if (value.oneOfOwner() != null) {
                    return "(" + raw + " == null ? null : (" + value.type()
                            + ") org.sjf4j.binding.OneOfIO.convertRawOneOf("
                            + raw + ", " + BindingHelperEmitter.oneOfInfoSource(context, value)
                            + ", " + readConfig() + "))";
                }
                break; // Class-level OneOf is handled by NodeMapper.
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
        // The captured target type determines the result's generic arguments.
        // Suppress only this checked-by-contract conversion, not the whole helper.
        out.line("@SuppressWarnings(\"unchecked\")");
        out.line(value.type() + " prefixValue = (" + value.type()
                + ") org.sjf4j.node.NodeMapper.convert(" + raw
                + ", new org.sjf4j.TypeReference<" + value.type() + ">() {}.getType(), false, "
                + readConfig() + ");");
        return "prefixValue";
    }

    private void emitPojo(JavaWriter out, BindingValue value) {
        emitPojo(out, value, false, null);
    }

    private void emitPojo(JavaWriter out, BindingValue value, boolean insideObject,
                          String consumedDiscriminator) {
        if (value.creator() != null) {
            emitCreator(out, value, insideObject, consumedDiscriminator);
            return;
        }

        boolean nativeObject = nativeRead != null && !value.properties().isEmpty();
        if (nativeObject) {
            nativeRead.emitObjectStart(out, insideObject);
        } else if (!insideObject) {
            emitObjectStart(out);
        }

        out.line(value.type() + " value = new " + value.type() + "();");
        if (consumedDiscriminator != null) emitOneOfPrefixReplay(out, value);

        if (fastjson2 != null && !value.properties().isEmpty()) {
            fastjson2.emitProperties(out, value, this, false);
        } else if (backend.usesNameMatcher() && !value.properties().isEmpty()) {
            out.line("int nameIndex;");
            if (backend.usesExpectedNameMatch()) {
                out.line("int expectedNameIndex = 0;");
            }

            out.beginBlock("while ((nameIndex = "
                    + (nativeObject && jackson2 != null ? jackson2.nameMatchExpression(matcherFieldName(value))
                    : "parser.nextNameMatch(" + matcherFieldName(value)
                    + (backend.usesExpectedNameMatch() ? ", expectedNameIndex" : "") + ")")
                    + ") != " + NAME_MATCHER + ".OBJECT_END)");

            emitMatchedPojoProperty(out, value, true, consumedDiscriminator);
        } else {
            out.line("String name;");
            out.beginBlock("while ((name = parser.nextName()) != null)");

            emitStringPojoProperty(out, value, consumedDiscriminator);
        }

        if (fastjson2 == null || value.properties().isEmpty()) {
            out.endBlock();
        }
        out.line("return value;");
    }

    /** Compiled creator binding: typed arguments and deferred writable fields. */
    private void emitCreator(JavaWriter out, BindingValue value, boolean insideObject,
                             String consumedDiscriminator) {
        boolean nativeObject = nativeRead != null && !value.properties().isEmpty();
        if (nativeObject) {
            nativeRead.emitObjectStart(out, insideObject);
        } else if (!insideObject) {
            emitObjectStart(out);
        }

        names.prepareCreatorLocals(value);
        int argCount = value.creator().parameterTypes().size();
        String[] argumentNames = new String[argCount];
        int pendingCount = 0;
        for (BindingProperty property : value.properties()) {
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
            // The dispatcher consumed this String property. Initialize its
            // creator argument and duplicate-detection bit directly.
            for (BindingProperty property : value.properties()) {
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
                if (property.value().kind() != BindingValue.Kind.STRING) throw new AssertionError("Compiled discriminator creator argument must be String");
                out.line(names.creatorLocal(property) + " = String.valueOf(discriminator);");
                out.line(argCount <= 64 ? "seen |= (1L << " + index + ");"
                        : "seen[" + index + "] = true;");
            }
            emitOneOfPrefixReplay(out, value);
        }

        int size = value.properties().size();
        if (fastjson2 != null && size != 0) {
            fastjson2.emitProperties(out, value, this, true);
        } else if (backend.usesNameMatcher() && size != 0) {
            out.line("int nameIndex;");
            if (backend.usesExpectedNameMatch()) out.line("int expectedNameIndex = 0;");
            out.beginBlock("while ((nameIndex = "
                    + (nativeObject && jackson2 != null ? jackson2.nameMatchExpression(matcherFieldName(value))
                    : "parser.nextNameMatch(" + matcherFieldName(value)
                    + (backend.usesExpectedNameMatch() ? ", expectedNameIndex" : "") + ")")
                    + ") != " + NAME_MATCHER + ".OBJECT_END)");
            emitMatchedPojoProperty(out, value, true, consumedDiscriminator);
        } else {
            out.line("String name;");
            out.beginBlock("while ((name = parser.nextName()) != null)");
            emitStringPojoProperty(out, value, consumedDiscriminator);
        }
        if (fastjson2 == null || size == 0) out.endBlock();

        StringBuilder creation;
        switch (value.creator().kind()) {
            case CONSTRUCTOR:
                creation = new StringBuilder("new ").append(value.type()).append('(');
                break;
            case STATIC_FACTORY:
                creation = new StringBuilder(value.creator().executable().getEnclosingElement().toString())
                        .append('.').append(value.creator().executable().getSimpleName()).append('(');
                break;
            default:
                throw new AssertionError(value.creator().kind());
        }
        for (int i = 0; i < argCount; i++) {
            if (i != 0) creation.append(", ");
            creation.append(argumentNames[i]);
        }
        creation.append(')');
        if (pendingCount == 0) {
            out.line("return " + creation + ";");
            return;
        }

        out.line(value.type() + " value = " + creation + ";");
        for (BindingProperty property : value.properties()) {
            if (property.pendingIndex() < 0) continue;
            out.beginBlock("if (" + names.pendingFlag(property) + ")");
            out.line(assignment(property.access(), "value", names.creatorLocal(property)));
            out.endBlock();
        }
        out.line("return value;");
    }

    private static String primitiveDefault(BindingValue value) {
        switch (value.kind()) {
            case BOOLEAN: return "false";
            case LONG: return "0L";
            case FLOAT: return "0f";
            case DOUBLE: return "0d";
            default: return "0";
        }
    }

    void emitMatchedPojoProperty(JavaWriter out, BindingValue value, boolean updateExpected) {
        emitMatchedPojoProperty(out, value, updateExpected, null);
    }

    private void emitMatchedPojoProperty(JavaWriter out, BindingValue value,
                                         boolean updateExpected, String consumedDiscriminator) {
        out.beginBlock("switch (nameIndex)");

        int index = 0;
        for (BindingProperty property : value.properties()) {
            int propertyIndex = index++;
            out.line("case " + propertyIndex + ":");
            out.indent();
            if (updateExpected && backend.usesExpectedNameMatch()) {
                out.line("expectedNameIndex = " + (propertyIndex + 1) + ";");
            }
            emitPropertyRead(out, property, "value", "parser");
            out.line("break;");
            out.dedent();
        }

        out.line("default:");
        out.indent();
        emitDuplicateOneOfCheck(out, consumedDiscriminator, "parser.currentName()");
        emitUnknownObjectProperty(out, value, "parser.currentName()");
        out.line("break;");
        out.dedent();

        out.endBlock();
    }

    private void emitStringPojoProperty(JavaWriter out, BindingValue value,
                                        String consumedDiscriminator) {
        out.beginBlock("switch (name)");

        for (BindingProperty property : value.properties()) {
            out.line("case " + JavaWriter.stringLiteral(property.name()) + ":");

            out.indent();

            emitPropertyRead(out, property, "value", "parser");

            out.line("break;");
            out.dedent();

            for (String alias : property.aliases()) {
                out.line("case " + JavaWriter.stringLiteral(alias) + ":");
                out.indent();
                emitPropertyRead(out, property, "value", "parser");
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

    private void emitDuplicateOneOfCheck(JavaWriter out, String discriminator, String name) {
        if (discriminator == null) return;
        out.beginBlock("if (" + JavaWriter.stringLiteral(discriminator) + ".equals(" + name + "))");
        out.line("throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("duplicate oneOf discriminator key '" + discriminator + "'")
                + ");");
        out.endBlock();
    }

    /** Only JOJO unknown members are dynamic; read-only declared names remain ignored. */
    void emitUnknownObjectProperty(JavaWriter out, BindingValue value, String nameExpression) {
        if (value.kind() != BindingValue.Kind.JOJO || !value.readDynamic()) {
            out.line("parser.skipNode();");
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
            out.line("parser.skipNode();");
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

    void prepareHelperNames(BindingValue value) {
        if (fastjson2 != null && value.creator() == null
                && (value.kind() == BindingValue.Kind.POJO || value.kind() == BindingValue.Kind.JOJO)
                && !value.properties().isEmpty()) {
            fastjson2.fallbackMethod(value);
        }
    }

    String matcherFieldName(BindingValue value) {
        return names.field(value, "matcher", BindingNames.fieldType(value.type()) + "_NAME_MATCHER");
    }

    void emitPropertyRead(JavaWriter out, BindingProperty property, String owner, String parser) {
        emitPropertyReadExpression(out, property, owner, readExpression(property.value(), parser));
    }

    /** Reuses the normal POJO assignment semantics for backend-native reads. */
    void emitPropertyReadExpression(JavaWriter out, BindingProperty property,
                                    String owner, String expression) {
        int index = property.creatorIndex();
        if (index < 0) {
            int pending = property.pendingIndex();
            if (pending >= 0) {
                out.line(names.creatorLocal(property) + " = " + expression + ";");
                out.line(names.pendingFlag(property) + " = true;");
            } else {
                out.line(assignment(property.access(), owner, expression));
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

    /** Construct native nodes as the input is consumed; never materialize a raw tree. */
    private void emitExternal(JavaWriter out, BindingValue value) {
        String adapter = value.externalAdapter();
        String type = value.type().toString();
        String classLiteral = context.typeUtils.erasure(value.type()) + ".class";
        BindingValue child = value.elementValue();
        out.beginBlock("switch (parser.peekToken().jsonType())");
        out.line("case NULL:");
        out.indent();
        out.line("parser.nextIfNull();");
        out.line("return null;");
        out.dedent();
        out.line("case STRING: return (" + type + ") " + adapter + ".createValueNode(parser.readString());");
        out.line("case NUMBER: return (" + type + ") " + adapter + ".createValueNode(parser."
                + (exactNumbers ? "readNumberExact()" : "readNumber()") + ");");
        out.line("case BOOLEAN: return (" + type + ") " + adapter + ".createValueNode(parser.readBooleanValue());");
        out.beginBlock("case OBJECT:");
        out.line("parser.readObjectStart();");
        out.line(type + " value = (" + type + ") " + adapter + ".createObjectNode(" + classLiteral + ");");
        out.line("String name;");
        out.beginBlock("while ((name = parser.nextName()) != null)");
        out.line(adapter + ".putInObject(value, name, " + readExpression(child, "parser") + ");");
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.beginBlock("case ARRAY:");
        out.line("parser.readArrayStart();");
        out.line(type + " value = (" + type + ") " + adapter + ".createArrayNode(" + classLiteral + ");");
        if (jackson2 != null || jackson3 != null) {
            // Clear wrapper lookahead on entry, then use the existing native
            // element handoff for typed children (including native POJO readers).
            out.line((jackson2 != null ? "com.fasterxml.jackson.core.JsonParser"
                    : "tools.jackson.core.JsonParser") + " nativeParser = parser.nativeParser();");
            emitArrayLoopStart(out, child);
            out.line(adapter + ".addInArray(value, " + arrayElementReadExpression(child) + ");");
        } else {
            out.beginBlock("while (!parser.nextIfArrayEnd())");
            out.line(adapter + ".addInArray(value, " + readExpression(child, "parser") + ");");
        }
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.line("default: throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("unsupported external input for '" + type + "'") + ");");
        out.endBlock();
    }

    private void emitArray(JavaWriter out, BindingValue value) {
        if (nativeRead != null) nativeRead.emitArrayStart(out);
        else emitArrayStart(out);

        String allocation = value.type().toString().replaceFirst("\\[\\]", "[8]");
        out.line(value.type() + " value = new " + allocation + ";");
        out.line("int size = 0;");

        emitArrayLoopStart(out, value.elementValue());
        out.beginBlock("if (size == value.length)");
        out.line("value = java.util.Arrays.copyOf(value, size << 1);");
        out.endBlock();
        out.line("value[size++] = " + arrayElementReadExpression(value.elementValue()) + ";");
        out.endBlock();

        out.line("return size == value.length ? value : java.util.Arrays.copyOf(value, size);");
    }

    private void emitList(JavaWriter out, BindingValue value) {
        if (nativeRead != null) nativeRead.emitArrayStart(out);
        else emitArrayStart(out);

        out.line(value.type() + " value = new java.util.ArrayList<>();");
        emitArrayLoopStart(out, value.elementValue());
        out.line("value.add(" + arrayElementReadExpression(value.elementValue()) + ");");

        out.endBlock();
        out.line("return value;");
    }

    private void emitSet(JavaWriter out, BindingValue value) {
        if (nativeRead != null) nativeRead.emitArrayStart(out);
        else emitArrayStart(out);

        out.line(value.type() + " value = new java.util.LinkedHashSet<>();");
        emitArrayLoopStart(out, value.elementValue());
        out.line("value.add(" + arrayElementReadExpression(value.elementValue()) + ");");

        out.endBlock();
        out.line("return value;");
    }

    private void emitMap(JavaWriter out, BindingValue value) {
        emitObjectStart(out);

        out.line(value.type() + " value = new java.util.LinkedHashMap<>();");

        out.line("String name;");
        out.beginBlock("while ((name = parser.nextName()) != null)");
        out.line("value.put(name, " + readExpression(value.mapValue(), "parser") + ");");

        out.endBlock();
        out.line("return value;");
    }

    private void emitArrayLoopStart(JavaWriter out, BindingValue element) {
        if (nativeRead != null) {
            nativeRead.emitArrayLoopStart(out, element);
        } else {
            out.beginBlock("while (!parser.nextIfArrayEnd())");
        }
    }

    private String arrayElementReadExpression(BindingValue element) {
        String normalRead = readExpression(element, "parser");
        return nativeRead != null
                ? nativeRead.arrayElementReadExpression(element, normalRead)
                : normalRead;
    }

    private void emitObjectStart(JavaWriter out) {
        out.beginBlock("if (!parser.nextIfObjectStart())");
        out.beginBlock("if (parser.nextIfNull())");
        out.line("return null;");
        out.endBlock();
        out.line("parser.readObjectStart();");
        out.endBlock();
    }

    private void emitArrayStart(JavaWriter out) {
        out.beginBlock("if (!parser.nextIfArrayStart())");
        out.beginBlock("if (parser.nextIfNull())");
        out.line("return null;");
        out.endBlock();
        out.line("parser.readArrayStart();");
        out.endBlock();
    }

    /** Nullable raw readers preserve JSON null and existing ValueInfo decoding. */
    private String codecRawReader(BindingValue value) {
        if (value.codecRawType() == null) return null;
        switch (value.codecRawType().toString()) {
            case "java.lang.String": return "readString";
            case "java.lang.Boolean": return "readBoolean";
            case "java.lang.Integer": return "readInt";
            case "java.lang.Long": return "readLong";
            case "java.lang.Double": return "readDouble";
            case "java.lang.Float": return "readFloat";
            case "java.lang.Short": return "readShort";
            case "java.lang.Byte": return "readByte";
            case "java.math.BigInteger": return "readBigInteger";
            case "java.math.BigDecimal": return "readBigDecimal";
            case "java.lang.Number": return exactNumbers ? "readNumberExact" : "readNumber";
            default: return null;
        }
    }

    private String readExpression(BindingValue value, String parser) {
        if (value.helperRequired()) return names.primaryHelper(value) + "(" + parser + ")";

        switch (value.kind()) {
            case STRING:
                return parser + ".readString()";

            case CHARACTER:
                return value.primitive()
                        ? parser + ".readCharValue()"
                        : parser + ".readChar()";

            case BOOLEAN:
                return value.primitive()
                        ? parser + ".readBooleanValue()"
                        : parser + ".readBoolean()";

            case BYTE:
                return value.primitive()
                        ? parser + ".readByteValue()"
                        : parser + ".readByte()";

            case SHORT:
                return value.primitive()
                        ? parser + ".readShortValue()"
                        : parser + ".readShort()";

            case INT:
                return value.primitive()
                        ? parser + ".readIntValue()"
                        : parser + ".readInt()";

            case LONG:
                return value.primitive()
                        ? parser + ".readLongValue()"
                        : parser + ".readLong()";

            case FLOAT:
                return value.primitive()
                        ? parser + ".readFloatValue()"
                        : parser + ".readFloat()";

            case DOUBLE:
                return value.primitive()
                        ? parser + ".readDoubleValue()"
                        : parser + ".readDouble()";

            case NUMBER:
                return parser + (exactNumbers ? ".readNumberExact()" : ".readNumber()");

            case BIG_INTEGER:
                return parser + ".readBigInteger()";

            case BIG_DECIMAL:
                return parser + ".readBigDecimal()";

            case VALUE_CODEC:
                String rawReader = codecRawReader(value);
                String info = names.field(value, "valueInfo", BindingNames.lowerType(value.type()) + "ValueInfo");
                String runtimeRead = STREAMING_IO + ".readValueCodec(" + parser + ", "
                        + info + ", " + readConfig() + ")";
                String scalarRead;
                if (rawReader == null) {
                    scalarRead = runtimeRead;
                } else {
                    String rawClass = value.codecRawType().toString();
                    scalarRead = "(" + info + ".rawClazz == "
                            + rawClass + ".class ? " + info
                            + ".rawToValue(" + parser + "." + rawReader + "()) : "
                            + runtimeRead + ")";
                }
                // The selected codec owns its streaming path. Preserve the
                // existing typed-raw fast path for ordinary ValueCodecs.
                scalarRead = "(" + info + ".streamParser != null ? "
                        + "(" + parser + ".nextIfNull() ? null : "
                        + info + ".streamParser.read(" + parser + ")) : "
                        + scalarRead + ")";
                boolean autoRead = value.valueFormat() == null && value.valuePattern() == null;
                if (autoRead) {
                    String set = names.field(value, "valueSet", BindingNames.lowerType(value.type()) + "ValueSet");
                    String selected = STREAMING_IO + ".readValueSet(" + parser + ", "
                            + value.type() + ".class, " + value.type() + ".class, "
                            + set + ", " + readConfig() + ")";
                    return "(" + value.type() + ") (" + set + ".multiples ? "
                            + selected + " : " + scalarRead + ")";
                }
                return "(" + value.type() + ") " + scalarRead;

            case ENUM:
                if (fastjson2 != null) return fastjson2.readExpression(value, parser);
                return "(" + value.type() + ") " + STREAMING_IO + ".readEnum(" + parser + ", "
                        + value.type() + ".class, " + readConfig() + ")";

            case ONE_OF:
                if (value.oneOfKey() != null || value.oneOfByJsonType()) return names.primaryHelper(value) + "(" + parser + ")";
                return (context.types.isObject(value.type()) ? "" : "(" + value.type() + ") ")
                        + "org.sjf4j.binding.OneOfIO.readOneOf(" + parser + ", "
                        + names.field(value, "oneOfInfo", BindingNames.fieldType(value.type()) + "_ONE_OF_INFO") + ", " + readConfig() + ")";

            case RAW_MAP:
                return rawReadExpression(value, parser, true);

            case RAW_LIST:
                return rawReadExpression(value, parser, false);

            case RUNTIME:
                if (context.types.isObject(value.type())) return parser + ".readRaw(" + readConfig() + ")";
                return "(" + value.type() + ") " + STREAMING_IO + ".readNode(" + parser + ", "
                        + context.typeUtils.erasure(value.type()) + ".class, " + readConfig() + ")";

            default:
                throw new AssertionError("Unsupported read kind " + value.kind());
        }
    }

    private String readConfig() {
        return exactNumbers ? "org.sjf4j.NodeConfig.EXACT_NUMBERS" : "org.sjf4j.NodeConfig.DEFAULT";
    }

    /**
     * Raw JSON containers have parameterized Map<String, Object>/List<Object>
     * return types. Avoid redundant casts when those types are already
     * assignable, but keep casts for concrete targets such as LinkedHashMap.
     */
    private String rawReadExpression(BindingValue value, String parser, boolean map) {
        String expression = parser + (map ? ".readRawObject(" + readConfig() + ")" : ".readRawArray(" + readConfig() + ")");
        TypeElement container = context.elements.getTypeElement(
                map ? "java.util.Map" : "java.util.List");
        TypeMirror object = context.elements.getTypeElement("java.lang.Object").asType();
        TypeMirror sourceType = map
                ? context.typeUtils.getDeclaredType(container,
                        context.elements.getTypeElement("java.lang.String").asType(), object)
                : context.typeUtils.getDeclaredType(container, object);
        return context.typeUtils.isAssignable(sourceType, value.type())
                ? expression : "(" + value.type() + ") " + expression;
    }

    private String assignment(PropertyAccess access, String owner, String expression) {
        if (access.isMethod()) {
            return owner + '.' + access.memberName() + '(' + expression + ");";
        }

        return owner + '.' + access.memberName() + " = " + expression + ";";
    }

}
