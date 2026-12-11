package org.sjf4j.processor.binding;

import org.sjf4j.JsonType;

import org.sjf4j.processor.access.NodeWriteEmitter;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.creator.CreatorEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Emits direct concrete-parser binding code. */
final class ReadEmitter {

    private static final String STREAMING_IO = "org.sjf4j.binding.StreamingIO";

    private final CompilationContext context;
    private final String parserType;
    private final BindingNames names;
    private final boolean exactNumbers;
    private final ReadOperations nativeOperations;
    private final ReadOperations nativeCharacterOperations;
    private final EnumReadEmitter enums;
    private final ReadOperations operations;

    ReadEmitter(CompilationContext context, BackendSpec backend, BindingNames names,
                boolean exactNumbers) {
        this.context = context;
        this.parserType = backend.parserType();
        this.names = names;
        this.exactNumbers = exactNumbers;
        this.operations = backend.readOperations();
        this.nativeOperations = operations.nativeOperations();
        this.nativeCharacterOperations = nativeOperations != null
                && backend.backend() == org.sjf4j.annotation.binding.Backend.JACKSON3
                ? new JacksonNativeReadOperations(false, true) : null;
        this.enums = operations.nativeEnums() ? new EnumReadEmitter(names, operations) : null;
    }

    void registerEnums(BindingValue value) {
        if (enums != null) enums.register(value);
    }

    void emitEnumFields(GeneratedClass generated) {
        if (enums == null || !enums.hasEnums()) return;
        enums.registerFields(generated);
        enums.registerHelpers(generated);
    }

    void emitMethod(JavaWriter out, BindingCompiler.CompiledMethod compiled) {
        BindingPlan plan = compiled.plan();
        BindingValue value = compiled.value();

        BindingSource.beginOverride(out, plan.method());
        String input = BindingSource.parameterName(plan, 0);
        NameAllocator names = NameAllocator.forMethod(plan.method().declaration());
        String parser = names.newName("parser");

        out.beginBlock("try (" + parserType + " " + parser
                + " = this.binder.createParser(" + input + "))");
        emitReadBody(out, plan, value, parser, names);
        out.endBlock();

        BindingSource.endOverride(out, plan);
    }

    private void emitReadBody(JavaWriter out, BindingPlan plan, BindingValue value,
                              String parser, NameAllocator names) {
        String result = names.newName("result");

        operations.emitDocumentStart(out, parser);

        ReadOperations cursor = nativeCursor(plan);
        String expression;
        if (nativeInput(plan) && (value.helperRequired() || value.kind() == BindingValue.Kind.ONE_OF)
                && supportsNative(value)) {
            expression = nativeHelperName(value, cursor) + "(" + cursor.nativeParser(parser) + ")";
            String guard = nativeCodecGuard(value);
            if (!guard.isEmpty()) {
                // Select the whole cursor before consuming any value. An overridden
                // codec or additional format must keep its normal streaming semantics.
                expression = "(" + guard + " ? " + expression + " : " + readExpression(value, parser) + ")";
            }
        } else if (nativeInput(plan) && supportsNative(value)) {
            // Scalars and raw OBNT roots also own their native cursor. Select
            // before consuming any token so custom codecs retain portable behavior.
            String guard = nativeCodecGuard(value);
            String nativeParser = names.newName("nativeParser");
            if (!guard.isEmpty()) {
                out.line(plan.valueType() + " " + result + ";");
                out.beginBlock("if (" + guard + ")");
            }
            out.line(cursor.nativeParserType() + " " + nativeParser + " = " + cursor.nativeParser(parser) + ";");
            cursor.emitNativeRootValueStart(out, nativeParser);
            expression = readExpression(value, nativeParser, cursor);
            if (!guard.isEmpty()) {
                out.line(result + " = " + expression + ";");
                out.endBlock(" else {");
                out.indent();
                out.line(result + " = " + readExpression(value, parser) + ";");
                out.endBlock();
                operations.emitDocumentEnd(out, parser);
                out.line("return " + result + ";");
                return;
            }
        } else {
            expression = readExpression(value, parser);
        }
        out.line(plan.valueType() + " " + result + " = " + expression + ";");

        operations.emitDocumentEnd(out, parser);
        out.line("return " + result + ";");
    }

    /**
     * Select owned input sources at compilation. Native eligibility is decided
     * by the complete read plan, independent of byte or character input.
     */
    private boolean nativeInput(BindingPlan plan) {
        javax.lang.model.type.TypeMirror input =
                plan.method().type().getParameterTypes().get(0);
        if ("byte[]".equals(input.toString()) || "java.lang.String".equals(input.toString())) return true;
        javax.lang.model.element.TypeElement reader = context.elements.getTypeElement("java.io.Reader");
        if (reader != null && context.typeUtils.isAssignable(input, reader.asType())) return true;
        javax.lang.model.element.TypeElement stream =
                context.elements.getTypeElement("java.io.InputStream");
        return stream != null && context.typeUtils.isAssignable(
                input, stream.asType());
    }

    private ReadOperations nativeCursor(BindingPlan plan) {
        if (nativeCharacterOperations != null) {
            TypeMirror input = plan.method().type().getParameterTypes().get(0);
            TypeElement reader = context.elements.getTypeElement("java.io.Reader");
            if ("java.lang.String".equals(input.toString())
                    || (reader != null && context.typeUtils.isAssignable(input, reader.asType()))) {
                return nativeCharacterOperations;
            }
        }
        return nativeOperations;
    }

