package org.sjf4j.processor.mapping;

import org.sjf4j.NodeKind;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.code.NameHints;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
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
                prepareAnnotated(conversion.sourceType(), generated);
                prepareAnnotated(conversion.targetType(), generated);
                break;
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

    private void prepareAnnotated(TypeMirror type, GeneratedClass generated) {
        if (!types.isNodeValue(type) || context.metadata.hasValueCodec(type)
                || types.nodeValueRawType(type) == null) return;
        String key = context.typeUtils.erasure(type).toString();
        if (annotatedFields.containsKey(key)) return;
        String field = generated.names().field(NameHints.type(type) + "ValueInfo");
        annotatedFields.put(key, field);
        generated.addField(out -> out.line("private static final org.sjf4j.value.ValueInfo " + field
                + " = org.sjf4j.value.ValueRegistry.analyzeByAnnotation(" + key + ".class);"));
    }

    /** Null return means the existing Runtime conversion owns this dynamic boundary. */
    String emit(JavaWriter out, NameAllocator names, ConversionCompiler.CompiledConversion conversion,
                String source, boolean sourceKnownNonNull) {
        TypeMirror sourceType = conversion.sourceType();
        TypeMirror targetType = conversion.targetType();
        Codec sourceCodec = codec(sourceType);
        Codec targetCodec = codec(targetType);
        if (sourceCodec == null && targetCodec == null) return null;

        TypeMirror rawType = sourceCodec == null ? types.boxed(sourceType) : sourceCodec.rawType;
        NodeKind rawKind = types.nodeKind(rawType);
        if (!rawKind.isRaw()) return null;

        Codec selected = targetCodec == null ? null : select(targetType, targetCodec, rawKind);
        // The target's JSON shape is not statically available.
        if (targetCodec != null && selected == null) return null;

        String raw = source;
        boolean rawKnownNonNull = sourceKnownNonNull || sourceType.getKind().isPrimitive();
        if (sourceCodec != null) {
            raw = names.newName("raw");
            String encode = sourceCodec.reference + ".valueToRaw(" + source + ")";
            if (sourceCodec.declaration == null) {
                encode = cast(rawType, encode);
            }
            out.line(JavaExpressions.boxedType(types, rawType) + " " + raw + " = "
                    + (rawKnownNonNull ? encode : source + " == null ? null : " + encode) + ";");
            rawKnownNonNull = false; // A codec may encode a non-null value as JSON null.
        }

        String result = names.newName("converted");
        String expression;
        if (selected != null) {
            expression = decode(selected, targetType, rawType, raw);
            if (!rawKnownNonNull && !selected.reference.equals(targetCodec.reference)) {
                expression = raw + " == null ? "
                        + decode(targetCodec, targetType, null, "null") + " : " + expression;
            }
        } else if (types.isAssignable(rawType, types.boxed(targetType))) {
            expression = raw;
        } else if (rawKind == NodeKind.VALUE_NUMBER && types.nodeKind(targetType) == NodeKind.VALUE_NUMBER) {
            expression = (rawKnownNonNull ? "" : raw + " == null ? null : ")
                    + "org.sjf4j.util.Numbers.to(" + raw + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType) + ")";
        } else if (conversion.kind() == ConversionCompiler.CompiledConversion.Kind.CODEC_ENCODE) {
            expression = cast(targetType, "(Object) " + raw);
        } else {
            // Strict adaptation of an already encoded raw value, not a lookup
            // of the domain value's Runtime codec.
            expression = "org.sjf4j.node.NodeMapper.to(" + raw + ", "
                    + JavaExpressions.boxedClassLiteral(types, context.typeUtils, targetType)
                    + ", org.sjf4j.NodeConfig.DEFAULT)";
        }

        out.line(JavaExpressions.boxedType(types, targetType) + " " + result + " = " + expression + ";");
        return result;
    }

    private Codec codec(TypeMirror type) {
        NodeKind kind = types.nodeKind(type);
        if (kind != NodeKind.OBJECT_POJO
                && !(types.isNodeValue(type) && (kind.isValueCodec() || kind == NodeKind.UNKNOWN))) {
            return null;
        }
        ValueCodecMetadata declaration = context.metadata.valueCodec(type, null);
        if (declaration != null) return declared(declaration);
        String field = annotatedFields.get(context.typeUtils.erasure(type).toString());
        TypeMirror rawType = types.nodeValueRawType(type);
        return field == null || rawType == null ? null : new Codec(rawType, null, field);
    }

    private Codec select(TypeMirror targetType, Codec defaultCodec, NodeKind shape) {
        if (shape == NodeKind.VALUE_NULL || types.nodeKind(defaultCodec.rawType) == shape) return defaultCodec;
        for (ValueCodecMetadata declaration : context.metadata.valueCodecs(targetType)) {
            if (types.nodeKind(declaration.rawType) == shape) return declared(declaration);
        }
        return null;
    }

    private Codec declared(ValueCodecMetadata declaration) {
        return new Codec(declaration.rawType, declaration,
                declaration.declaration.getEnclosingElement() + "." + declaration.declaration.getSimpleName());
    }

    private String decode(Codec codec, TypeMirror targetType, TypeMirror rawType, String raw) {
        if (codec.declaration == null) return cast(targetType, codec.reference + ".rawToValue(" + raw + ")");
        String input = raw;
        if (rawType != null && !types.isAssignable(rawType, codec.rawType)) {
            input = cast(codec.rawType, "(Object) " + raw);
        }
        String expression = codec.reference + ".rawToValue(" + input + ")";
        if (!types.isAssignable(codec.declaration.valueType, targetType)) {
            // An ancestor codec cannot promise to create the concrete subtype.
            expression = cast(targetType, expression);
        }
        return expression;
    }

    private String cast(TypeMirror type, String expression) {
        return JavaExpressions.cast(JavaExpressions.boxedType(types, type), expression);
    }

    private static final class Codec {
        final TypeMirror rawType;
        final ValueCodecMetadata declaration;
        final String reference;

        Codec(TypeMirror rawType, ValueCodecMetadata declaration, String reference) {
            this.rawType = rawType;
            this.declaration = declaration;
            this.reference = reference;
        }
    }
}
