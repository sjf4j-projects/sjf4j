package org.sjf4j.processor.mapping;

import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.mapping.ConversionCompiler.Codec;
import org.sjf4j.processor.mapping.ConversionCompiler.CodecPlan;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.type.TypeMirror;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Emits statically resolved logical-value conversions without Runtime registry lookup. */
final class MapperCodecEmitter {
    private final CompilationContext context;
    private final TypeSystem types;
    private final Map<String, String> annotatedFields = new LinkedHashMap<>();

    MapperCodecEmitter(CompilationContext context) {
        this.context = context;
        this.types = context.types;
    }

    void prepare(ConversionPlan plan, GeneratedClass generated) {
        Set<ConversionCompiler.CompiledConversion> visited =
                Collections.newSetFromMap(new IdentityHashMap<>());
        for (ConversionCompiler.CompiledConversion conversion : plan.ordered()) {
            prepare(conversion, generated, visited);
        }
    }

    private void prepare(ConversionCompiler.CompiledConversion conversion, GeneratedClass generated,
                         Set<ConversionCompiler.CompiledConversion> visited) {
        if (conversion == null || !visited.add(conversion)) return;
        switch (conversion.kind()) {
            case VALUE_CODEC:
            case CODEC_ENCODE:
                prepareAnnotated(conversion.codec.source, generated);
                prepareAnnotated(conversion.codec.target, generated);
                break;
            case OPTIONAL:
            case CONTAINER:
                prepare(conversion.elementConversion(), generated, visited);
                break;
            case MAP:
                prepare(conversion.keyConversion(), generated, visited);
                prepare(conversion.valueConversion(), generated, visited);
                break;
            case STRUCTURAL:
                for (ConversionCompiler.StructuralArgument argument : conversion.arguments()) {
                    prepare(argument.conversion(), generated, visited);
                }
                for (ConversionCompiler.StructuralProperty property : conversion.properties()) {
                    prepare(property.conversion(), generated, visited);
                }
                ConversionCompiler.DynamicObjectPlan dynamic = conversion.dynamicObject();
                if (dynamic != null) {
                    prepare(dynamic.valueConversion(), generated, visited);
                    for (ConversionCompiler.DynamicProperty property : dynamic.properties()) {
                        prepare(property.conversion(), generated, visited);
                    }
                }
                break;
            default:
                break;
        }
    }

    private void prepareAnnotated(Codec codec, GeneratedClass generated) {
        if (codec == null || codec.declaration != null) return;
        TypeMirror type = codec.domain;
        String key = context.typeUtils.erasure(type).toString();
        if (annotatedFields.containsKey(key)) return;
        String field = generated.names().field(NameHints.type(type) + "ValueInfo");
        annotatedFields.put(key, field);
        generated.addField(out -> out.line("private static final org.sjf4j.value.ValueInfo " + field
                + " = org.sjf4j.value.ValueRegistry.analyzeByAnnotation(" + key + ".class);"));
    }

    /** Emits a resolved local codec conversion. Runtime delegation is selected by the compiler. */
    String emit(JavaWriter out, NameAllocator names, ConversionCompiler.CompiledConversion conversion,
                String source, boolean sourceKnownNonNull) {
        TypeMirror sourceType = conversion.sourceType();
        TypeMirror targetType = conversion.targetType();
        CodecPlan plan = conversion.codec;
        Codec sourceCodec = plan.source;
        TypeMirror rawType = plan.rawType;

        String raw = source;
        boolean rawKnownNonNull = sourceKnownNonNull || sourceType.getKind().isPrimitive();
        if (sourceCodec != null) {
            raw = names.newName("raw");
            String encode = reference(sourceCodec) + ".valueToRaw(" + source + ")";
            if (sourceCodec.declaration == null) {
                encode = cast(rawType, encode);
            }
            out.line(JavaExpressions.boxedType(types, rawType) + " " + raw + " = "
                    + (rawKnownNonNull ? encode : source + " == null ? null : " + encode) + ";");
        }

        String result = names.newName("converted");
        String expression;
        if (plan.kind == CodecPlan.Kind.DECODE) {
            expression = decode(plan.target, targetType, rawType, raw);
            if (!rawKnownNonNull) {
                expression = raw + " == null ? null : " + expression;
            }
        } else if (plan.kind == CodecPlan.Kind.REUSE_RAW) {
            expression = raw;
        } else if (plan.kind == CodecPlan.Kind.NUMBER) {
            expression = (rawKnownNonNull ? "" : raw + " == null ? null : ")
                    + "org.sjf4j.util.Numbers.to(" + raw + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ")";
        } else if (plan.kind == CodecPlan.Kind.CAST_RAW) {
            expression = cast(targetType, "(Object) " + raw);
        } else if (plan.kind == CodecPlan.Kind.ADAPT_RAW) {
            // Strict adaptation of an already encoded raw value, not a lookup
            // of the domain value's Runtime codec.
            expression = "org.sjf4j.node.NodeMapper.to(" + raw + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType)
                    + ", org.sjf4j.NodeConfig.DEFAULT)";
        } else {
            throw new AssertionError(plan.kind);
        }

        out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = " + expression + ";");
        return result;
    }

    private String reference(Codec codec) {
        return codec.declaration != null ? codec.declaration.reference()
                : annotatedFields.get(context.typeUtils.erasure(codec.domain).toString());
    }

    private String decode(Codec codec, TypeMirror targetType, TypeMirror rawType, String raw) {
        if (codec.declaration == null) return cast(targetType, reference(codec) + ".rawToValue(" + raw + ")");
        String input = raw;
        if (rawType != null && !types.isAssignable(rawType, codec.rawType)) {
            input = cast(codec.rawType, "(Object) " + raw);
        }
        return reference(codec) + ".rawToValue(" + input + ")";
    }

    private String cast(TypeMirror type, String expression) {
        return JavaExpressions.cast(JavaExpressions.boxedType(types, type), expression);
    }
}