    /** Native cursor ownership must be supported by the entire recursive plan. */
    private boolean supportsNative(BindingValue value) {
        if (nativeOperations == null) return false;
        Set<BindingValue> visiting = Collections.newSetFromMap(new IdentityHashMap<BindingValue, Boolean>());
        return supportsNative(value, visiting);
    }

    private boolean supportsNative(BindingValue value, Set<BindingValue> visiting) {
        if (value == null) return false;
        // A recursive reference has already been checked on this traversal path.
        if (!visiting.add(value)) return true;
        try {
            if (value.scalar() != null) return true;
            switch (value.kind()) {
                case OPTIONAL:
                case LIST:
                case ARRAY:
                case SET:
                case EXTERNAL:
                    return supportsNative(value.elementValue(), visiting);
                case MAP:
                    return supportsNative(value.mapValue(), visiting);
                case JSON_OBJECT:
                case JSON_ARRAY:
                case RAW_MAP:
                case RAW_LIST:
                case ENUM:
                    return true;
                case RUNTIME:
                    return context.types.isObject(value.type());
                case VALUE_CODEC:
                    return nativeOperations.nativeCodecConstant(value) != null
                            || codecRawScalar(value) != null || codecRawContainer(value) != null;
                case ONE_OF:
                    if (!value.oneOfByJsonType() && value.oneOfKey() == null) return false;
                    for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
                        if (!supportsNative(subtype.compiled, visiting)) return false;
                    }
                    return true;
                case JOJO:
                    // Declared JOJO properties use the ordinary POJO plan.
                case POJO:
                    if (value.creator() == null) return false;
                    for (BindingProperty property : value.properties()) {
                        if (!supportsNative(property.value(), visiting)) return false;
                    }
                    return true;
                default:
                    return false;
            }
        } finally {
            visiting.remove(value);
        }
    }

    /** Select native reads before consuming input; streaming and alternate shapes retain fallback. */
    private String nativeCodecGuard(BindingValue value) {
        java.util.LinkedHashSet<String> conditions = new java.util.LinkedHashSet<>();
        collectNativeCodecGuards(value, Collections.newSetFromMap(
                new IdentityHashMap<BindingValue, Boolean>()), conditions);
        return String.join(" && ", conditions);
    }

    private void collectNativeCodecGuards(BindingValue value, Set<BindingValue> seen, Set<String> conditions) {
        if (value == null || !seen.add(value)) return;
        if (value.kind() == BindingValue.Kind.VALUE_CODEC) {
            String constant = nativeOperations.nativeCodecConstant(value);
            String info = "this." + names.field(value, "valueInfo",
                    BindingNames.lowerType(value.type()) + "ValueInfo");
            if (value.valueFormat() == null && value.valuePattern() == null) {
                String set = "this." + names.field(value, "valueSet",
                        BindingNames.lowerType(value.type()) + "ValueSet");
                conditions.add("!" + set + ".multiples");
            }
            if (constant != null) {
                conditions.add(info + ".codec == (Object) org.sjf4j.value.ValueCodec." + constant);
            } else {
                conditions.add(info + ".streamParser == null");
                conditions.add(info + ".rawClazz == " + context.typeUtils.erasure(value.codecRawType()) + ".class");
            }
            conditions.add("(" + info + ".runtimeClazz == null || " + info + ".runtimeClazz == " + info + ".valueClazz)");
        }
        for (BindingProperty property : value.properties()) {
            collectNativeCodecGuards(property.value(), seen, conditions);
        }
        collectNativeCodecGuards(value.elementValue(), seen, conditions);
        collectNativeCodecGuards(value.mapValue(), seen, conditions);
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            collectNativeCodecGuards(subtype.compiled, seen, conditions);
        }
    }

    private String nativeHelperName(BindingValue value, ReadOperations cursor) {
        if (cursor == nativeCharacterOperations) {
            return names.helper(value, "nativeCharacterRead", "read" + NameHints.type(value.type()) + "NativeChars");
        }
        return names.helper(value, "nativeRead", "read" + NameHints.type(value.type()) + "Native");
    }

    private String nativeMatcherFieldName(BindingValue value) {
        if (!nativeOperations.hasSeparateNativeMatcher()) return matcherFieldName(value);
        return names.field(value, "nativeMatcher", BindingNames.fieldType(value.type()) + "_NATIVE_NAME_MATCHER");
    }

    void registerNameMatcherFields(GeneratedClass generated, BindingValue value) {
        if (!operations.usesNameMatcher() ||
                (value.kind() != BindingValue.Kind.POJO && value.kind() != BindingValue.Kind.JOJO) ||
                value.properties().isEmpty()) {
            return;
        }

        List<String> propertyNames = new ArrayList<>();
        List<String[]> aliases = new ArrayList<>();
        for (BindingProperty property : value.properties()) {
            propertyNames.add(property.name());
            aliases.add(property.aliases());
        }
        String matcher = matcherFieldName(value);
        generated.addHelper(matcher, out -> operations.emitMatcherField(out, matcher,
                operations.matcherType(), propertyNames, aliases));
        if (supportsNative(value) && nativeOperations.hasSeparateNativeMatcher()) {
            String nativeMatcher = nativeMatcherFieldName(value);
            // A compatible child may be reachable only through a portable parent.
            // Retain the native matcher only when a retained helper references it.
            generated.addHelper(nativeMatcher, out -> nativeOperations.emitNativeMatcherField(
                    out, nativeMatcher, matcher));
        }
    }

    void registerDiscriminatorMatcher(GeneratedClass generated, BindingValue value) {
        if (!operations.usesNameMatcher()) return;
        String field = discriminatorMatcher(value);
        generated.addHelper(field, out -> operations.emitDiscriminatorMatcher(out, field, value.oneOfKey()));
    }

    private String discriminatorMatcher(BindingValue value) {
        return names.field(value, "discriminator", BindingNames.fieldType(value.type()) + "_DISCRIMINATOR_MATCHER");
    }

    boolean packedNames() {
        return operations.packedNames();
    }

    String packedNameGuardField() {
        return names.sharedField(operations.packedNameGuardHint());
    }

    void emitPackedNameGuard(JavaWriter out, String field) {
        operations.emitPackedNameGuard(out, field);
    }

    private void emitHelper(JavaWriter out, BindingValue value, ReadOperations cursor) {
        if (cursor.nativeOnly()) out.blank();
        String helper = cursor.nativeOnly() ? nativeHelperName(value, cursor) : names.primaryHelper(value);
        String helperParserType = cursor.nativeOnly() ? cursor.nativeParserType() : parserType;
        out.beginBlock("private " + value.type() + " " + helper
                + "(" + helperParserType + " parser) throws java.io.IOException");

        switch (value.kind()) {
            case OPTIONAL:
                emitOptional(out, value, cursor);
                break;
            case EXTERNAL:
                emitExternal(out, value, cursor);
                break;
            case POJO:
            case JOJO:
                emitPojo(out, value, false, null, cursor);
                break;
            case JSON_OBJECT:
            case JSON_ARRAY:
                emitJsonContainer(out, value, cursor);
                break;

            case ARRAY:
                emitArray(out, value, cursor);
                break;

            case LIST:
                emitCollection(out, value, CompiledNodeKind.ARRAY_LIST, cursor);
                break;

            case SET:
                emitCollection(out, value, CompiledNodeKind.ARRAY_SET, cursor);
                break;

            case MAP:
                emitMap(out, value, cursor);
                break;

            default:
                throw new AssertionError("No read helper for " + value.kind());
        }

        out.endBlock();
    }

    /** Adopt the owned native raw container just as StreamingIO does for a wrapper. */
    private void emitJsonContainer(JavaWriter out, BindingValue value, ReadOperations cursor) {
        boolean object = value.kind() == BindingValue.Kind.JSON_OBJECT;
        if (!cursor.nativeOnly()) {
            out.line("return " + STREAMING_IO + (object ? ".readJsonObject" : ".readJsonArray")
                    + "(parser, " + readConfig() + ");");
            return;
        }
        cursor.emitNullCheck(out, "return null;");
        String rawType = object ? "java.util.LinkedHashMap<String, Object>" : "java.util.ArrayList<Object>";
        BindingValue.Kind rawKind = object ? BindingValue.Kind.RAW_MAP : BindingValue.Kind.RAW_LIST;
        out.line(rawType + " raw = (" + rawType + ") " + cursor.nativeRawRead("parser", rawKind, exactNumbers) + ";");
        out.line(value.type() + " value = new " + value.type() + "();");
        out.line("org.sjf4j.InternalAccess." + (object ? "dynamicMembers" : "dynamicElements") + "(value, raw);");
        out.line("return value;");
    }

    void registerHelpers(GeneratedClass generated, BindingValue value) {
        generated.addHelper(names.primaryHelper(value), out -> emitHelper(out, value, operations));
        if (supportsNative(value)) {
            generated.addHelper(nativeHelperName(value, nativeOperations), out -> emitHelper(out, value, nativeOperations));
            if (nativeCharacterOperations != null) {
                generated.addHelper(nativeHelperName(value, nativeCharacterOperations),
                        out -> emitHelper(out, value, nativeCharacterOperations));
            }
            if (hasPackedFallback(value)) {
                generated.addHelper(nativeFallbackMethod(value), out -> emitNativePackedFallback(out, value));
            }
        }
        if (hasPackedFallback(value)) {
            generated.addHelper(fallbackMethod(value), out -> emitPackedFallback(out, value));
        }
    }

    void registerOneOfHelpers(GeneratedClass generated, BindingValue value) {
        registerOneOfHelpers(generated, value, operations);
        if (supportsNative(value)) {
            registerOneOfHelpers(generated, value, nativeOperations);
            if (nativeCharacterOperations != null) {
                registerOneOfHelpers(generated, value, nativeCharacterOperations);
            }
        }
    }

    private void registerOneOfHelpers(GeneratedClass generated, BindingValue value, ReadOperations cursor) {
        String helper = cursor.nativeOnly() ? nativeHelperName(value, cursor) : names.primaryHelper(value);
        if (value.oneOfByJsonType()) {
            generated.addHelper(helper, out -> emitOneOfJsonTypeRead(out, value, cursor));
        } else {
            generated.addHelper(helper, out -> emitOneOfReadHelper(out, value, cursor));
            for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
                int index = i;
                generated.addHelper(oneOfContentName(value, index, cursor),
                        out -> emitOneOfSubtypeContent(out, value, value.oneOfSubtypes().get(index).compiled,
                                index, cursor));
            }
        }
    }

    private String oneOfContentName(BindingValue value, int index, ReadOperations cursor) {
        String suffix = !cursor.nativeOnly() ? "" : cursor == nativeCharacterOperations ? "NativeChars" : "Native";
        return names.helper(value, "subtypeContent:" + index + suffix,
                "read" + BindingNames.simpleType(value.oneOfSubtypes().get(index).type) + "Content" + suffix);
    }

    /** Dispatch on the next JSON token, then reuse the normal compiled reader. */
    private void emitOneOfJsonTypeRead(JavaWriter out, BindingValue value, ReadOperations cursor) {
        out.beginBlock("private " + value.type() + " "
                + (cursor.nativeOnly() ? nativeHelperName(value, cursor) : names.primaryHelper(value))
                + "(" + (cursor.nativeOnly() ? cursor.nativeParserType() : parserType)
                + " parser) throws java.io.IOException");
        cursor.emitPeekType(out);
        out.beginBlock("switch (jsonType)");
        out.line("case NULL:");
        out.indent();
        if (cursor.nativeOnly()) cursor.emitSkip(out, "parser");
        else out.line(operations.readIfNull("parser") + ";");
        out.line("return null;");
        out.dedent();
        for (BindingValue.OneOfSubtype subtype : value.oneOfSubtypes()) {
            BindingValue child = subtype.compiled;
            out.line("case " + subtype.jsonType.name() + ":");
            out.indent();
            out.line("return " + readExpression(child, "parser", cursor) + ";");
            out.dedent();
        }
        out.line("default:");
        out.indent();
        if (value.oneOfFallbackNull()) {
            cursor.emitSkip(out, "parser");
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
    private void emitOneOfReadHelper(JavaWriter out, BindingValue value, ReadOperations cursor) {
        out.beginBlock("private " + value.type() + " "
                + (cursor.nativeOnly() ? nativeHelperName(value, cursor) : names.primaryHelper(value))
                + "(" + (cursor.nativeOnly() ? cursor.nativeParserType() : parserType)
                + " parser) throws java.io.IOException");
        if (value.oneOfFallbackNull()) {
            cursor.emitPeekType(out);
            out.beginBlock("if (jsonType != org.sjf4j.JsonType.OBJECT)");
            cursor.emitSkip(out, "parser");
            out.line("return null;");
            out.endBlock();
        }
        if (cursor.nativeOnly()) cursor.emitObjectStart(out, false, "return null;");
        else cursor.emitLogicalObjectStart(out, "return null;");

        // The usual discriminator-first layout allocates nothing for buffering.
        // Earlier names retain their actual JSON order for duplicate detection.
        out.line("String[] prefixNames = null;");
        out.line("Object[] prefixValues = null;");
        out.line("int prefixSize = 0;");
        cursor.emitDiscriminatorLoopStart(out, cursor.usesNameMatcher() ? discriminatorMatcher(value) : null,
                value.oneOfKey(), cursor.nativeOnly() && cursor.packedNames() ? packedNameGuardField() : null);
        out.beginBlock("if (nameIndex == 0)");
        String raw = cursor.nativeOnly() ? cursor.nativeRawRead("parser", BindingValue.Kind.RUNTIME, exactNumbers)
                : cursor.readRaw("parser", readConfig());
        out.line("Object discriminator = " + raw + ";");
        out.beginBlock("if (discriminator != null)");
        out.beginBlock("switch (String.valueOf(discriminator))");
        for (int i = 0; i < value.oneOfSubtypes().size(); i++) {
            BindingValue.OneOfSubtype subtype = value.oneOfSubtypes().get(i);
            for (String when : subtype.when) {
                out.line("case " + JavaWriter.stringLiteral(when) + ":");
            }
            out.indent();
            out.line("return " + oneOfContentName(value, i, cursor)
                    + "(parser, prefixNames, prefixValues, prefixSize, discriminator);");
            out.dedent();
        }
        out.endBlock(); // switch
        out.endBlock(); // if non-null
        if (value.oneOfFallbackNull()) {
            if (cursor.nativeOnly()) cursor.emitNativeMapLoopStart(out, "ignoredName");
            else out.beginBlock("while (" + operations.nextName("parser") + " != null)");
            cursor.emitSkip(out, "parser");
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
        out.line("prefixNames[prefixSize] = "
                + (cursor.usesNameMatcher() ? cursor.currentName("parser") : "name") + ";");
        out.line("prefixValues[prefixSize++] = " + raw + ";");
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
    private void emitOneOfSubtypeContent(JavaWriter out, BindingValue owner,
                                        BindingValue subtype, int index, ReadOperations cursor) {
        out.beginBlock("private " + subtype.type() + " " + oneOfContentName(owner, index, cursor)
                + "(" + (cursor.nativeOnly() ? cursor.nativeParserType() : parserType)
                + " parser, String[] prefixNames, Object[] prefixValues, int prefixSize,"
                + " Object discriminator) throws java.io.IOException");
        emitPojo(out, subtype, true, owner.oneOfKey(), cursor);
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

    private void emitPojo(JavaWriter out, BindingValue value, boolean insideObject,
                          String consumedDiscriminator, ReadOperations cursor) {
        if (!value.noArgsCreator()) {
            emitCreator(out, value, insideObject, consumedDiscriminator, cursor);
            return;
        }

        boolean nativeObject = cursor.nativeOnly()
                || (cursor.nativeContainers() && !value.properties().isEmpty());
        if (nativeObject) {
            cursor.emitObjectStart(out, insideObject, "return null;");
        } else if (!insideObject) {
            emitObjectStart(out);
        }

        out.line(value.type() + " value = " + CreatorEmitter.expression(value.creator(),
                java.util.Collections.emptyList(), false) + ";");
        if (consumedDiscriminator != null) emitOneOfPrefixReplay(out, value);

        emitObjectProperties(out, value, cursor, consumedDiscriminator, false);
        out.line("return value;");
    }

    /** Compiled creator binding: typed arguments and deferred writable fields. */
    private void emitCreator(JavaWriter out, BindingValue value, boolean insideObject,
                             String consumedDiscriminator, ReadOperations cursor) {
        boolean nativeObject = cursor.nativeOnly()
                || (cursor.nativeContainers() && !value.properties().isEmpty());
        if (nativeObject) {
            cursor.emitObjectStart(out, insideObject, "return null;");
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

        emitObjectProperties(out, value, cursor, consumedDiscriminator, true);

        String creation = CreatorEmitter.expression(value.creator(), java.util.Arrays.asList(argumentNames), false);
        if (pendingCount == 0) {
            out.line("return " + creation + ";");
            return;
        }

        out.line(value.type() + " value = " + creation + ";");
        for (BindingProperty property : value.properties()) {
            if (property.pendingIndex() < 0) continue;
            out.beginBlock("if (" + names.pendingFlag(property) + ")");
            out.line(NodeWriteEmitter.property(property.access(), "value", names.creatorLocal(property)) + ";");
            out.endBlock();
        }
        out.line("return value;");
    }

    /** Shared object member traversal for POJO, JOJO, and creator plans. */
    private void emitObjectProperties(JavaWriter out, BindingValue value, ReadOperations cursor,
                                      String consumedDiscriminator, boolean creator) {
        if (cursor.nativeOnly() && value.properties().isEmpty()) {
            cursor.emitNativeMapLoopStart(out);
            emitDuplicateOneOfCheck(out, consumedDiscriminator, "name");
            emitUnknownObjectProperty(out, value, "name", cursor);
            out.endBlock();
            return;
        }
        if (cursor.packedNames() && !value.properties().isEmpty()) {
            if (cursor.nativeOnly()) {
                emitNativePackedProperties(out, value, cursor, consumedDiscriminator, creator);
            } else {
                emitPackedProperties(out, value, consumedDiscriminator, creator);
            }
        } else if (cursor.usesNameMatcher() && !value.properties().isEmpty()) {
            cursor.emitMatchedNameLoopStart(out, matcherFieldName(value),
                    cursor.nativeOnly() ? nativeMatcherFieldName(value) : null,
                    () -> {
                        emitDuplicateOneOfCheck(out, consumedDiscriminator, cursor.currentName("parser"));
                        emitUnknownObjectProperty(out, value, cursor.currentName("parser"), cursor);
                    });
            emitMatchedPojoProperty(out, value, cursor, true, consumedDiscriminator);
        } else {
            if (cursor.nativeOnly()) cursor.emitNativeMapLoopStart(out);
            else cursor.emitNameLoopStart(out);
            emitStringPojoProperty(out, value, consumedDiscriminator, cursor);
        }
        out.endBlock();
    }

    /** Native packed dispatch shares the ordinary assignment and recursive read plan. */
    private void emitNativePackedProperties(JavaWriter out, BindingValue value, ReadOperations cursor,
                                            String consumedDiscriminator, boolean creator) {
        cursor.emitPackedObjectLoopStart(out);
        List<String> propertyNames = new ArrayList<>();
        for (BindingProperty property : value.properties()) propertyNames.add(property.name());
        cursor.emitPackedNameDispatch(out, propertyNames, packedNameGuardField(), index -> {
            BindingProperty property = value.properties().get(index);
            emitPropertyReadExpression(out, property, "value",
                    readExpression(property.value(), "parser", cursor));
        });
        if (creator || consumedDiscriminator != null) {
            cursor.emitPackedFallbackMatch(out, matcherFieldName(value));
            out.beginBlock("if (nameIndex < 0)");
            emitDuplicateOneOfCheck(out, consumedDiscriminator, cursor.currentName("parser"));
            emitUnknownObjectProperty(out, value, cursor.currentName("parser"), cursor);
            out.line("continue;");
            out.endBlock();
            emitMatchedPojoProperty(out, value, cursor, false, null);
        } else {
            out.line(nativeFallbackMethod(value) + "(parser, value);");
        }
    }

    /** Keep the cold hash/alias path out of the packed-name hot loop. */
    private void emitNativePackedFallback(JavaWriter out, BindingValue value) {
        ReadOperations cursor = nativeOperations;
        out.beginBlock("private void " + nativeFallbackMethod(value)
                + "(" + cursor.nativeParserType() + " parser, "
                + value.type() + " value) throws java.io.IOException");
        cursor.emitPackedFallbackMatch(out, matcherFieldName(value));
        out.beginBlock("if (nameIndex < 0)");
        emitUnknownObjectProperty(out, value, cursor.currentName("parser"), cursor);
        out.line("return;");
        out.endBlock();
        emitMatchedPojoProperty(out, value, cursor, false, null);
        out.endBlock();
    }

    private String nativeFallbackMethod(BindingValue value) {
        return names.helper(value, "nativeFallback", "read" + BindingNames.simpleType(value.type()) + "NativeFallback");
    }

    /** Packed matches use the same assignments as the portable fallback. */
    private void emitPackedProperties(JavaWriter out, BindingValue value,
                                      String consumedDiscriminator, boolean creator) {
        operations.emitPackedObjectLoopStart(out);
        List<String> propertyNames = new ArrayList<>();
        for (BindingProperty property : value.properties()) propertyNames.add(property.name());
        operations.emitPackedNameDispatch(out, propertyNames, packedNameGuardField(), index -> {
            BindingProperty property = value.properties().get(index);
            String nativeRead = operations.nativeScalarRead(property.value().scalar(), property.value().primitive());
            if (nativeRead != null) {
                emitPropertyReadExpression(out, property, "value", nativeRead);
            } else {
                emitPropertyRead(out, property, "value", "parser");
            }
        });
        if (creator || consumedDiscriminator != null) {
            out.line("int nameIndex = " + operations.logicalNameMatch(matcherFieldName(value), null) + ";");
            emitMatchedPojoProperty(out, value, operations, false, consumedDiscriminator);
        } else {
            out.line(fallbackMethod(value) + "(parser, value);");
        }
    }

    private void emitPackedFallback(JavaWriter out, BindingValue value) {
        out.beginBlock("private void " + fallbackMethod(value)
                + "(" + parserType + " parser, "
                + value.type() + " value) throws java.io.IOException");
        out.line("int nameIndex = " + operations.logicalNameMatch(matcherFieldName(value), null) + ";");
        emitMatchedPojoProperty(out, value, operations, false, null);
        out.endBlock();
    }

    private boolean hasPackedFallback(BindingValue value) {
        return operations.packedNames() && value.noArgsCreator()
                && (value.kind() == BindingValue.Kind.POJO || value.kind() == BindingValue.Kind.JOJO)
                && !value.properties().isEmpty();
    }

    private String fallbackMethod(BindingValue value) {
        return names.helper(value, "fallback", "read" + BindingNames.simpleType(value.type()) + "Fallback");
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

    private void emitMatchedPojoProperty(JavaWriter out, BindingValue value, ReadOperations cursor,
                                         boolean updateExpected, String consumedDiscriminator) {
        out.beginBlock("switch (nameIndex)");

        int index = 0;
        for (BindingProperty property : value.properties()) {
            int propertyIndex = index++;
            out.line("case " + propertyIndex + ":");
            out.indent();
            if (updateExpected && cursor.usesExpectedNameMatch()) {
                out.line("expectedNameIndex = " + (propertyIndex + 1) + ";");
            }
            emitPropertyReadExpression(out, property, "value", readExpression(property.value(), "parser", cursor));
            out.line("break;");
            out.dedent();
        }

        out.line("default:");
        out.indent();
        if (cursor.nativeOnly()) {
            cursor.emitUnexpectedName(out);
        } else {
            emitDuplicateOneOfCheck(out, consumedDiscriminator, cursor.currentName("parser"));
            emitUnknownObjectProperty(out, value, cursor.currentName("parser"), cursor);
            out.line("break;");
        }
        out.dedent();

        out.endBlock();
    }

    private void emitStringPojoProperty(JavaWriter out, BindingValue value,
                                        String consumedDiscriminator, ReadOperations cursor) {
        out.beginBlock("switch (name)");

        for (BindingProperty property : value.properties()) {
            out.line("case " + JavaWriter.stringLiteral(property.name()) + ":");

            out.indent();

            emitPropertyReadExpression(out, property, "value", readExpression(property.value(), "parser", cursor));

            out.line("break;");
            out.dedent();

            for (String alias : property.aliases()) {
                out.line("case " + JavaWriter.stringLiteral(alias) + ":");
                out.indent();
                emitPropertyReadExpression(out, property, "value", readExpression(property.value(), "parser", cursor));
                out.line("break;");
                out.dedent();
            }
        }

        out.line("default:");
        out.indent();
        emitDuplicateOneOfCheck(out, consumedDiscriminator, "name");
        emitUnknownObjectProperty(out, value, "name", cursor);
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
    private void emitUnknownObjectProperty(JavaWriter out, BindingValue value, String nameExpression,
                                           ReadOperations cursor) {
        if (value.kind() != BindingValue.Kind.JOJO || !value.readDynamic()) {
            cursor.emitSkip(out, "parser");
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
            cursor.emitSkip(out, "parser");
            out.endBlock(" else {");
            out.indent();
        }
        out.line("java.util.LinkedHashMap<String, Object> dynamic = org.sjf4j.InternalAccess.dynamicMembers(value);");
        out.beginBlock("if (dynamic == null)");
        out.line("dynamic = new java.util.LinkedHashMap<>();");
        out.line("org.sjf4j.InternalAccess.dynamicMembers(value, dynamic);");
        out.endBlock();
        String raw = cursor.nativeOnly() ? cursor.nativeRawRead("parser", BindingValue.Kind.RUNTIME, exactNumbers)
                : cursor.readRaw("parser", readConfig());
        out.line("dynamic.put(unknownName, " + raw + ");");
        if (!value.ignoredNames().isEmpty()) out.endBlock();
    }

    void prepareHelperNames(BindingValue value) {
        if (hasPackedFallback(value)) {
            fallbackMethod(value);
            if (supportsNative(value)) nativeFallbackMethod(value);
        }
    }

    String matcherFieldName(BindingValue value) {
        return names.field(value, "matcher", BindingNames.fieldType(value.type()) + "_NAME_MATCHER");
    }

    private void emitPropertyRead(JavaWriter out, BindingProperty property, String owner, String parser) {
        emitPropertyReadExpression(out, property, owner, readExpression(property.value(), parser));
    }

    /** Reuses the normal POJO assignment semantics for backend-native reads. */
    private void emitPropertyReadExpression(JavaWriter out, BindingProperty property,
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

    /** JSON null always represents an empty outer wrapper, including nested Optionals. */
    private void emitOptional(JavaWriter out, BindingValue value, ReadOperations cursor) {
        CompiledNodeKind kind = value.optionalKind();
        BindingValue child = value.elementValue();
        cursor.emitNullCheck(out, "return " + OptionalEmitter.empty(kind) + ";");
        String expression = readExpression(child, "parser", cursor);
        out.line("return " + OptionalEmitter.wrap(kind, expression, kind != CompiledNodeKind.OPTIONAL) + ";");
    }

    /** Construct native nodes as the input is consumed; never materialize a raw tree. */
    private void emitExternal(JavaWriter out, BindingValue value, ReadOperations cursor) {
        String adapter = value.externalAdapter();
        String type = value.type().toString();
        String cast = context.typeUtils.isSameType(value.type(), context.metadata.externalNode(value.type()).nodeType)
                ? "" : "(" + type + ") ";
        String classLiteral = context.typeUtils.erasure(value.type()) + ".class";
        BindingValue child = value.elementValue();
        if (cursor.nativeOnly()) {
            cursor.emitPeekType(out);
            out.beginBlock("switch (jsonType)");
        } else {
            out.beginBlock("switch (" + cursor.peek("parser") + ")");
        }
        out.beginBlock("case NULL:");
        if (cursor.nativeOnly()) {
            cursor.emitNullCheck(out, "return null;");
            out.line("throw new java.io.IOException(\"Expected null\");");
        } else {
            out.line(cursor.readIfNull("parser") + ";");
            out.line("return null;");
        }
        out.endBlock();
        out.line("case STRING: return " + cast + adapter + ".createValueNode("
                + cursor.scalarRead("parser", Scalar.STRING, false, exactNumbers) + ");");
        out.line("case NUMBER: return " + cast + adapter + ".createValueNode("
                + cursor.scalarRead("parser", Scalar.NUMBER, false, exactNumbers) + ");");
        out.line("case BOOLEAN: return " + cast + adapter + ".createValueNode("
                + cursor.scalarRead("parser", Scalar.BOOLEAN, true, exactNumbers) + ");");
        out.beginBlock("case OBJECT:");
        if (cursor.nativeOnly()) cursor.emitObjectStart(out, false, "return null;");
        else cursor.emitKnownContainerStart(out, JsonType.OBJECT);
        out.line(type + " value = " + cast + adapter + ".createObjectNode(" + classLiteral + ");");
        if (cursor.nativeOnly()) cursor.emitNativeMapLoopStart(out);
        else cursor.emitNameLoopStart(out);
        out.line(adapter + ".putInObject(value, name, " + readExpression(child, "parser", cursor) + ");");
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.beginBlock("case ARRAY:");
        if (cursor.nativeOnly()) cursor.emitArrayStart(out, false, "return null;");
        else cursor.emitKnownContainerStart(out, JsonType.ARRAY);
        out.line(type + " value = " + cast + adapter + ".createArrayNode(" + classLiteral + ");");
        if (!cursor.nativeOnly() && cursor.nativeContainers()) cursor.emitArrayStart(out, true, "return null;");
        cursor.emitArrayLoopStart(out, child);
        out.line(adapter + ".addInArray(value, " + cursor.arrayElementReadExpression(child.scalar(), child.primitive(),
                readExpression(child, "parser", cursor)) + ");");
        out.endBlock();
        out.line("return value;");
        out.endBlock();
        out.line("default: throw new org.sjf4j.exception.BindingException("
                + JavaWriter.stringLiteral("unsupported external input for '" + type + "'") + ");");
        out.endBlock();
    }

    private void emitArray(JavaWriter out, BindingValue value, ReadOperations cursor) {
        cursor.emitArrayStart(out, false, "return null;");

        String erased = context.typeUtils.erasure(value.type()).toString();
        String allocation = erased.replaceFirst("\\[\\]", "[8]");
        boolean cast = !erased.equals(value.type().toString());
        if (cast) out.line("@SuppressWarnings(\"unchecked\")");
        out.line(value.type() + " value = " + (cast ? "(" + value.type() + ") " : "") + "new " + allocation + ";");
        out.line("int size = 0;");

        cursor.emitArrayLoopStart(out, value.elementValue());
        out.beginBlock("if (size == value.length)");
        out.line("value = java.util.Arrays.copyOf(value, size << 1);");
        out.endBlock();
        BindingValue element = value.elementValue();
        out.line("value[size++] = " + cursor.arrayElementReadExpression(element.scalar(), element.primitive(),
                readExpression(element, "parser", cursor)) + ";");
        out.endBlock();

        out.line("return size == value.length ? value : java.util.Arrays.copyOf(value, size);");
    }

    /** Shared list/set allocation and traversal for wrapper and native cursors. */
    private void emitCollection(JavaWriter out, BindingValue value, CompiledNodeKind kind, ReadOperations cursor) {
        cursor.emitArrayStart(out, false, "return null;");

        out.line(value.type() + " value = " + CreatorEmitter.defaultContainer(kind, "") + ";");
        BindingValue element = value.elementValue();
        cursor.emitArrayLoopStart(out, element);
        String expression = cursor.arrayElementReadExpression(element.scalar(), element.primitive(),
                readExpression(element, "parser", cursor));
        out.line("value.add(" + expression + ");");

        out.endBlock();
        out.line("return value;");
    }

    private void emitMap(JavaWriter out, BindingValue value, ReadOperations cursor) {
        if (cursor.nativeOnly()) cursor.emitObjectStart(out, false, "return null;");
        else emitObjectStart(out);

        out.line(value.type() + " value = " + CreatorEmitter.defaultContainer(CompiledNodeKind.OBJECT_MAP, "") + ";");

        if (cursor.nativeOnly()) cursor.emitNativeMapLoopStart(out);
        else operations.emitNameLoopStart(out);
        out.line("value.put(name, " + readExpression(value.mapValue(), "parser", cursor) + ");");

        out.endBlock();
        out.line("return value;");
    }

    private void emitObjectStart(JavaWriter out) {
        operations.emitLogicalObjectStart(out, "return null;");
    }

    /** Nullable raw readers preserve JSON null and existing ValueInfo decoding. */
    private Scalar codecRawScalar(BindingValue value) {
        if (value.codecRawType() == null) return null;
        switch (value.codecRawType().toString()) {
            case "java.lang.String": return Scalar.STRING;
            case "java.lang.Boolean": return Scalar.BOOLEAN;
            case "java.lang.Integer": return Scalar.INT;
            case "java.lang.Long": return Scalar.LONG;
            case "java.lang.Double": return Scalar.DOUBLE;
            case "java.lang.Float": return Scalar.FLOAT;
            case "java.lang.Short": return Scalar.SHORT;
            case "java.lang.Byte": return Scalar.BYTE;
            case "java.math.BigInteger": return Scalar.BIG_INTEGER;
            case "java.math.BigDecimal": return Scalar.BIG_DECIMAL;
            case "java.lang.Number": return Scalar.NUMBER;
            default: return null;
        }
    }

    private BindingValue.Kind codecRawContainer(BindingValue value) {
        if (value.codecRawType() == null) return null;
        switch (context.typeUtils.erasure(value.codecRawType()).toString()) {
            case "java.util.Map": return BindingValue.Kind.RAW_MAP;
            case "java.util.List": return BindingValue.Kind.RAW_LIST;
            default: return null;
        }
    }

    private String readExpression(BindingValue value, String parser) {
        return readExpression(value, parser, operations);
    }

    private String readExpression(BindingValue value, String parser, ReadOperations cursor) {
        if (value.helperRequired() || (cursor.nativeOnly() && value.kind() == BindingValue.Kind.ONE_OF)) {
            String helper = cursor.nativeOnly() ? nativeHelperName(value, cursor) : names.primaryHelper(value);
            return helper + "(" + parser + ")";
        }

        Scalar scalar = value.scalar();
        if (scalar != null) return cursor.scalarRead(parser, scalar, value.primitive(), exactNumbers);
        if (cursor.nativeOnly()) {
            if (value.kind() == BindingValue.Kind.ENUM && cursor.nativeEnums()) {
                String expression = cursor.nativeEnumRead(value, parser);
                return expression == null ? enums.readExpression(value, parser) : expression;
            }
            switch (value.kind()) {
                case VALUE_CODEC:
                    if (cursor.nativeCodecConstant(value) != null) return cursor.nativeCodecRead(value, parser);
                    Scalar rawScalar = codecRawScalar(value);
                    String raw = rawScalar != null
                            ? cursor.scalarRead(parser, rawScalar, false, exactNumbers)
                            : cursor.nativeRawRead(parser, codecRawContainer(value), exactNumbers);
                    String info = names.field(value, "valueInfo", BindingNames.lowerType(value.type()) + "ValueInfo");
                    return "(" + value.type() + ") " + info + ".rawToValue(" + raw + ")";
                case RAW_MAP: return rawReadExpression(value, parser, true, cursor);
                case RAW_LIST: return rawReadExpression(value, parser, false, cursor);
                case RUNTIME: return cursor.nativeRawRead(parser, value.kind(), exactNumbers);
                default: throw new AssertionError("Unsupported native read kind " + value.kind());
            }
        }

        switch (value.kind()) {
            case VALUE_CODEC:
                Scalar rawScalar = codecRawScalar(value);
                String info = names.field(value, "valueInfo", BindingNames.lowerType(value.type()) + "ValueInfo");
                String runtimeRead = STREAMING_IO + ".readValueCodec(" + parser + ", "
                        + info + ", " + readConfig() + ")";
                String scalarRead;
                if (rawScalar == null) {
                    scalarRead = runtimeRead;
                } else {
                    String rawClass = value.codecRawType().toString();
                    scalarRead = "(" + info + ".rawClazz == "
                            + rawClass + ".class ? " + info
                            + ".rawToValue(" + operations.scalarRead(parser, rawScalar, false, exactNumbers) + ") : "
                            + runtimeRead + ")";
                }
                // The selected codec owns its streaming path. Preserve the
                // existing typed-raw fast path for ordinary ValueCodecs.
                scalarRead = "(" + info + ".streamParser != null ? "
                        + "(" + operations.readIfNull(parser) + " ? null : "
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
                if (enums != null) return enums.readExpression(value, parser);
                return "(" + value.type() + ") " + STREAMING_IO + ".readEnum(" + parser + ", "
                        + value.type() + ".class, " + readConfig() + ")";

            case ONE_OF:
                if (value.oneOfKey() != null || value.oneOfByJsonType()) return names.primaryHelper(value) + "(" + parser + ")";
                return (context.types.isObject(value.type()) ? "" : "(" + value.type() + ") ")
                        + "org.sjf4j.binding.OneOfIO.readOneOf(" + parser + ", "
                        + names.field(value, "oneOfInfo", BindingNames.fieldType(value.type()) + "_ONE_OF_INFO") + ", " + readConfig() + ")";

            case RAW_MAP:
                return rawReadExpression(value, parser, true, cursor);

            case RAW_LIST:
                return rawReadExpression(value, parser, false, cursor);

            case RUNTIME:
                if (context.types.isObject(value.type())) return operations.readRaw(parser, readConfig());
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
    private String rawReadExpression(BindingValue value, String parser, boolean map, ReadOperations cursor) {
        String expression = cursor.nativeOnly() ? cursor.nativeRawRead(parser, value.kind(), exactNumbers)
                : map ? operations.readRawObject(parser, readConfig()) : operations.readRawArray(parser, readConfig());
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


}
