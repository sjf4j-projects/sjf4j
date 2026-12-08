package org.sjf4j.processor.mapping;

import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.mapping.ConversionCompiler.ScalarPlan;
import org.sjf4j.processor.mapping.ConversionCompiler.ShapePlan;

import org.sjf4j.processor.creator.CreatorEmitter;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.annotation.mapping.ObjectPolicy;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.access.NodeWriteEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Emits Java expressions and statements for fully compiled value conversions.
 *
 * <p>Consumes the compiled conversion graph. Registration allocates imported
 * mapper names and shared source-equivalent helpers; it does not compile conversions.</p>
 */
public final class ConversionEmitter
        implements MappingEmitter.ConversionWriter {

    private final CompilationContext context;
    private final TypeSystem types;
    private final NodeReadEmitter reads;

    private final ConversionPlan plan;
    private final MapperCodecEmitter codecs;
    private final Map<String, String> importedMapperFields = new LinkedHashMap<>();
    private final IdentityHashMap<ConversionCompiler.CompiledConversion, String> signatures =
            new IdentityHashMap<>();
    private final Map<String, SharedConversion> sharedConversions = new LinkedHashMap<>();
    private String emittingShared;

    ConversionEmitter(CompilationContext context, ConversionPlan plan) {
        this.context = context;
        this.types = context.types;
        this.reads = new NodeReadEmitter(types);
        this.plan = plan;
        this.codecs = new MapperCodecEmitter(context);
    }

    /*
     * --------------------------------------------------------------
     * Prepare
     * --------------------------------------------------------------
     */

    /** Registers source-level fields and helpers after semantic compilation. */
    void registerMembers(GeneratedClass generated) {
        for (TypeElement mapper : plan.importedMappers()) {
            String type = mapper.getQualifiedName().toString();
            String simple = mapper.getSimpleName().toString();
            String hint = Character.toLowerCase(simple.charAt(0)) + simple.substring(1);
            if (!simple.endsWith("Mapper")) hint += "Mapper";
            importedMapperFields.put(type, generated.names().field(hint));
        }
        registerFields(generated);
        codecs.prepare(plan, generated);
        prepareSharedHelpers(generated);
    }

    private void registerFields(GeneratedClass generated) {
        for (Map.Entry<String, String> entry : importedMapperFields.entrySet()) {
            String type = entry.getKey();
            String field = entry.getValue();

            generated.addField(out -> out.line("private final " + type + " " + field + ";"));
            generated.addConstructorInitializer(out ->
                    out.line("this." + field + " = org.sjf4j.CompiledInstances.create(" +
                            type + ".class);"));
        }
    }

    /*
     * --------------------------------------------------------------
     * Shared structural conversions
     * --------------------------------------------------------------
     */

    /**
     * Share only repeated structural conversions in this generated mapper.
     * Comparing their canonical emitted bodies, in addition to source and
     * target types, preserves method-specific creator and converter choices.
     * Trivial scalars and container loops remain inlined.
     */
    private void prepareSharedHelpers(GeneratedClass generated) {
        Map<String, SharedConversion> candidates = new LinkedHashMap<>();

        for (ConversionCompiler.CompiledConversion conversion : plan.ordered()) {
            collectShared(conversion, candidates);
        }

        for (SharedConversion candidate : candidates.values()) {
            if (candidate.occurrences < 2) continue;
            candidate.name = generated.names().helperMethod("map"
                    + NameHints.type(candidate.conversion.sourceType()) + "To"
                    + NameHints.type(candidate.conversion.targetType()));
            sharedConversions.put(candidate.signature, candidate);
        }

        for (SharedConversion helper : sharedConversions.values()) {
            generated.addHelper(helper.name, out -> {
                out.beginBlock("private " + JavaExpressions.boxedType(types, helper.conversion.targetType())
                        + " " + helper.name + "(" + JavaExpressions.boxedType(types, helper.conversion.sourceType())
                        + " source)");
                NameAllocator locals = generated.names().helperLocals("source");
                String previous = emittingShared;
                emittingShared = helper.signature;
                try {
                    String result = emitStructural(out, locals, helper.conversion, "source", false);
                    out.line("return " + result + ";");
                } finally {
                    emittingShared = previous;
                }
                out.endBlock();
            });
        }
    }

    private void collectShared(ConversionCompiler.CompiledConversion conversion,
                               Map<String, SharedConversion> candidates) {
        if (conversion == null) return;

        if (conversion.kind() == ConversionCompiler.CompiledConversion.Kind.STRUCTURAL) {
            String signature = semanticSignature(conversion);
            SharedConversion shared = candidates.get(signature);
            if (shared == null) {
                shared = new SharedConversion(signature, conversion);
                candidates.put(signature, shared);
            }
            shared.occurrences++;
        }

        switch (conversion.kind()) {
            case OPTIONAL:
            case CONTAINER:
                collectShared(conversion.elementConversion(), candidates);
                break;
            case MAP:
                collectShared(conversion.keyConversion(), candidates);
                collectShared(conversion.valueConversion(), candidates);
                break;
            case STRUCTURAL:
                for (ConversionCompiler.StructuralArgument argument : conversion.arguments()) {
                    collectShared(argument.conversion(), candidates);
                }
                for (ConversionCompiler.StructuralProperty property : conversion.properties()) {
                    collectShared(property.conversion(), candidates);
                }
                ConversionCompiler.DynamicObjectPlan dynamic = conversion.dynamicObject();
                if (dynamic != null) {
                    collectShared(dynamic.valueConversion(), candidates);
                    for (ConversionCompiler.DynamicProperty property : dynamic.properties()) {
                        collectShared(property.conversion(), candidates);
                    }
                }
                break;
            default:
                break;
        }
    }

    /** Exact source equivalence is stricter than a type-pair cache key. */
    private String semanticSignature(ConversionCompiler.CompiledConversion conversion) {
        String existing = signatures.get(conversion);
        if (existing != null) return existing;

        StringWriter source = new StringWriter();
        try (JavaWriter out = new JavaWriter(source, "", "_Signature")) {
            NameAllocator locals = NameAllocator.forParameters("source");
            String result = emitStructural(out, locals, conversion, "source", false);
            out.line("return " + result + ";");
        } catch (IOException e) {
            throw new IllegalStateException("Cannot render structural conversion signature", e);
        }

        String signature = conversion.sourceType() + " -> "
                + conversion.targetType() + "\n" + source;
        signatures.put(conversion, signature);
        return signature;
    }

    private static final class SharedConversion {
        final String signature;
        final ConversionCompiler.CompiledConversion conversion;
        int occurrences;
        String name;

        SharedConversion(String signature, ConversionCompiler.CompiledConversion conversion) {
            this.signature = signature;
            this.conversion = conversion;
        }
    }

    /*
     * --------------------------------------------------------------
     * Emit
     * --------------------------------------------------------------
     */

    @Override
    public String emit(JavaWriter out, NameAllocator names, MappingPlan plan,
                       ConverterResolver.Conversion conversion, String source,
                       TypeMirror sourceType, TypeMirror targetType, boolean sourceKnownNonNull,
                       GeneratedClass generated) {
        ConversionCompiler.CompiledConversion resolved = this.plan.get(conversion);

        if (resolved == null) throw new IllegalStateException("conversion was not prepared: " + sourceType + " -> " + targetType);

        return emit(out, names, resolved, source, sourceKnownNonNull);
    }

    @Override
    public void emitMapUpdate(JavaWriter out, NameAllocator names, MappingPlan plan,
                              ConverterResolver.Conversion conversion, String source, TypeMirror sourceType,
                              TypeMirror targetType, String target, ObjectPolicy policy, boolean sourceKnownNonNull,
                              GeneratedClass generated) {
        ConversionCompiler.CompiledConversion resolved = this.plan.get(conversion);

        if (resolved == null) throw new IllegalStateException("conversion was not prepared: " + sourceType + " -> " + targetType);

        if (resolved.kind() != ConversionCompiler.CompiledConversion.Kind.MAP) throw new IllegalArgumentException("root map update requires a map conversion");

        if (!sourceKnownNonNull) out.beginBlock("if (" + source + " != null)");
        String entry = names.newName("entry");

        if (resolved.shape.rawMapEntries) {
            String entryObject = names.newName("entryObject");
            out.line("for (Object " + entryObject + " : " + source + ".entrySet()) {");

            out.indent();
            out.line("java.util.Map.Entry<?, ?> " + entry +
                    " = (java.util.Map.Entry<?, ?>) " + entryObject + ";");

        } else {
            out.line("for (java.util.Map.Entry<?, ?> " + entry + " : " + source + ".entrySet()) {");

            out.indent();
        }

        String rawKey = names.newName("key");
        out.line(JavaExpressions.boxedType(types, resolved.sourceKeyType()) + " " + rawKey + " = " +
                cast(resolved.sourceKeyType(), entry + ".getKey()") + ";");
        String key = emit(out, names, resolved.keyConversion(), rawKey);

        if (policy != ObjectPolicy.PUT) {
            out.beginBlock("if (" + MappingEmissionSupport.mapEntryCondition(out, names, types,
                    targetType, target, key, policy) + ")");
        }

        String rawValue = names.newName("value");
        out.line(JavaExpressions.boxedType(types, resolved.sourceValueType()) + " " + rawValue + " = " +
                cast(resolved.sourceValueType(), entry + ".getValue()") + ";");

        String value = emit(out, names, resolved.valueConversion(), rawValue);
        out.line(target + ".put(" + key + ", " + value + ");");

        if (policy != ObjectPolicy.PUT) {
            out.endBlock();
        }

        out.dedent();
        out.line("}");
        if (!sourceKnownNonNull) out.endBlock();
    }

    /*
     * --------------------------------------------------------------
     * Dispatch
     * --------------------------------------------------------------
     */

    private String emit(JavaWriter out, NameAllocator names,
                        ConversionCompiler.CompiledConversion conversion, String source) {
        // Nested values and shared helpers retain their independent null contract.
        return emit(out, names, conversion, source, false);
    }

    private String emit(JavaWriter out, NameAllocator names,
                        ConversionCompiler.CompiledConversion conversion, String source,
                        boolean sourceKnownNonNull) {

        if (conversion.kind() == ConversionCompiler.CompiledConversion.Kind.STRUCTURAL) {
            String signature = signatures.get(conversion);
            SharedConversion helper = signature == null ? null : sharedConversions.get(signature);
            if (helper != null && !signature.equals(emittingShared)) {
                // Preserve the original single-evaluation semantics: callers may
                // use the returned expression in both guards and assignments.
                String result = names.newName("converted");
                out.line(JavaExpressions.boxedType(types, conversion.targetType()) + " " + result
                        + " = " + helper.name + "(" + source + ");");
                return result;
            }
        }

        switch (conversion.kind()) {
            case DIRECT:
                return source;

            case METHOD:
                return emitMethod(conversion, source);

            case RAW_CAST:
                return emitRawCast(out, names, conversion.sourceType(), conversion.targetType(), source);

            case SCALAR:
                return emitScalar(out, names, conversion, source, sourceKnownNonNull);

            case LENIENT_SCALAR:
                return emitNodeMapperAs(out, names, conversion.targetType(),
                        emitExternalRaw(out, names, conversion.scalar, source, sourceKnownNonNull));

            case ENUM:
                return emitEnum(out, names, conversion, source);

            case VALUE_CODEC:
            case CODEC_ENCODE:
                switch (conversion.codec.kind) {
                    case RUNTIME_RAW:
                        return emitCodecRaw(out, names, conversion.targetType(), source);
                    case RUNTIME_VALUE:
                        return emitNodeMapperTo(out, names, conversion.targetType(), source, "codec");
                    default:
                        return codecs.emit(out, names, conversion, source, sourceKnownNonNull);
                }

            case ONE_OF:
                return emitNodeMapperTo(out, names, conversion.targetType(), source, "oneOf");

            case OPTIONAL_REUSE:
                return emitOptionalReuse(out, names, conversion, source, sourceKnownNonNull);

            case OPTIONAL:
                return emitOptional(out, names, conversion, source, sourceKnownNonNull);

            case CONTAINER:
                return emitContainer(out, names, conversion, source, sourceKnownNonNull);

            case MAP:
                return emitMap(out, names, conversion, source, sourceKnownNonNull);

            case STRUCTURAL:
                return emitStructural(out, names, conversion, source, sourceKnownNonNull);

            default:
                throw new AssertionError(conversion.kind());
        }
    }

    private String emitOptionalReuse(JavaWriter out, NameAllocator names,
                                     ConversionCompiler.CompiledConversion conversion, String source,
                                     boolean sourceKnownNonNull) {
        if (sourceKnownNonNull || !types.nodeKind(conversion.targetType()).isOptional()) return source;
        String raw = names.newName("optional");
        out.line(JavaExpressions.boxedType(types, conversion.sourceType()) + " " + raw + " = " + source + ";");
        return "(" + raw + " == null ? " + OptionalEmitter.empty(types.nodeKind(conversion.targetType()))
                + " : " + raw + ")";
    }

    private String emitOptional(JavaWriter out, NameAllocator names,
                                ConversionCompiler.CompiledConversion conversion, String source,
                                boolean sourceKnownNonNull) {
        CompiledNodeKind sourceKind = types.nodeKind(conversion.sourceType());
        CompiledNodeKind targetKind = types.nodeKind(conversion.targetType());
        if (sourceKnownNonNull && conversion.sourceType().getKind().isPrimitive()
                && targetKind.isOptional()
                && conversion.elementConversion().kind() == ConversionCompiler.CompiledConversion.Kind.DIRECT) {
            return OptionalEmitter.wrap(targetKind, source, true);
        }
        String raw = names.newName("optionalSource");
        out.line(JavaExpressions.boxedType(types, conversion.sourceType()) + " " + raw + " = " + source + ";");
        String content = raw;
        if (sourceKind.isOptional()) {
            content = names.newName("content");
            out.line(JavaExpressions.boxedType(types, conversion.sourceElementType()) + " " + content
                    + " = " + OptionalEmitter.unwrap(sourceKind, raw, sourceKnownNonNull) + ";");
        } else if (types.isObject(conversion.sourceType())) {
            String kind = names.newName("optionalKind");
            out.line("org.sjf4j.NodeKind " + kind + " = " + raw
                    + " == null ? null : org.sjf4j.util.Optionals.kindOf(" + raw + ".getClass());");
            content = names.newName("content");
            out.line("Object " + content + " = " + kind + " == null ? " + raw
                    + " : org.sjf4j.util.Optionals.unwrap(" + raw + ", " + kind + ");");
        }

        ConversionCompiler.CompiledConversion child = conversion.elementConversion();
        // Preserve one layer for each requested target wrapper. Once the
        // target content is an ordinary typed value, a dynamically typed
        // source must expose its actual content before structural dispatch.
        if (types.isObject(child.sourceType()) && !types.isObject(child.targetType())
                && !types.nodeKind(child.targetType()).isOptional()
                && child.kind() != ConversionCompiler.CompiledConversion.Kind.METHOD
                && child.kind() != ConversionCompiler.CompiledConversion.Kind.RAW_CAST
                && child.kind() != ConversionCompiler.CompiledConversion.Kind.STRUCTURAL
                && child.kind() != ConversionCompiler.CompiledConversion.Kind.CONTAINER) {
            out.line(content + " = org.sjf4j.util.Optionals.unwrapAll(" + content + ");");
        }

        String result = names.newName("converted");
        out.line(JavaExpressions.boxedType(types, conversion.targetType()) + " " + result + " = "
                + (targetKind.isOptional() ? OptionalEmitter.empty(targetKind) : "null") + ";");
        out.beginBlock("if (" + content + " != null)");
        String value = emit(out, names, conversion.elementConversion(), content, true);
        if (targetKind.isOptional()) {
            String converted = names.newName("contentValue");
            out.line(JavaExpressions.boxedType(types, conversion.targetElementType()) + " " + converted
                    + " = " + value + ";");
            value = OptionalEmitter.wrap(targetKind, converted, false);
        }
        out.line(result + " = " + value + ";");
        out.endBlock();
        return result;
    }

    private String emitMethod(ConversionCompiler.CompiledConversion conversion, String source) {
        ExecutableElement method = conversion.method();
        if (conversion.mapperType() == null) return method.getSimpleName() + "(" + source + ")";

        String type = conversion.mapperType().getQualifiedName().toString();
        String field = importedMapperFields.get(type);

        if (field == null) throw new IllegalStateException("imported mapper was not prepared: " + type);

        return "this." + field + "." + method.getSimpleName() + "(" + source + ")";
    }

    /*
     * --------------------------------------------------------------
     * Enum Convert
     * --------------------------------------------------------------
     */

    private String emitEnum(JavaWriter out, NameAllocator names,
                            ConversionCompiler.CompiledConversion conversion, String source) {
        String input = names.newName("enumSource");
        String result = names.newName("converted");
        String target = JavaExpressions.boxedType(types, conversion.targetType());

        // Evaluate the source once, including when it is a property getter.
        out.line(JavaExpressions.boxedType(types, conversion.sourceType()) + " " + input + " = " + source + ";");
        out.line(target + " " + result + " = null;");
        out.beginBlock("if (" + input + " != null)");
        out.beginBlock("switch (" + input + ")");

        for (String name : conversion.enumNames()) {
            out.line("case " + name + ":");
            out.indent();
            out.line(result + " = " + target + "." + name + ";");
            out.line("break;");
            out.dedent();
        }

        // Defensive default if the enum changed after this mapper was compiled.
        out.line("default:");
        out.indent();
        out.line("throw new java.lang.IllegalArgumentException(" +
                JavaWriter.stringLiteral("unmapped enum constant for " +
                        conversion.sourceType() + " -> " + conversion.targetType() + ": ") +
                " + " + input + ".name());");
        out.dedent();
        out.endBlock();
        out.endBlock();
        return result;
    }

    /*
     * --------------------------------------------------------------
     * Scalar Convert
     * --------------------------------------------------------------
     */

    /**
     * A CAST conversion is intentionally shallow: it does not traverse an
     * Object/Map/List value or apply any OBNT coercion. Java's generic casts
     * validate only the erased container type, so suppress the unavoidable
     * unchecked diagnostic on this generated local alone, not on the method
     * or generated class. This keeps -Xlint:unchecked -Werror builds usable.
     */
    private String emitRawCast(JavaWriter out, NameAllocator names, TypeMirror sourceType,
                               TypeMirror targetType, String source) {
        String result = names.newName("raw");
        String type = JavaExpressions.boxedType(types, targetType);
        if (type.indexOf('<') >= 0) {
            out.line("@SuppressWarnings(\"unchecked\")");
        }
        // Object-valued reads need no widening: (Object) on an Object local
        // would trigger -Xlint:cast. Some external JSON sources have final
        // declared classes, however, and require widening before a Java cast
        // to an unrelated target type.
        String value = types.isObject(sourceType) ? source : "(java.lang.Object) " + source;
        out.line(type + " " + result + " = (" + type + ") " + value + ";");
        return result;
    }

    /**
     * Scalar leniency is a leaf operation. The caller has already resolved
     * nested Map/List/POJO structure, so each raw value can be treated
     * independently without claiming NodeMapper.as() recursively coerces
     * an entire object graph.
     */
    private String emitNodeMapperAs(JavaWriter out, NameAllocator names, TypeMirror targetType,
                                    String source) {
        String result = names.newName("converted");
        String target = JavaExpressions.boxedRawType(types, context.typeUtils, targetType);
        String expr;
        if ("java.lang.String".equals(target)) {
            expr = "org.sjf4j.node.NodeMapper.asString(" + source + ", org.sjf4j.NodeConfig.DEFAULT)";
        } else if ("java.lang.Boolean".equals(target)) {
            expr = "org.sjf4j.node.NodeMapper.asBoolean(" + source + ", org.sjf4j.NodeConfig.DEFAULT)";
        } else if ("java.lang.Character".equals(target)) {
            expr = "org.sjf4j.node.NodeMapper.asChar(" + source + ", org.sjf4j.NodeConfig.DEFAULT)";
        } else if (isEnum(targetType)) {
            expr = "org.sjf4j.node.NodeMapper.asEnum(" + source + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ", org.sjf4j.NodeConfig.DEFAULT)";
        } else {
            // Numeric targets are normalized and range-checked by NodeMapper.as.
            expr = "org.sjf4j.node.NodeMapper.as(" + source + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ", org.sjf4j.NodeConfig.DEFAULT)";
        }
        out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = " + expr + ";");
        return result;
    }


    private String emitScalar(JavaWriter out, NameAllocator names,
                              ConversionCompiler.CompiledConversion conversion, String source, boolean sourceKnownNonNull) {
        TypeMirror targetType = types.boxed(conversion.targetType());
        ScalarPlan scalar = conversion.scalar;
        if (scalar.kind == ScalarPlan.Kind.EXTERNAL_CREATE
                || scalar.kind == ScalarPlan.Kind.EXTERNAL_CREATE_ENUM
                || scalar.kind == ScalarPlan.Kind.EXTERNAL_CREATE_CHAR) {
            String targetAdapter = scalar.adapter.reference();
            String raw = scalar.kind == ScalarPlan.Kind.EXTERNAL_CREATE_ENUM ? source + ".name()"
                    : scalar.kind == ScalarPlan.Kind.EXTERNAL_CREATE_CHAR ? "String.valueOf(" + source + ")" : source;
            String expression = targetAdapter + ".createValueNode(" + raw + ")";
            TypeMirror root = scalar.adapter.nodeType;
            if (!types.isAssignableBoxedGeneric(root, targetType)) expression = cast(targetType, expression);
            String result = names.newName("converted");
            out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = "
                    + (sourceKnownNonNull || conversion.sourceType().getKind().isPrimitive()
                    ? expression : source + " == null ? null : " + expression) + ";");
            return result;
        }

        if (scalar.kind == ScalarPlan.Kind.EXTERNAL_NUMBER
                || scalar.kind == ScalarPlan.Kind.EXTERNAL_BOOLEAN
                || scalar.kind == ScalarPlan.Kind.EXTERNAL_STRING) {
            return emitExternalScalar(out, names, scalar, source, targetType, sourceKnownNonNull);
        }

        /*
         * Number -> Number
         */
        if (scalar.kind == ScalarPlan.Kind.NUMBER) {
            String value = names.newName("converted");
            out.line(JavaExpressions.boxedType(types, targetType) + " " + value + " = " + source
                    + " == null ? null : org.sjf4j.util.Numbers.to(" + source
                    + ", " + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ");");

            return value;
        }

        /*
         * char / Character -> String
         */
        if (scalar.kind == ScalarPlan.Kind.CHAR_TO_STRING) {
            String value = names.newName("converted");
            out.line("java.lang.String " + value + " = " + source +
                    " == null ? null : java.lang.String.valueOf(" + source + ");");

            return value;
        }

        /*
         * enum -> String
         */
        if (scalar.kind == ScalarPlan.Kind.ENUM_TO_STRING) {
            String value = names.newName("converted");
            out.line("java.lang.String " + value + " = " + source + " == null ? null : " + source + ".name();");

            return value;
        }

        /*
         * String -> Character
         */
        if (scalar.kind == ScalarPlan.Kind.STRING_TO_CHAR) {
            String value = names.newName("converted");
            out.line("java.lang.Character " + value + " = " + source +
                    " == null ? null : " + source + ".charAt(0);");

            return value;
        }

        /*
         * String -> enum
         */
        if (scalar.kind == ScalarPlan.Kind.STRING_TO_ENUM) {
            String value = names.newName("converted");
            out.line(JavaExpressions.boxedType(types, targetType) + " " + value + " = " + source + " == null ? null : " +
                    JavaExpressions.boxedType(types, targetType) + ".valueOf(" + source + ");");

            return value;
        }

        /*
         * Boolean -> Boolean should normally have resolved as DIRECT.
         */
        if (scalar.kind == ScalarPlan.Kind.REUSE) return source;

        if (scalar.kind == ScalarPlan.Kind.RUNTIME)
            return emitNodeMapperTo(out, names, conversion.targetType(), source, "converted");
        throw new AssertionError(scalar.kind);
    }

    /** Strict extraction uses the target scalar family, not runtime shape dispatch. */
    private String emitExternalScalar(JavaWriter out, NameAllocator names, ScalarPlan scalar,
                                      String source, TypeMirror targetType, boolean sourceKnownNonNull) {
        String adapter = scalar.adapter.reference();
        boolean numeric = scalar.kind == ScalarPlan.Kind.EXTERNAL_NUMBER;
        boolean bool = scalar.kind == ScalarPlan.Kind.EXTERNAL_BOOLEAN;
        String target = JavaExpressions.boxedRawType(types, context.typeUtils, targetType);
        String rawType = numeric ? "java.lang.Number"
                : bool ? "java.lang.Boolean" : "java.lang.String";
        String method = numeric ? "toNumber" : bool ? "toBoolean" : "toString";
        String raw = names.newName("externalRaw");
        String expression = adapter + "." + method + "(" + source + ")";
        out.line(rawType + " " + raw + " = "
                + (sourceKnownNonNull ? expression : source + " == null ? null : " + expression) + ";");
        if (rawType.equals(target)) return raw;
        if (numeric) {
            String result = names.newName("converted");
            out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = " + raw
                    + " == null ? null : org.sjf4j.util.Numbers.to(" + raw + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ");");
            return result;
        }
        // Character length and enum name validation stay with the ordinary scalar converter.
        return emitNodeMapperTo(out, names, targetType, raw, "converted");
    }

    /** Only lenient conversion needs the source's runtime scalar family. */
    private String emitExternalRaw(JavaWriter out, NameAllocator names, ScalarPlan scalar,
                                   String source, boolean sourceKnownNonNull) {
        if (scalar.adapter == null) return source;
        String adapter = scalar.adapter.reference();
        String raw = names.newName("externalRaw");
        out.line("Object " + raw + (sourceKnownNonNull ? ";" : " = null;"));
        if (!sourceKnownNonNull) out.beginBlock("if (" + source + " != null)");
        out.beginBlock("switch (" + adapter + ".jsonType(" + source + "))");
        out.line("case NULL: " + raw + " = null; break;");
        out.line("case STRING: " + raw + " = " + adapter + ".toString(" + source + "); break;");
        out.line("case NUMBER: " + raw + " = " + adapter + ".toNumber(" + source + "); break;");
        out.line("case BOOLEAN: " + raw + " = " + adapter + ".toBoolean(" + source + "); break;");
        out.line("default: throw new org.sjf4j.exception.NodeException(\"expected scalar node\");");
        out.endBlock();
        if (!sourceKnownNonNull) out.endBlock();
        return raw;
    }

    /*
     * --------------------------------------------------------------
     * Container Convert
     * --------------------------------------------------------------
     */

    private String emitContainer(JavaWriter out, NameAllocator names,
                                 ConversionCompiler.CompiledConversion conversion, String source,
                                 boolean sourceKnownNonNull) {
        if (types.isObject(conversion.sourceType())) {
            source = projectStructuralSource(out, names, source);
            sourceKnownNonNull = false;
        }
        TypeMirror targetType = conversion.targetType();
        ShapePlan shape = conversion.shape;
        CompiledNodeKind sourceKind = shape.sourceKind;
        CompiledNodeKind targetKind = shape.targetKind;
        String result = names.newName("converted");
        String targetLocalType = JavaExpressions.boxedType(types, targetType);

        String adapter = shape.sourceReference();
        boolean nullable = !sourceKnownNonNull || adapter != null;
        if (nullable) out.line(targetLocalType + " " + result + " = null;");
        if (!sourceKnownNonNull) out.beginBlock("if (" + source + " != null)");
        if (adapter != null) beginExternalContainer(out, names, adapter, source, true);
        String size = names.newName("size");
        out.line("int " + size + " = " + (adapter == null ? sizeExpression(source, sourceKind)
                : adapter + ".sizeInArray(" + source + ")") + ";");

        String assignment = (nullable ? "" : targetLocalType + " ") + result + " = ";
        if (targetKind == CompiledNodeKind.ARRAY_ARRAY) {
            TypeMirror component = ((ArrayType) types.concrete(targetType)).getComponentType();
            out.line(assignment + "new " + component + "[" + size + "];");

        } else {
            out.line(assignment + newContainerExpression(targetType, shape, size) + ";");
        }

        if (sourceKind == CompiledNodeKind.ARRAY_SET) {
            emitSetLoop(out, names, conversion, source, result);

        } else if (sourceKind == CompiledNodeKind.ARRAY_LIST) {
            // RandomAccess supports efficient get(i); sequential Lists must use an Iterator.
            out.beginBlock("if (((java.util.List<?>) " + source + ") instanceof java.util.RandomAccess)");
            emitIndexedContainerLoop(out, names, conversion, source, result, size);
            out.endBlock(" else {");
            out.indent();
            emitSetLoop(out, names, conversion, source, result);
            out.endBlock();
        } else {
            emitIndexedContainerLoop(out, names, conversion, source, result, size);
        }

        if (adapter != null) out.endBlock();
        if (!sourceKnownNonNull) out.endBlock();

        return result;
    }

    private void beginExternalContainer(JavaWriter out, NameAllocator names, String adapter,
                                        String source, boolean array) {
        String shape = names.newName("shape");
        out.line("org.sjf4j.JsonType " + shape + " = " + adapter + ".jsonType(" + source + ");");
        out.beginBlock("if (" + shape + " != org.sjf4j.JsonType.NULL)");
        out.line("if (!" + shape + (array ? ".isArray()" : ".isObject()")
                + ") throw new org.sjf4j.exception.NodeException("
                + JavaWriter.stringLiteral(array ? "expected array node" : "expected object node") + ");");
    }

    private void emitIndexedContainerLoop(JavaWriter out, NameAllocator names,
                                          ConversionCompiler.CompiledConversion conversion,
                                          String source, String result, String size) {
        String index = names.newName("i");
        out.line("for (int " + index + " = 0; " + index + " < " + size + "; " + index + "++) {");

        out.indent();

        String item = names.newName("item");

        out.line(JavaExpressions.boxedType(types, conversion.sourceElementType()) + " " + item + " = " +
                sourceElementExpression(source, index, conversion.shape, conversion.sourceElementType()) + ";");

        String converted = emit(out, names, conversion.elementConversion(), item);
        emitContainerAdd(out, result, conversion.shape, index, converted);

        out.dedent();
        out.line("}");
    }

    private void emitSetLoop(JavaWriter out, NameAllocator names,
                             ConversionCompiler.CompiledConversion conversion, String source,
                             String result) {
        String item = names.newName("item");
        String index = names.newName("i");

        out.line("int " + index + " = 0;");

        out.line("for (" + JavaExpressions.boxedType(types, conversion.sourceElementType()) + " " + item + " : " + source + ") {");

        out.indent();

        String converted = emit(out, names, conversion.elementConversion(), item);
        emitContainerAdd(out, result, conversion.shape, index, converted);
        out.line(index + "++;");

        out.dedent();
        out.line("}");
    }

    private void emitContainerAdd(JavaWriter out, String result, ShapePlan shape,
                                  String index, String value) {
        CompiledNodeKind targetKind = shape.targetKind;
        if (targetKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
            out.line(shape.targetReference() + ".addInArray(" + result + ", " + value + ");");
            return;
        }
        if (targetKind == CompiledNodeKind.ARRAY_ARRAY) {
            out.line(result + "[" + index + "] = " + value + ";");

            return;
        }

        switch (targetKind) {
            case ARRAY_LIST:
            case ARRAY_SET:
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                out.line(result + ".add(" + value + ");");
                return;

            default:
                throw new IllegalStateException("unsupported target container " + targetKind);
        }
    }

    /*
     * --------------------------------------------------------------
     * Map Convert
     * --------------------------------------------------------------
     */

    private String emitMap(JavaWriter out, NameAllocator names,
                           ConversionCompiler.CompiledConversion conversion, String source,
                           boolean sourceKnownNonNull) {
        String result = names.newName("converted");

        String targetType = JavaExpressions.boxedType(types, conversion.targetType());
        if (!sourceKnownNonNull) {
            out.line(targetType + " " + result + " = null;");
            out.beginBlock("if (" + source + " != null)");
        }
        // Unlike an unsized LinkedHashMap, this avoids repeated table growth for large maps.
        // Keep user-supplied concrete Map implementations on their existing constructor path.
        out.line((sourceKnownNonNull ? targetType + " " : "") + result + " = " + newMapExpression(conversion.targetType(), conversion.shape, source) + ";");

        String entry = names.newName("entry");
        if (conversion.shape.rawMapEntries) {
            String entryObject = names.newName("entryObject");
            out.line("for (Object " + entryObject + " : " + source + ".entrySet()) {");

            out.indent();

            out.line("java.util.Map.Entry<?, ?> " + entry +
                    " = (java.util.Map.Entry<?, ?>) " + entryObject + ";");

        } else {
            out.line("for (java.util.Map.Entry<?, ?> " + entry + " : " + source + ".entrySet()) {");

            out.indent();
        }

        String rawKey = names.newName("key");
        out.line(JavaExpressions.boxedType(types, conversion.sourceKeyType()) + " " + rawKey + " = " +
                cast(conversion.sourceKeyType(), entry + ".getKey()") + ";");
        String rawValue = names.newName("value");
        out.line(JavaExpressions.boxedType(types, conversion.sourceValueType()) + " " + rawValue + " = " +
                cast(conversion.sourceValueType(), entry + ".getValue()") + ";");

        String key = emit(out, names, conversion.keyConversion(), rawKey);
        String value = emit(out, names, conversion.valueConversion(), rawValue);
        out.line(result + ".put(" + key + ", " + value + ");");

        out.dedent();
        out.line("}");

        if (!sourceKnownNonNull) out.endBlock();

        return result;
    }

    /*
     * --------------------------------------------------------------
     * Object Convert
     * --------------------------------------------------------------
     */

    private String emitStructural(JavaWriter out, NameAllocator names,
                                  ConversionCompiler.CompiledConversion conversion, String source,
                                  boolean sourceKnownNonNull) {
        if (types.isObject(conversion.sourceType())) {
            source = projectStructuralSource(out, names, source);
            sourceKnownNonNull = false;
        }
        ConversionCompiler.DynamicObjectPlan dynamic = conversion.dynamicObject();

        if (conversion.creation() != null) return emitTypedObject(out, names, conversion, source, sourceKnownNonNull);

        if (dynamic != null) return emitDynamicObject(out, names, conversion, dynamic, source, sourceKnownNonNull);

        throw new IllegalStateException("structural conversion has neither creator nor dynamic plan");
    }

    /** Projects unknown structural subjects before identity, shape or creator decisions. */
    private String projectStructuralSource(JavaWriter out, NameAllocator names, String source) {
        String content = names.newName("content");
        out.line("Object " + content + " = org.sjf4j.util.Optionals.unwrapAll(" + source + ");");
        return content;
    }

    /*
     * --------------------------------------------------------------
     * Typed Object Convert
     * --------------------------------------------------------------
     */

    private String emitTypedObject(JavaWriter out, NameAllocator names,
                                   ConversionCompiler.CompiledConversion conversion, String source,
                                   boolean sourceKnownNonNull) {
        String result = names.newName("converted");
        TypeMirror workingType = conversion.workingTargetType();

        boolean runtimeSource = conversion.shape.sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN;
        String adapter = conversion.shape.sourceReference();
        boolean nullable = !sourceKnownNonNull || adapter != null;
        out.line(JavaExpressions.boxedType(types, workingType) + " " + result + (nullable ? " = null;" : ";"));
        if (!sourceKnownNonNull) out.beginBlock("if (" + source + " != null)");
        if (adapter != null) beginExternalContainer(out, names, adapter, source, false);

        if (runtimeSource && adapter == null) {
            out.beginBlock("if (" + source + " instanceof " + JavaExpressions.boxedRawType(types, context.typeUtils, workingType) + ")");
            out.line(result + " = (" + JavaExpressions.boxedType(types, workingType) + ") " + source + ";");

            out.endBlock();
            out.beginBlock("else");
        }

        CreatorPlan creation = conversion.creation();

        if (creation == null) throw new IllegalStateException("typed structural conversion has no creator");

        switch (creation.kind()) {
            case NO_ARGS:
                out.line(result + " = " + CreatorEmitter.expression(creation, java.util.Collections.emptyList(), false) + ";");
                break;

            case FACTORY:
                out.line(result + " = " + CreatorEmitter.expression(creation, java.util.Collections.emptyList(), false) + ";");
                break;

            case CONSTRUCTOR:
                emitStructuralConstructor(out, names, conversion, source, result);
                break;

            default:
                throw new AssertionError(creation.kind());
        }

        for (ConversionCompiler.StructuralProperty property : conversion.properties()) {
            boolean presence = isOptionalConversion(property.conversion())
                    || property.ignoreNull
                    && property.conversion().kind() == ConversionCompiler.CompiledConversion.Kind.DIRECT
                    && types.isObject(property.source().readType());
            if (presence) {
                String raw = emitAccessRead(out, names, source, property.name(), property.source(), property.conversion());
                String present = MappingEmissionSupport.memberPresentAfterRead(property.source(), source,
                        property.name(), adapter != null, raw);
                boolean guarded = !"true".equals(present);
                if (guarded) out.beginBlock("if (" + present + ")");
                boolean ignoreNull = property.ignoreNull && !property.source().readType().getKind().isPrimitive();
                if (ignoreNull) {
                    out.beginBlock("if (!(" + reads.logicalNull(property.source().readType(), raw) + "))");
                }
                String value = emit(out, names, property.conversion(), raw);
                if (property.target().writeType().getKind().isPrimitive()) {
                    out.beginBlock("if (" + value + " != null)");
                    emitAccessWrite(out, result, property.name(), property.target(), value);
                    out.endBlock();
                } else {
                    emitAccessWrite(out, result, property.name(), property.target(), value);
                }
                if (ignoreNull) out.endBlock();
                if (guarded) out.endBlock();
            } else {
                String value = emitStructuralValue(out, names, source, property.name(),
                        property.source(), property.conversion());
                emitAccessWrite(out, result, property.name(), property.target(), value);
            }
        }

        if (conversion.dynamicObject() != null) {
            emitDynamicMembers(out, names, conversion.dynamicObject(), source, result,
                    conversion.shape, workingType);
        }

        if (runtimeSource) out.endBlock();

        if (!sourceKnownNonNull) out.endBlock();

        return result;
    }

    private static boolean isOptionalConversion(ConversionCompiler.CompiledConversion conversion) {
        return conversion.kind() == ConversionCompiler.CompiledConversion.Kind.OPTIONAL
                || conversion.kind() == ConversionCompiler.CompiledConversion.Kind.OPTIONAL_REUSE;
    }

    private void emitStructuralConstructor(JavaWriter out, NameAllocator names,
                                           ConversionCompiler.CompiledConversion conversion,
                                           String source, String result) {
        List<ConversionCompiler.StructuralArgument> arguments = conversion.arguments();
        List<String> values = new ArrayList<>(arguments.size());

        for (ConversionCompiler.StructuralArgument argument : arguments) {
            if (!isOptionalConversion(argument.conversion())) {
                values.add(emitStructuralValue(out, names, source, argument.name(),
                        argument.source(), argument.conversion()));
                continue;
            }
            TypeMirror type = argument.conversion().targetType();
            String value = names.newName("argument");
            out.line(JavaExpressions.boxedType(types, type) + " " + value + " = null;");
            String raw = emitAccessRead(out, names, source, argument.name(), argument.source(), argument.conversion());
            out.beginBlock("if (" + MappingEmissionSupport.memberPresentAfterRead(argument.source(), source,
                    argument.name(), conversion.shape.sourceReference() != null, raw) + ")");
            String converted = emit(out, names, argument.conversion(), raw);
            out.line(value + " = " + converted + ";");
            out.endBlock();
            values.add(type.getKind().isPrimitive()
                    ? "(" + value + " == null ? " + MappingEmissionSupport.primitiveDefault(type.getKind())
                    + " : " + value + ")" : value);
        }

        out.line(result + " = " +
                CreatorEmitter.expression(conversion.creation(), values, false) + ";");
    }

    /*
     * --------------------------------------------------------------
     * Dynamic Object Convert
     * --------------------------------------------------------------
     */

    private String emitDynamicObject(JavaWriter out, NameAllocator names,
                                     ConversionCompiler.CompiledConversion conversion,
                                     ConversionCompiler.DynamicObjectPlan dynamic, String source,
                                     boolean sourceKnownNonNull) {
        String result = names.newName("converted");
        String targetType = JavaExpressions.boxedType(types, conversion.targetType());
        String adapter = conversion.shape.sourceReference();
        boolean nullable = !sourceKnownNonNull || adapter != null;
        if (nullable) out.line(targetType + " " + result + " = null;");
        if (!sourceKnownNonNull) out.beginBlock("if (" + source + " != null)");
        if (adapter != null) beginExternalContainer(out, names, adapter, source, false);
        out.line((nullable ? "" : targetType + " ") + result
                + " = " + newObjectExpression(conversion.targetType(), conversion.shape) + ";");

        if (dynamic.kind() == ConversionCompiler.DynamicObjectPlan.Kind.STATIC_PROPERTIES) {
            for (ConversionCompiler.DynamicProperty property : dynamic.properties()) {
                String raw = emitAccessRead(out, names, source, property.name(),
                        property.source(), property.conversion());
                String value = emit(out, names, property.conversion(), raw);
                emitDynamicPut(out, result, conversion.shape, JavaWriter.stringLiteral(property.name()), value);
            }

        } else {
            emitDynamicMembers(out, names, dynamic, source, result, conversion.shape, conversion.targetType());
        }

        if (adapter != null) out.endBlock();
        if (!sourceKnownNonNull) out.endBlock();

        return result;
    }

    private void emitDynamicMembers(JavaWriter out, NameAllocator names,
                                    ConversionCompiler.DynamicObjectPlan dynamic, String source, String result,
                                    ShapePlan shape, TypeMirror targetType) {
        switch (dynamic.kind()) {
            case ENTRIES:
                emitDirectDynamicMembers(out, names, dynamic, source, result, shape);
                return;

            case DYNAMIC_MEMBERS:
                emitJojoDynamicMembers(out, names, dynamic, source, result, shape);
                return;

            case RUNTIME_ENTRIES:
                emitRuntimeDynamicMembers(out, names, dynamic, source, result, shape, targetType);
                return;

            default:
                throw new IllegalStateException("unsupported dynamic member plan " + dynamic.kind());
        }
    }

    private void emitDirectDynamicMembers(JavaWriter out, NameAllocator names,
                                          ConversionCompiler.DynamicObjectPlan dynamic,
                                          String source, String result, ShapePlan shape) {
        String entry = names.newName("entry");
        if (dynamic.sourceKind() == CompiledNodeKind.OBJECT_MAP) {
            out.line("for (java.util.Map.Entry<?, ?> " + entry + " : " + source + ".entrySet()) {");

        } else {
            out.line("for (java.util.Map.Entry<String, Object> " + entry + " : " + source + ".entrySet()) {");
        }

        out.indent();

        emitDynamicMember(out, names, dynamic,
                dynamic.sourceKind() == CompiledNodeKind.OBJECT_MAP
                        ? "(String) " + entry + ".getKey()" : entry + ".getKey()",
                dynamic.sourceKind() == CompiledNodeKind.OBJECT_MAP
                        ? cast(dynamic.valueConversion().sourceType(), entry + ".getValue()")
                        : entry + ".getValue()", result, shape);

        out.dedent();
        out.line("}");
    }

    private void emitJojoDynamicMembers(JavaWriter out, NameAllocator names,
                                        ConversionCompiler.DynamicObjectPlan dynamic,
                                        String source, String result, ShapePlan shape) {
        out.beginBlock("if (" + "org.sjf4j.InternalAccess.dynamicMembers(" + source + ") != null)");
        String entry = names.newName("entry");
        out.line("for (java.util.Map.Entry<String, Object> " + entry + " : " +
                "org.sjf4j.InternalAccess.dynamicMembers(" + source + ").entrySet()) {");

        out.indent();

        emitDynamicMember(out, names, dynamic, entry + ".getKey()", entry + ".getValue()", result, shape);

        out.dedent();
        out.line("}");

        out.endBlock();
    }

    private void emitRuntimeDynamicMembers(JavaWriter out, NameAllocator names,
                                           ConversionCompiler.DynamicObjectPlan dynamic,
                                           String source, String result, ShapePlan shape, TypeMirror targetType) {
        String adapter = shape.sourceReference();
        if (adapter != null) {
            String target = names.newName("destination");
            out.line(JavaExpressions.boxedType(types, targetType) + " " + target + " = " + result + ";");
            String key = names.newName("memberName");
            String child = names.newName("memberValue");
            out.beginBlock(adapter + ".forEachObject(" + source + ", (" + key + ", " + child + ") ->");
            emitDynamicMember(out, names, dynamic, key, child, target, shape, true);
            out.endBlock(");");
            return;
        }
        String entry = names.newName("entry");
        out.line("for (java.util.Map.Entry<String, Object> " + entry + " : "
                + "org.sjf4j.node.NodeWalker.entrySetInObject(" + source + ")) {");
        out.indent();
        emitDynamicMember(out, names, dynamic, entry + ".getKey()", entry + ".getValue()", result, shape);
        out.dedent();
        out.line("}");
    }

    private void emitDynamicMember(JavaWriter out, NameAllocator names,
                                   ConversionCompiler.DynamicObjectPlan dynamic,
                                   String keyExpression, String valueExpression, String result, ShapePlan shape) {
        emitDynamicMember(out, names, dynamic, keyExpression, valueExpression, result, shape, false);
    }

    private void emitDynamicMember(JavaWriter out, NameAllocator names,
                                   ConversionCompiler.DynamicObjectPlan dynamic,
                                   String keyExpression, String valueExpression, String result,
                                    ShapePlan shape, boolean callback) {
        String key = names.newName("key");
        out.line("String " + key + " = " + keyExpression + ";");

        if (!dynamic.excludedNames().isEmpty()) {
            StringBuilder condition = new StringBuilder();
            for (String excluded : dynamic.excludedNames()) {

                if (condition.length() != 0) {
                    condition.append(" || ");
                }

                condition.append(JavaWriter.stringLiteral(excluded))
                        .append(".equals(")
                        .append(key)
                        .append(')');
            }

            out.line("if (" + condition + ") " + (callback ? "return;" : "continue;"));
        }

        if (shape.targetAdapter != null && dynamic.sourceKind() == CompiledNodeKind.OBJECT_MAP) {
            String child = names.newName("memberValue");
            out.line(JavaExpressions.boxedType(types, dynamic.valueConversion().sourceType())
                    + " " + child + " = " + valueExpression + ";");
            valueExpression = child;
        }
        String value = emit(out, names, dynamic.valueConversion(), valueExpression);
        emitDynamicPut(out, result, shape, key, value);
    }

    private void emitDynamicPut(JavaWriter out, String target, ShapePlan shape, String key, String value) {
        String adapter = shape.targetReference();
        out.line(adapter == null ? target + ".put(" + key + ", " + value + ");"
                : adapter + ".putInObject(" + target + ", " + key + ", " + value + ");");
    }

    /*
     * --------------------------------------------------------------
     * Runtime Convert
     * --------------------------------------------------------------
     */

    /** Encode a logical value before projecting its Map/List raw container. */
    private String emitCodecRaw(JavaWriter out, NameAllocator names, TypeMirror targetType, String source) {

        String result = names.newName("raw");
        out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = "
                + cast(targetType, "org.sjf4j.node.NodeMapper.convertToRaw("
                        + source + ", org.sjf4j.NodeConfig.DEFAULT)") + ";");
        return result;
    }

    private String emitNodeMapperTo(JavaWriter out, NameAllocator names, TypeMirror targetType,
                                    String source, String hint) {
        String result = names.newName(hint);
        if ("java.lang.String".equals(JavaExpressions.boxedRawType(types, context.typeUtils, targetType))) {
            // Same strict semantics as NodeMapper.to(node, String.class, context),
            // but avoid target-class dispatch for a statically known String.
            out.line("java.lang.String " + result + " = org.sjf4j.node.NodeMapper.toString("
                    + source + ", org.sjf4j.NodeConfig.DEFAULT);");
        } else {
            out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = " + mapperToCast(targetType) +
                    "org.sjf4j.node.NodeMapper.to(" + source + ", " + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) +
                    ", org.sjf4j.NodeConfig.DEFAULT);");
        }

        return result;
    }

    private String mapperToCast(TypeMirror targetType) {
        if (!(targetType instanceof DeclaredType) || ((DeclaredType) targetType).getTypeArguments().isEmpty()) return "";
        return "(" + JavaExpressions.boxedType(types, targetType) + ") ";
    }

    /*
     * --------------------------------------------------------------
     * Access
     * --------------------------------------------------------------
     */

    // Structural reads occur inside a non-null owner guard. A declared
    // primitive property cannot yield null. Integral widening is lossless and
    // needs neither boxing nor the range checks used by narrowing conversions.
    private String emitStructuralValue(JavaWriter out, NameAllocator names, String owner,
                                       String name, NodeAccess access,
                                       ConversionCompiler.CompiledConversion conversion) {
        TypeKind source = access.readType().getKind();
        TypeKind target = conversion.targetType().getKind();
        if (access.kind() == NodeAccess.Kind.PROPERTY
                && conversion.kind() == ConversionCompiler.CompiledConversion.Kind.SCALAR
                && isIntegralWidening(source, target)) {
            String result = names.newName("converted");
            out.line(conversion.targetType() + " " + result + " = "
                    + accessReadExpression(owner, name, access) + ";");
            return result;
        }
        String raw = emitAccessRead(out, names, owner, name, access, conversion);
        return emit(out, names, conversion, raw);
    }

    private boolean isIntegralWidening(TypeKind source, TypeKind target) {
        switch (source) {
            case BYTE:
                return target == TypeKind.SHORT || target == TypeKind.INT || target == TypeKind.LONG;
            case SHORT:
                return target == TypeKind.INT || target == TypeKind.LONG;
            case INT:
                return target == TypeKind.LONG;
            default:
                return false;
        }
    }

    private String emitAccessRead(JavaWriter out, NameAllocator names, String owner,
                                  String name, NodeAccess access,
                                  ConversionCompiler.CompiledConversion conversion) {
        String result = names.newName(name);
        // Primitive direct assignments cannot be null and need no intermediate box.
        // Scalar conversion code may test for null, so retain boxing in that case.
        boolean primitiveDirect = access.readType().getKind().isPrimitive()
                && conversion.kind() == ConversionCompiler.CompiledConversion.Kind.DIRECT
                && conversion.targetType().getKind().isPrimitive();
        String type = primitiveDirect ? types.concrete(access.readType()).toString()
                : JavaExpressions.boxedType(types, access.readType());
        out.line(type + " " + result + " = " + accessReadExpression(owner, name, access) + ";");

        return result;
    }

    private String accessReadExpression(String owner, String name, NodeAccess access) {
        String expression = NodeReadEmitter.rawName(access, owner, JavaWriter.stringLiteral(name));
        if (access.kind() == NodeAccess.Kind.EXTERNAL) return expression;
        return access.kind() == NodeAccess.Kind.PROPERTY ? expression : cast(access.readType(), expression);
    }

    private void emitAccessWrite(JavaWriter out, String owner, String name, NodeAccess access, String value) {
        out.line(NodeWriteEmitter.name(access, owner, JavaWriter.stringLiteral(name), value) + ";");
    }

    /*
     * --------------------------------------------------------------
     * Container Expressions
     * --------------------------------------------------------------
     */

    private String sourceElementExpression(String source, String index, ShapePlan shape, TypeMirror elementType) {
        CompiledNodeKind kind = shape.sourceKind;
        switch (kind) {
            case ARRAY_ARRAY:
                return source + "[" + index + "]";

            case ARRAY_LIST:
                return source + ".get(" + index + ")";

            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return cast(elementType, source + ".getNode(" + index + ")");

            case COMPILE_TIME_UNKNOWN:
                if (shape.sourceAdapter != null) {
                    return NodeReadEmitter.rawIndex(shape.index, source, index);
                }
                return cast(elementType, "org.sjf4j.node.NodeWalker.getInArray(" + source + ", " + index + ")");

            default:
                throw new IllegalStateException("unsupported indexed source container " + kind);
        }
    }

    private String sizeExpression(String source, CompiledNodeKind kind) {

        switch (kind) {
            case ARRAY_ARRAY:
                return source + ".length";

            case ARRAY_LIST:
            case ARRAY_SET:
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return source + ".size()";

            case COMPILE_TIME_UNKNOWN:
                return "org.sjf4j.node.NodeWalker.sizeInArray(" + source + ")";

            default:
                throw new IllegalStateException("unsupported source container " + kind);
        }
    }

    private String newContainerExpression(TypeMirror type, ShapePlan shape, String size) {
        switch (shape.allocation) {
            case ARRAY_LIST: return CreatorEmitter.defaultContainer(CompiledNodeKind.ARRAY_LIST, size);
            case LINKED_SET: return CreatorEmitter.defaultContainer(CompiledNodeKind.ARRAY_SET, size);
            case JSON_ARRAY: return "new org.sjf4j.JsonArray()";
            case CONCRETE: return JavaExpressions.newInstance(type.toString(), false);
            case EXTERNAL: return externalFactory(type, shape, "createArrayNode");
            default: throw new AssertionError(shape.allocation);
        }
    }

    private String newMapExpression(TypeMirror type, ShapePlan shape, String source) {
        if (shape.allocation == ShapePlan.Allocation.LINKED_MAP) {
            // ceil(size / 0.75) == (4 * size + 2) / 3, without floats or a
            // redundant +1 on exact thresholds (12, 24, 48, ... entries).
            // Use long arithmetic to avoid overflow; HashMap caps table capacity
            // at 1 << 30. Zero and small maps can use fewer than 16 buckets.
            // A custom concrete Map retains its original no-arg construction.
            return CreatorEmitter.defaultContainer(CompiledNodeKind.OBJECT_MAP,
                    "(int) java.lang.Math.min(1073741824L, (((long) " + source +
                    ".size() * 4L + 2L) / 3L))");
        }
        return JavaExpressions.newInstance(type.toString(), false);
    }

    private String newObjectExpression(TypeMirror type, ShapePlan shape) {
        switch (shape.allocation) {
            case LINKED_MAP: return CreatorEmitter.defaultContainer(CompiledNodeKind.OBJECT_MAP, "");
            case CONCRETE: return JavaExpressions.newInstance(type.toString(), false);
            case JSON_OBJECT: return "new org.sjf4j.JsonObject()";
            case EXTERNAL: return externalFactory(type, shape, "createObjectNode");
            default: throw new AssertionError(shape.allocation);
        }
    }

    private String externalFactory(TypeMirror type, ShapePlan shape, String method) {
        String expression = shape.targetReference() + "." + method + "("
                + JavaExpressions.boxedClassLiteral(types, context.typeUtils, type) + ")";
        return types.isAssignableBoxedGeneric(shape.targetAdapter.nodeType, type) ? expression : cast(type, expression);
    }

    private String cast(TypeMirror type, String expression) {
        TypeMirror concrete = types.concrete(type);
        if (types.isObject(concrete)) return expression;
        return JavaExpressions.cast(JavaExpressions.boxedType(types, concrete), expression);
    }

    private boolean isEnum(TypeMirror type) {
        TypeElement element = types.typeElement(types.concrete(type));
        return element != null && "ENUM".equals(element.getKind().name());
    }
}
