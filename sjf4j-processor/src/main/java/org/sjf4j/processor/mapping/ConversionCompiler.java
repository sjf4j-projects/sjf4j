package org.sjf4j.processor.mapping;

import org.sjf4j.processor.discovery.ExternalNodeMetadata;
import org.sjf4j.annotation.mapping.DynamicPolicy;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.processor.creator.StandardCreatorResolver;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.property.Property;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Expands a selected {@link ConverterResolver.Conversion} into a fully
 * resolved conversion plan.
 *
 * <p>Recursive container and structural conversion is resolved here rather
 * than while Java source is being written. The emitter therefore performs
 * no semantic lookup and never mutates {@link GeneratedClass} while it is
 * being written.</p>
 */
public final class ConversionCompiler {

    private final CompilationContext context;
    private final TypeSystem types;

    private final TypeElement mapper;

    private final CreatorResolver creators;
    private final StandardCreatorResolver standardCreators;
    private final ConverterResolver converters;

    public ConversionCompiler(CompilationContext context, TypeElement mapper,
                              List<MappingPlan> plans, CompiledMetadata metadata) {
        this.context = context;
        this.types = context.types;
        this.mapper = mapper;
        this.creators = new CreatorResolver(context);
        this.standardCreators = new StandardCreatorResolver(context);
        this.converters = new ConverterResolver(context, mapper, plans, metadata);
    }

    /**
     * Compiles all selected conversions before the source emitter is created.
     * Keep identity lookup and traversal order independent: helper selection and
     * imported mapper naming depend on the original method/assignment order.
     */
    ConversionPlan compileAll(List<MappingCompiler.CompiledMethod> methods, GeneratedClass generated) {
        Map<ConverterResolver.Conversion, CompiledConversion> compiled = new IdentityHashMap<>();
        List<CompiledConversion> ordered = new ArrayList<>();
        Map<String, TypeElement> importedMappers = new LinkedHashMap<>();
        for (MappingCompiler.CompiledMethod method : methods) {
            if (method.kind() == MappingCompiler.CompiledMethod.Kind.ROOT) {
                if (!compileSelected(method.plan(), method.rootConversion(), generated,
                        compiled, ordered, importedMappers,
                        method.rootKind == MappingCompiler.CompiledMethod.RootKind.MAP_UPDATE)) return null;
                continue;
            }
            for (MappingCompiler.ConstructorArgument argument : method.constructorArguments()) {
                if (!compileValue(method.plan(), argument.value(), generated,
                        compiled, ordered, importedMappers)) return null;
            }
            for (MappingCompiler.Assignment assignment : method.assignments()) {
                if (!compileValue(method.plan(), assignment.value(), generated,
                        compiled, ordered, importedMappers)) return null;
            }
        }
        return new ConversionPlan(compiled, ordered, new ArrayList<>(importedMappers.values()));
    }

    private boolean compileValue(MappingPlan plan, MappingCompiler.Value value, GeneratedClass generated,
                                 Map<ConverterResolver.Conversion, CompiledConversion> compiled,
                                 List<CompiledConversion> ordered, Map<String, TypeElement> importedMappers) {
        return value.kind() != MappingCompiler.Value.Kind.READ ||
                compileSelected(plan, value.conversion(), generated, compiled, ordered, importedMappers, false);
    }

    private boolean compileSelected(MappingPlan plan, ConverterResolver.Conversion conversion,
                                    GeneratedClass generated,
                                    Map<ConverterResolver.Conversion, CompiledConversion> compiled,
                                    List<CompiledConversion> ordered, Map<String, TypeElement> importedMappers,
                                    boolean mapUpdate) {
        if (conversion == null) return false;
        if (compiled.containsKey(conversion)) return true;
        CompiledConversion resolved = mapUpdate
                ? compileContainer(plan, conversion.sourceType(), conversion.targetType(), generated,
                        new LinkedHashSet<>(), true)
                : compile(plan, conversion, generated);
        if (resolved == null) return false;
        compiled.put(conversion, resolved);
        ordered.add(resolved);
        inspect(resolved, importedMappers);
        return true;
    }

    private void inspect(CompiledConversion conversion, Map<String, TypeElement> importedMappers) {
        switch (conversion.kind()) {
            case METHOD:
                if (conversion.mapperType() != null) {
                    TypeElement mapper = conversion.mapperType();
                    importedMappers.putIfAbsent(mapper.getQualifiedName().toString(), mapper);
                }
                return;

            case RAW_CAST:
            case SCALAR:
            case LENIENT_SCALAR:
            case ENUM:
            case VALUE_CODEC:
            case CODEC_ENCODE:
            case ONE_OF:
                return;

            case OPTIONAL_REUSE:
                return;
            case OPTIONAL:
            case CONTAINER:
                inspect(conversion.elementConversion(), importedMappers);
                return;

            case MAP:
                inspect(conversion.keyConversion(), importedMappers);
                inspect(conversion.valueConversion(), importedMappers);
                return;

            case STRUCTURAL:
                for (ConversionCompiler.StructuralArgument argument : conversion.arguments()) {
                    inspect(argument.conversion(), importedMappers);
                }

                for (ConversionCompiler.StructuralProperty property :
                        conversion.properties()) {

                    inspect(property.conversion(), importedMappers);
                }

                ConversionCompiler.DynamicObjectPlan dynamic =
                        conversion.dynamicObject();

                if (dynamic != null) {
                    if (dynamic.valueConversion() != null) {
                        inspect(dynamic.valueConversion(), importedMappers);
                    }

                    for (ConversionCompiler.DynamicProperty property : dynamic.properties()) {
                        inspect(property.conversion(), importedMappers);
                    }
                }

                return;

            case DIRECT:
                return;

            default:
                throw new AssertionError(conversion.kind());
        }
    }

    /**
     * Compiles a previously selected conversion.
     */
    public CompiledConversion compile(MappingPlan plan, ConverterResolver.Conversion conversion,
                                      GeneratedClass generated) {
        return compile(plan, conversion, generated, new LinkedHashSet<>());
    }

    private CompiledConversion compile(MappingPlan plan, ConverterResolver.Conversion conversion,
                                       GeneratedClass generated, Set<String> stack) {
        if (conversion == null) return null;

        switch (conversion.kind()) {
            case DIRECT:
                return CompiledConversion.direct(conversion.sourceType(), conversion.targetType());

            case METHOD:
                return CompiledConversion.method(conversion.sourceType(), conversion.targetType(),
                        conversion.method(), conversion.mapperType());

            case RAW_CAST:
                return CompiledConversion.rawCast(conversion.sourceType(), conversion.targetType());

            case SCALAR:
                if (isEnum(conversion.sourceType()) && isEnum(conversion.targetType())) {
                    return compileEnum(plan, conversion.sourceType(), conversion.targetType(), generated);
                }
                // Only runtime-unknown scalar leaves participate in lenient
                // coercion; known Java types keep their compiled conversions.
                if (types.nodeKind(conversion.sourceType()) == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                        && plan.policy().dynamics == DynamicPolicy.LENIENT) {
                    return CompiledConversion.scalar(CompiledConversion.Kind.LENIENT_SCALAR,
                            conversion.sourceType(), conversion.targetType(),
                            new ScalarPlan(ScalarPlan.Kind.LENIENT, context.metadata.externalNode(conversion.sourceType())));
                }
                return CompiledConversion.scalar(CompiledConversion.Kind.SCALAR,
                        conversion.sourceType(), conversion.targetType(),
                        compileScalar(conversion.sourceType(), conversion.targetType()));

            case VALUE_CODEC:
                return compileCodec(conversion.sourceType(), conversion.targetType(), false);

            case CODEC_ENCODE:
                return compileCodec(conversion.sourceType(), conversion.targetType(), true);

            case ONE_OF:
                /*
                 * OneOf dispatch stays a leaf strategy. Its runtime-shape /
                 * discriminator dispatch can be emitted without discovering
                 * further Java structure.
                 */
                return CompiledConversion.oneOf(conversion.sourceType(), conversion.targetType());

            case OPTIONAL_REUSE:
                return CompiledConversion.simple(CompiledConversion.Kind.OPTIONAL_REUSE,
                        conversion.sourceType(), conversion.targetType());

            case OPTIONAL:
                return compileOptional(plan, conversion, generated, stack);

            case CONTAINER:
                return compileContainer(plan, conversion.sourceType(), conversion.targetType(), generated, stack, false);

            case STRUCTURAL:
                return compileStructural(plan, conversion.sourceType(), conversion.targetType(), generated, stack);

            default:
                throw new AssertionError(conversion.kind());
        }
    }

    /** Compiles one wrapper layer using the existing recursive conversion graph. */
    private CompiledConversion compileOptional(MappingPlan plan, ConverterResolver.Conversion conversion,
                                               GeneratedClass generated, Set<String> stack) {
        TypeMirror source = conversion.sourceType();
        TypeMirror target = conversion.targetType();
        TypeMirror sourceContent = types.nodeKind(source).isOptional() ? types.optionalReadType(source) : source;
        TypeMirror targetContent = types.nodeKind(target).isOptional() ? types.optionalWriteType(target) : target;
        if (targetContent == null) {
            error(plan.method(), generated, "Optional target content type is not writable: " + target);
            return null;
        }
        String key = structuralKey(source, target);
        if (!stack.add(key)) {
            error(plan.method(), generated, "recursive Optional conversion " + key);
            return null;
        }
        try {
            CompiledConversion child = compileNested(plan, types.boxed(sourceContent),
                    types.boxed(targetContent), generated, stack);
            return child == null ? null : CompiledConversion.optional(source, target,
                    sourceContent, targetContent, child);
        } finally {
            stack.remove(key);
        }
    }

    /** Select the existing scalar fast path before emitting Java. */
    private ScalarPlan compileScalar(TypeMirror source, TypeMirror target) {
        TypeMirror boxedSource = types.boxed(source);
        TypeMirror boxedTarget = types.boxed(target);
        String sourceName = JavaExpressions.boxedRawType(types, context.typeUtils, boxedSource);
        String targetName = JavaExpressions.boxedRawType(types, context.typeUtils, boxedTarget);
        CompiledNodeKind sourceKind = types.nodeKind(boxedSource);
        CompiledNodeKind targetKind = types.nodeKind(boxedTarget);
        ExternalNodeMetadata targetAdapter = targetKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                ? context.metadata.externalNode(boxedTarget) : null;
        if (targetAdapter != null && sourceKind != CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
            ScalarPlan.Kind kind = isEnum(types.concrete(boxedSource)) ? ScalarPlan.Kind.EXTERNAL_CREATE_ENUM
                    : "java.lang.Character".equals(sourceName) ? ScalarPlan.Kind.EXTERNAL_CREATE_CHAR
                    : ScalarPlan.Kind.EXTERNAL_CREATE;
            return new ScalarPlan(kind, targetAdapter);
        }
        ExternalNodeMetadata sourceAdapter = sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                ? context.metadata.externalNode(boxedSource) : null;
        if (sourceAdapter != null && !targetKind.isValueCodec()) {
            if (targetKind.isNumber()) return new ScalarPlan(ScalarPlan.Kind.EXTERNAL_NUMBER, sourceAdapter);
            if (targetKind.isBoolean()) return new ScalarPlan(ScalarPlan.Kind.EXTERNAL_BOOLEAN, sourceAdapter);
            if (targetKind.isString()) return new ScalarPlan(ScalarPlan.Kind.EXTERNAL_STRING, sourceAdapter);
        }
        if (types.nodeKind(source) == CompiledNodeKind.COMPILE_TIME_UNKNOWN) return new ScalarPlan(ScalarPlan.Kind.RUNTIME);
        if (isNumber(sourceName) && isNumber(targetName)) return new ScalarPlan(ScalarPlan.Kind.NUMBER);
        if ("java.lang.String".equals(targetName) && "java.lang.Character".equals(sourceName))
            return new ScalarPlan(ScalarPlan.Kind.CHAR_TO_STRING);
        if ("java.lang.String".equals(targetName) && isEnum(types.concrete(boxedSource)))
            return new ScalarPlan(ScalarPlan.Kind.ENUM_TO_STRING);
        if ("java.lang.String".equals(sourceName) && "java.lang.Character".equals(targetName))
            return new ScalarPlan(ScalarPlan.Kind.STRING_TO_CHAR);
        if ("java.lang.String".equals(sourceName) && isEnum(types.concrete(boxedTarget)))
            return new ScalarPlan(ScalarPlan.Kind.STRING_TO_ENUM);
        if ("java.lang.Boolean".equals(sourceName) && "java.lang.Boolean".equals(targetName))
            return new ScalarPlan(ScalarPlan.Kind.REUSE);
        return new ScalarPlan(ScalarPlan.Kind.RUNTIME);
    }

    private boolean isNumber(String name) {
        return "java.lang.Byte".equals(name) ||
                "java.lang.Short".equals(name) ||
                "java.lang.Integer".equals(name) ||
                "java.lang.Long".equals(name) ||
                "java.lang.Float".equals(name) ||
                "java.lang.Double".equals(name) ||
                "java.math.BigInteger".equals(name) ||
                "java.math.BigDecimal".equals(name) ||
                "java.lang.Number".equals(name);
    }

    /** Resolve the local codecs and raw adaptation or the precise Runtime delegation. */
    private CompiledConversion compileCodec(TypeMirror source, TypeMirror target, boolean encode) {
        Codec sourceCodec = codec(source);
        Codec targetCodec = codec(target);
        TypeMirror rawType = sourceCodec == null ? types.boxed(source) : sourceCodec.rawType;
        CompiledNodeKind rawKind = types.nodeKind(rawType);
        Codec selected = targetCodec == null || !rawKind.isRaw() ? null : selectCodec(target, targetCodec, rawKind);
        CodecPlan.Kind strategy;
        if ((sourceCodec == null && targetCodec == null) || !rawKind.isRaw()
                || (targetCodec != null && selected == null)) {
            strategy = encode ? CodecPlan.Kind.RUNTIME_RAW : CodecPlan.Kind.RUNTIME_VALUE;
        } else if (selected != null) {
            strategy = CodecPlan.Kind.DECODE;
        } else if (types.isAssignable(rawType, types.boxed(target))) {
            strategy = CodecPlan.Kind.REUSE_RAW;
        } else if (rawKind == CompiledNodeKind.VALUE_NUMBER && types.nodeKind(target) == CompiledNodeKind.VALUE_NUMBER) {
            strategy = CodecPlan.Kind.NUMBER;
        } else {
            strategy = encode ? CodecPlan.Kind.CAST_RAW : CodecPlan.Kind.ADAPT_RAW;
        }
        // Preserve annotation metadata preparation even when conversion delegates.
        CodecPlan codec = new CodecPlan(strategy, sourceCodec, selected == null ? targetCodec : selected, rawType);
        return CompiledConversion.codec(encode ? CompiledConversion.Kind.CODEC_ENCODE
                : CompiledConversion.Kind.VALUE_CODEC, source, target, codec);
    }

    private Codec codec(TypeMirror type) {
        if (!types.nodeKind(type).isValueCodec()) return null;
        ValueCodecMetadata declaration = context.metadata.valueCodec(type, null);
        if (declaration != null) return new Codec(type, declaration.rawType, declaration);
        if (!context.annotations.hasNodeValue(type) || context.metadata.hasFieldCodec(type)) return null;
        TypeMirror rawType = context.metadata.codecRawType(type, null);
        return rawType == null ? null : new Codec(type, rawType, null);
    }

    private Codec selectCodec(TypeMirror type, Codec preferred, CompiledNodeKind shape) {
        if (preferred.declaration == null) {
            return types.nodeKind(preferred.rawType) == shape ? preferred : null;
        }
        ValueCodecMetadata selected = context.metadata.valueCodecForRead(type, shape.jsonType());
        return selected == null ? null : new Codec(type, selected.rawType, selected);
    }

    /*
     * --------------------------------------------------------------
     * Enum -> Enum
     * --------------------------------------------------------------
     */

    private CompiledConversion compileEnum(MappingPlan plan, TypeMirror sourceType,
                                           TypeMirror targetType, GeneratedClass generated) {
        TypeElement sourceEnum = types.typeElement(sourceType);
        TypeElement targetEnum = types.typeElement(targetType);

        Set<String> targetNames = new LinkedHashSet<>();
        for (Element element : targetEnum.getEnclosedElements()) {
            if (element.getKind() == ElementKind.ENUM_CONSTANT) {
                targetNames.add(element.getSimpleName().toString());
            }
        }

        List<String> sourceNames = new ArrayList<>();
        for (Element element : sourceEnum.getEnclosedElements()) {
            if (element.getKind() != ElementKind.ENUM_CONSTANT) continue;

            String name = element.getSimpleName().toString();
            if (!targetNames.contains(name)) {
                error(plan.method(), generated, "enum constant '" + name + "' in " + sourceType
                        + " has no same-name constant in " + targetType
                        + "; provide an explicit mapper method");
                return null;
            }
            sourceNames.add(name);
        }

        return CompiledConversion.enumMapping(sourceType, targetType, sourceNames);
    }

    private boolean isEnum(TypeMirror type) {
        TypeElement element = types.typeElement(type);
        return element != null && element.getKind() == ElementKind.ENUM;
    }

    /*
     * --------------------------------------------------------------
     * Container
     * --------------------------------------------------------------
     */

    private CompiledConversion compileContainer(MappingPlan plan, TypeMirror sourceType,
                                                TypeMirror targetType, GeneratedClass generated,
                                                Set<String> stack, boolean mapUpdate) {
        CompiledNodeKind sourceKind = types.nodeKind(sourceType);
        CompiledNodeKind targetKind = types.nodeKind(targetType);
        ShapePlan.Allocation allocation = mapUpdate ? ShapePlan.Allocation.EXISTING
                : allocation(plan, targetType, targetKind, generated);
        if (allocation == null) return null;

        /*
         * Map -> Map is a key/value container conversion.
         */
        if (sourceKind == CompiledNodeKind.OBJECT_MAP && targetKind == CompiledNodeKind.OBJECT_MAP) {
            TypeMirror sourceKey = types.mapReadKeyType(sourceType);
            TypeMirror sourceValue = types.mapReadValueType(sourceType);
            TypeMirror targetKey = types.mapWriteKeyType(targetType);
            TypeMirror targetValue = types.mapWriteValueType(targetType);

            if (sourceKey == null || sourceValue == null) {
                error(plan.method(), generated, "source Map key/value type is not readable: " + sourceType);
                return null;
            }

            if (targetKey == null || targetValue == null) {
                error(plan.method(), generated, "target Map key/value type is not writable: " + targetType);
                return null;
            }

            ConverterResolver.Conversion keyConversion =
                    converters.resolve(plan, null, sourceKey, targetKey, generated);

            if (keyConversion == null) return null;

            ConverterResolver.Conversion valueConversion =
                    converters.resolve(plan, null, sourceValue, targetValue, generated);

            if (valueConversion == null) return null;

            CompiledConversion key = compile(plan, keyConversion, generated, stack);

            if (key == null) return null;

            CompiledConversion value = compile(plan, valueConversion, generated, stack);

            if (value == null) return null;

            return CompiledConversion.map(sourceType, targetType, sourceKey, sourceValue,
                    targetKey, targetValue, key, value,
                    collectionPlan(sourceType, targetType, sourceKind, targetKind, allocation,
                            types.isCompileTimeUnknown(sourceKey) && types.isCompileTimeUnknown(sourceValue)));
        }

        TypeMirror sourceElement = sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                ? context.access.resolveIndex(sourceType).readType() : types.readElementType(sourceType);

        if (sourceElement == null) {
            error(plan.method(), generated, "source container element type is not readable: " + sourceType);
            return null;
        }

        TypeMirror targetElement;
        if (targetKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
            NodeAccess access = context.access.resolveIndex(targetType);
            targetElement = access != null && access.kind() == NodeAccess.Kind.EXTERNAL
                    ? access.writeType() : null;
        } else {
            targetElement = types.writeElementType(targetType);
        }

        if (targetElement == null) {
            error(plan.method(), generated, "target container element type is not writable: " + targetType);
            return null;
        }

        ConverterResolver.Conversion elementConversion =
                converters.resolve(plan, null, sourceElement, targetElement, generated);

        if (elementConversion == null) return null;

        CompiledConversion element = compile(plan, elementConversion, generated, stack);

        if (element == null) return null;

        return CompiledConversion.container(sourceType, targetType, sourceElement, targetElement, element,
                collectionPlan(sourceType, targetType, sourceKind, targetKind, allocation, false));
    }

    /*
     * --------------------------------------------------------------
     * Structural
     * --------------------------------------------------------------
     */

    private CompiledConversion compileStructural(MappingPlan parentPlan, TypeMirror sourceType,
                                                 TypeMirror targetType, GeneratedClass generated,
                                                 Set<String> stack) {
        sourceType = types.concrete(sourceType);
        targetType = types.concrete(targetType);
        String key = structuralKey(sourceType, targetType);

        /*
         * A recursive structural pair without an explicit mapper method would
         * otherwise expand forever. Recursive models should expose a mapper
         * method for the recursive edge; ConverterResolver will then select
         * METHOD before STRUCTURAL.
         */
        if (!stack.add(key)) {
            error(parentPlan.method(), generated, "recursive structural mapping " + sourceType +
                    " -> " + targetType + " requires an explicit mapper method");
            return null;
        }

        try {
            CompiledNodeKind sourceKind = types.nodeKind(sourceType);
            CompiledNodeKind targetKind = types.nodeKind(targetType);

            /*
             * JOJO is a hybrid target: declared properties are compiled like a
             * POJO and the unconsumed source object members are copied into its
             * dynamic namespace.
             */
            if (targetKind == CompiledNodeKind.OBJECT_JOJO) return compileToTypedObject(parentPlan, sourceType, targetType, generated, stack);

            /*
             * Dynamic/open object source -> dynamic target. Runtime Object is
             * included deliberately; only that source kind needs runtime OBNT
             * dispatch through Nodes.
             */
            boolean dynamicTarget = isDynamicObjectTarget(targetKind) || context.metadata.externalNode(targetType) != null;
            if (isDynamicObjectSource(sourceKind) && dynamicTarget) return compileDynamicObject(parentPlan, sourceType, targetType, generated, stack);

            /*
             * Plain Java properties -> Map / JsonObject.
             */
            if (isPojoLike(sourceKind) && dynamicTarget) return compilePojoToDynamic(parentPlan, sourceType, targetType, generated, stack);

            /*
             * Any statically/dynamically readable object -> ordinary typed
             * object. COMPILE_TIME_UNKNOWN is resolved through NodeAccess using
             * Nodes.getInObject at generated-code runtime.
             */
            if (isTypedObject(targetKind)) return compileToTypedObject(parentPlan, sourceType, targetType, generated, stack);

            error(parentPlan.method(), generated,
                    "unsupported structural mapping " + sourceType + " -> " + targetType);
            return null;

        } finally {
            stack.remove(key);
        }
    }

    /*
     * --------------------------------------------------------------
     * Structural: Typed Target
     * --------------------------------------------------------------
     */

    private CompiledConversion compileToTypedObject(MappingPlan parentPlan, TypeMirror sourceType,
                                                    TypeMirror targetType, GeneratedClass generated,
                                                    Set<String> stack) {
        MappingPlan nestedPlan = nestedPlan(parentPlan, targetType);
        CreatorPlan creation = creators.resolve(mapper, nestedPlan, generated);

        if (creation == null || !creators.validateInvocation(creation, Collections.emptyList(),
                parentPlan.method(), generated)) return null;

        TypeMirror workingTarget = creation.targetType();
        List<StructuralArgument> arguments = new ArrayList<>();
        Set<String> consumed = new LinkedHashSet<>();

        /*
         * Constructor / record arguments.
         */
        if (creation.kind() == CreatorPlan.Kind.CONSTRUCTOR) {
            ExecutableElement constructor = creation.executable();
            List<? extends VariableElement> parameters = constructor.getParameters();
            List<? extends TypeMirror> parameterTypes = creation.parameterTypes();

            for (int i = 0; i < parameters.size(); i++) {
                VariableElement parameter = parameters.get(i);
                String name = context.annotations.propertyName(parameter, parameter.getSimpleName().toString());
                NodeAccess source = context.access.resolveName(sourceType, name);

                if (source == null || !source.readable()) {
                    error(parentPlan.method(), generated,
                            "cannot resolve source property '" + name + "' for constructor of " + workingTarget);

                    return null;
                }

                TypeMirror argumentType = parameterTypes.get(i);
                CompiledConversion conversion =
                        compileNested(parentPlan, source.readType(), argumentType, generated, stack);

                if (conversion == null) return null;

                arguments.add(new StructuralArgument(name, source, argumentType, conversion));
                consumed.add(name);
            }
        }

        List<StructuralProperty> properties = new ArrayList<>();
        Map<String, Property> targetProperties = context.properties.resolve(workingTarget);

        for (Property property : targetProperties.values()) {

            if (!property.settable()) continue;

            String name = property.name();

            if (consumed.contains(name)) continue;

            NodeAccess source = context.access.resolveName(sourceType, name);

            if (source == null || !source.readable()) {

                /*
                 * Structural auto mapping ignores unmatched source properties.
                 */
                continue;
            }

            NodeAccess target = context.access.resolveName(workingTarget, name);

            if (target == null || !target.writable()) {

                continue;
            }

            CompiledConversion conversion =
                    compileNested(parentPlan, source.readType(), target.writeType(), generated, stack);

            if (conversion == null) return null;

            properties.add(new StructuralProperty(name, source, target, conversion,
                    parentPlan.policy().nulls == org.sjf4j.annotation.mapping.NullValuePolicy.IGNORE));
        }

        DynamicObjectPlan dynamicObject = types.nodeKind(workingTarget) == CompiledNodeKind.OBJECT_JOJO
                ? compileJojoRemainder(parentPlan, sourceType, targetProperties.keySet(), generated, stack)
                : null;

        return CompiledConversion.structural(sourceType, targetType, workingTarget, creation,
                arguments, properties, dynamicObject,
                objectPlan(sourceType, workingTarget, ShapePlan.Allocation.CREATOR));
    }

    /*
     * --------------------------------------------------------------
     * Structural: POJO to Dynamic Object
     * --------------------------------------------------------------
     */

    private CompiledConversion compilePojoToDynamic(MappingPlan plan, TypeMirror sourceType,
                                                    TypeMirror targetType, GeneratedClass generated,
                                                    Set<String> stack) {
        ShapePlan.Allocation allocation = allocation(plan, targetType, types.nodeKind(targetType), generated);
        if (allocation == null) return null;
        TypeMirror targetValue = dynamicObjectWriteType(targetType);

        if (targetValue == null) {
            error(plan.method(), generated, "target object type is not writable: " + targetType);

            return null;
        }

        List<DynamicProperty> properties = new ArrayList<>();
        Map<String, Property> sourceProperties = context.properties.resolve(sourceType);

        for (Property property : sourceProperties.values()) {

            if (!property.gettable()) continue;

            String name = property.name();
            NodeAccess source = context.access.resolveName(sourceType, name);

            if (source == null || !source.readable()) {

                continue;
            }

            CompiledConversion conversion = compileNested(plan, source.readType(), targetValue, generated, stack);

            if (conversion == null) return null;

            properties.add(new DynamicProperty(name, source, conversion));
        }

        return CompiledConversion.structural(sourceType, targetType, targetType, null, null, null,
                new DynamicObjectPlan(DynamicObjectPlan.Kind.STATIC_PROPERTIES, types.nodeKind(sourceType),
                        targetValue, properties, null, Collections.<String>emptySet()),
                objectPlan(sourceType, targetType, allocation));
    }

    /*
     * --------------------------------------------------------------
     * Structural: Dynamic to Dynamic
     * --------------------------------------------------------------
     */

    private CompiledConversion compileDynamicObject(MappingPlan plan, TypeMirror sourceType,
                                                    TypeMirror targetType, GeneratedClass generated,
                                                    Set<String> stack) {
        if (context.metadata.externalNode(targetType) != null && types.nodeKind(sourceType) == CompiledNodeKind.OBJECT_MAP) {
            TypeMirror key = types.mapReadKeyType(sourceType);
            if (key == null || !types.isObject(key) && !types.isAssignableBoxedGeneric(key,
                    context.elements.getTypeElement("java.lang.String").asType())) {
                error(plan.method(), generated, "ExternalNode object mapping requires String keys: " + sourceType);
                return null;
            }
        }
        ShapePlan.Allocation allocation = allocation(plan, targetType, types.nodeKind(targetType), generated);
        if (allocation == null) return null;
        TypeMirror sourceValue = dynamicObjectReadType(sourceType);
        TypeMirror targetValue = dynamicObjectWriteType(targetType);

        if (sourceValue == null || targetValue == null) {
            error(plan.method(), generated,
                    "cannot resolve dynamic object value type for " + sourceType + " -> " + targetType);

            return null;
        }

        CompiledConversion valueConversion = compileNested(plan, sourceValue, targetValue, generated, stack);

        if (valueConversion == null) return null;

        return CompiledConversion.structural(sourceType, targetType, targetType, null, null, null,
                new DynamicObjectPlan(dynamicKind(sourceType, false), types.nodeKind(sourceType),
                        targetValue, null, valueConversion, Collections.<String>emptySet()),
                objectPlan(sourceType, targetType, allocation));
    }

    /*
     * --------------------------------------------------------------
     * Structural: JOJO Dynamic Remainder
     * --------------------------------------------------------------
     */

    private DynamicObjectPlan compileJojoRemainder(MappingPlan plan, TypeMirror sourceType,
                                                   Set<String> excludedNames, GeneratedClass generated,
                                                   Set<String> stack) {
        CompiledNodeKind sourceKind = types.nodeKind(sourceType);

        switch (sourceKind) {
            case OBJECT_MAP:
            case OBJECT_JSON_OBJECT:
            case OBJECT_JOJO:
            case COMPILE_TIME_UNKNOWN:
                break;

            default:
                return null;
        }

        TypeMirror sourceValue = dynamicObjectReadType(sourceType);

        if (sourceValue == null) return null;

        CompiledConversion valueConversion =
                compileNested(plan, sourceValue, types.objectType(), generated, stack);

        if (valueConversion == null) return null;

        return new DynamicObjectPlan(dynamicKind(sourceType, true), sourceKind,
                types.objectType(), null, valueConversion, excludedNames);
    }

    private DynamicObjectPlan.Kind dynamicKind(TypeMirror sourceType, boolean remainder) {
        CompiledNodeKind kind = types.nodeKind(sourceType);
        if (remainder && kind == CompiledNodeKind.OBJECT_JOJO) return DynamicObjectPlan.Kind.DYNAMIC_MEMBERS;

        switch (kind) {
            case OBJECT_MAP:
            case OBJECT_JSON_OBJECT:
            case OBJECT_JOJO:
                return DynamicObjectPlan.Kind.ENTRIES;

            case COMPILE_TIME_UNKNOWN:
                return DynamicObjectPlan.Kind.RUNTIME_ENTRIES;

            default:
                throw new IllegalStateException("unsupported dynamic object source " + sourceType);
        }
    }

    /*
     * --------------------------------------------------------------
     * Nested Conversion
     * --------------------------------------------------------------
     */

    private CompiledConversion compileNested(MappingPlan plan, TypeMirror sourceType,
                                             TypeMirror targetType, GeneratedClass generated,
                                             Set<String> stack) {
        ConverterResolver.Conversion selected = converters.resolve(plan, null, sourceType, targetType, generated);

        if (selected == null) return null;

        return compile(plan, selected, generated, stack);
    }

    /*
     * --------------------------------------------------------------
     * Dynamic Object Type
     * --------------------------------------------------------------
     */

    private TypeMirror dynamicObjectReadType(TypeMirror type) {
        NodeAccess access = context.access.resolveDynamicName(type);
        return access == null ? null : access.readType();
    }

    private TypeMirror dynamicObjectWriteType(TypeMirror type) {
        NodeAccess access = context.access.resolveDynamicName(type);
        // A dynamic runtime source can be traversed, but an unknown target
        // cannot be constructed without a statically selected adapter.
        return access == null || access.kind() == NodeAccess.Kind.DYNAMIC ? null : access.writeType();
    }

    /*
     * --------------------------------------------------------------
     * Nested Plan
     * --------------------------------------------------------------
     */

    private MappingPlan nestedPlan(MappingPlan parent, TypeMirror targetType) {
        return new MappingPlan(parent.method(), parent.methodType(), MappingPlan.Kind.CREATE,
                targetType, null, parent.sources(), parent.sourceTypes(),
                Collections.<MappingPlan.Rule>emptyList(), parent.policy());
    }

    /*
     * --------------------------------------------------------------
     * Kind Helpers
     * --------------------------------------------------------------
     */

    private ShapePlan collectionPlan(TypeMirror source, TypeMirror target, CompiledNodeKind sourceKind,
                                     CompiledNodeKind targetKind, ShapePlan.Allocation allocation, boolean rawMapEntries) {
        ExternalNodeMetadata sourceAdapter = sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                ? context.metadata.externalNode(source) : null;
        ExternalNodeMetadata targetAdapter = context.metadata.externalNode(target);
        NodeAccess index = sourceAdapter == null ? null : context.access.resolveIndex(source);
        return new ShapePlan(sourceKind, targetKind, sourceAdapter, targetAdapter, index,
                allocation, rawMapEntries);
    }

    private ShapePlan objectPlan(TypeMirror source, TypeMirror workingTarget, ShapePlan.Allocation allocation) {
        CompiledNodeKind sourceKind = types.nodeKind(source);
        CompiledNodeKind targetKind = types.nodeKind(workingTarget);
        return new ShapePlan(sourceKind, targetKind,
                sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN ? context.metadata.externalNode(source) : null,
                context.metadata.externalNode(workingTarget), null,
                allocation, false);
    }

    private ShapePlan.Allocation allocation(MappingPlan plan, TypeMirror target,
                                            CompiledNodeKind kind, GeneratedClass generated) {
        switch (kind) {
            case ARRAY_ARRAY: return ShapePlan.Allocation.ARRAY;
            case ARRAY_LIST:
                if (isInterfaceOrAbstract(target)) {
                    return defaultAllocation(plan, target, kind, ShapePlan.Allocation.ARRAY_LIST, generated);
                }
                break;
            case ARRAY_SET:
                if (isInterfaceOrAbstract(target)) {
                    return defaultAllocation(plan, target, kind, ShapePlan.Allocation.LINKED_SET, generated);
                }
                break;
            case OBJECT_MAP:
                if (isInterfaceOrAbstract(target)) {
                    return defaultAllocation(plan, target, kind, ShapePlan.Allocation.LINKED_MAP, generated);
                }
                break;
            case ARRAY_JSON_ARRAY: return ShapePlan.Allocation.JSON_ARRAY;
            case OBJECT_JSON_OBJECT: return ShapePlan.Allocation.JSON_OBJECT;
            case ARRAY_JAJO: break;
            case COMPILE_TIME_UNKNOWN:
                if (context.metadata.externalNode(target) != null) return ShapePlan.Allocation.EXTERNAL;
                error(plan.method(), generated, "cannot construct unknown target type " + target);
                return null;
            default: throw new AssertionError(kind);
        }
        CreatorPlan creator = standardCreators.resolveNoArgs(target,
                problem -> error(plan.method(), generated, "target container type " + target + " " + problem));
        if (creator == null) return null;
        String problem = standardCreators.invocationProblem(creator, Collections.emptyList());
        if (problem != null) {
            error(plan.method(), generated, "target container type " + target + " " + problem);
            return null;
        }
        return ShapePlan.Allocation.CONCRETE;
    }

    private ShapePlan.Allocation defaultAllocation(MappingPlan plan, TypeMirror target, CompiledNodeKind kind,
                                                    ShapePlan.Allocation allocation, GeneratedClass generated) {
        TypeMirror implementationType = standardCreators.defaultContainerType(kind);
        if (!types.isAssignableErasure(implementationType, target)) {
            error(plan.method(), generated, "default container implementation " + context.typeUtils.erasure(implementationType)
                    + " is not assignable to target type " + target);
            return null;
        }
        return allocation;
    }

    private boolean isInterfaceOrAbstract(TypeMirror type) {
        TypeElement element = types.typeElement(types.concrete(type));
        return element == null || element.getKind().isInterface()
                || element.getModifiers().contains(Modifier.ABSTRACT);
    }

    private boolean isPojoLike(CompiledNodeKind kind) {
        return kind == CompiledNodeKind.OBJECT_POJO;
    }

    private boolean isTypedObject(CompiledNodeKind kind) {
        return kind == CompiledNodeKind.OBJECT_POJO || kind == CompiledNodeKind.OBJECT_JOJO;
    }

    private boolean isDynamicObjectSource(CompiledNodeKind kind) {
        return kind == CompiledNodeKind.OBJECT_MAP ||
                kind == CompiledNodeKind.OBJECT_JSON_OBJECT ||
                kind == CompiledNodeKind.OBJECT_JOJO ||
                kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN;
    }

    private boolean isDynamicObjectTarget(CompiledNodeKind kind) {
        return kind == CompiledNodeKind.OBJECT_MAP || kind == CompiledNodeKind.OBJECT_JSON_OBJECT;
    }

    private String structuralKey(TypeMirror source, TypeMirror target) {
        return source.toString() + " -> " + target.toString();
    }

    /*
     * --------------------------------------------------------------
     * Diagnostics
     * --------------------------------------------------------------
     */

    private void error(Element element, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(element, generated.originName() + ": " + message);
    }

    /*
     * --------------------------------------------------------------
     * Compiled Conversion
     * --------------------------------------------------------------
     */

    static final class ScalarPlan {
        enum Kind {
            EXTERNAL_CREATE, EXTERNAL_CREATE_ENUM, EXTERNAL_CREATE_CHAR,
            EXTERNAL_NUMBER, EXTERNAL_BOOLEAN, EXTERNAL_STRING, LENIENT,
            NUMBER, CHAR_TO_STRING, ENUM_TO_STRING, STRING_TO_CHAR, STRING_TO_ENUM, REUSE, RUNTIME
        }

        final Kind kind;
        final ExternalNodeMetadata adapter;

        ScalarPlan(Kind kind) {
            this(kind, null);
        }

        ScalarPlan(Kind kind, ExternalNodeMetadata adapter) {
            this.kind = kind;
            this.adapter = adapter;
        }
    }

    static final class Codec {
        final TypeMirror domain;
        final TypeMirror rawType;
        final ValueCodecMetadata declaration;

        Codec(TypeMirror domain, TypeMirror rawType, ValueCodecMetadata declaration) {
            this.domain = domain;
            this.rawType = rawType;
            this.declaration = declaration;
        }
    }

    static final class CodecPlan {
        enum Kind { DECODE, REUSE_RAW, NUMBER, CAST_RAW, ADAPT_RAW, RUNTIME_VALUE, RUNTIME_RAW }

        final Kind kind;
        final Codec source;
        final Codec target;
        final TypeMirror rawType;

        CodecPlan(Kind kind, Codec source, Codec target, TypeMirror rawType) {
            this.kind = kind;
            this.source = source;
            this.target = target;
            this.rawType = rawType;
        }
    }

    /** Resolved collection/object shape and construction; never emitted as a runtime object. */
    static final class ShapePlan {
        enum Allocation { CREATOR, EXISTING, ARRAY, ARRAY_LIST, LINKED_SET, LINKED_MAP, JSON_ARRAY, JSON_OBJECT, CONCRETE, EXTERNAL }

        final CompiledNodeKind sourceKind;
        final CompiledNodeKind targetKind;
        final ExternalNodeMetadata sourceAdapter;
        final ExternalNodeMetadata targetAdapter;
        final NodeAccess index;
        final Allocation allocation;
        final boolean rawMapEntries;

        ShapePlan(CompiledNodeKind sourceKind, CompiledNodeKind targetKind, ExternalNodeMetadata sourceAdapter,
                  ExternalNodeMetadata targetAdapter, NodeAccess index, Allocation allocation, boolean rawMapEntries) {
            this.sourceKind = sourceKind;
            this.targetKind = targetKind;
            this.sourceAdapter = sourceAdapter;
            this.targetAdapter = targetAdapter;
            this.index = index;
            this.allocation = allocation;
            this.rawMapEntries = rawMapEntries;
        }

        String sourceReference() {
            return sourceAdapter == null ? null : sourceAdapter.reference();
        }

        String targetReference() {
            return targetAdapter == null ? null : targetAdapter.reference();
        }
    }

    static final class CompiledConversion {

        enum Kind {
            DIRECT,
            METHOD,
            RAW_CAST,
            SCALAR,
            LENIENT_SCALAR,
            ENUM,
            VALUE_CODEC,
            CODEC_ENCODE,
            ONE_OF,
            OPTIONAL,
            OPTIONAL_REUSE,
            CONTAINER,
            MAP,
            STRUCTURAL
        }

        private final Kind kind;
        final ScalarPlan scalar;
        final CodecPlan codec;
        final ShapePlan shape;

        private final TypeMirror sourceType;
        private final TypeMirror targetType;

        /** ENUM: names verified against the target enum. */
        private final List<String> enumNames;

        /*
         * METHOD
         */
        private final ExecutableElement method;
        private final TypeElement mapperType;

        /*
         * CONTAINER / OPTIONAL
         */
        private final TypeMirror sourceElementType;
        private final TypeMirror targetElementType;
        private final CompiledConversion elementConversion;

        /*
         * MAP
         */
        private final TypeMirror sourceKeyType;
        private final TypeMirror sourceValueType;
        private final TypeMirror targetKeyType;
        private final TypeMirror targetValueType;

        private final CompiledConversion keyConversion;
        private final CompiledConversion valueConversion;

        /*
         * STRUCTURAL
         */
        private final TypeMirror workingTargetType;
        private final CreatorPlan creation;

        private final List<StructuralArgument> arguments;
        private final List<StructuralProperty> properties;

        private final DynamicObjectPlan dynamicObject;

        private CompiledConversion(Kind kind, TypeMirror sourceType, TypeMirror targetType,
                                   ExecutableElement method, TypeElement mapperType,
                                   TypeMirror sourceElementType, TypeMirror targetElementType,
                                   CompiledConversion elementConversion, TypeMirror sourceKeyType,
                                   TypeMirror sourceValueType, TypeMirror targetKeyType,
                                   TypeMirror targetValueType, CompiledConversion keyConversion,
                                   CompiledConversion valueConversion, TypeMirror workingTargetType,
                                   CreatorPlan creation, List<StructuralArgument> arguments,
                                   List<StructuralProperty> properties, DynamicObjectPlan dynamicObject,
                                   List<String> enumNames, ScalarPlan scalar, CodecPlan codec, ShapePlan shape) {

            this.kind = kind;

            this.sourceType = sourceType;
            this.targetType = targetType;
            this.enumNames = immutable(enumNames);
            this.scalar = scalar;
            this.codec = codec;
            this.shape = shape;

            this.method = method;
            this.mapperType = mapperType;

            this.sourceElementType = sourceElementType;
            this.targetElementType = targetElementType;
            this.elementConversion = elementConversion;

            this.sourceKeyType = sourceKeyType;
            this.sourceValueType = sourceValueType;
            this.targetKeyType = targetKeyType;
            this.targetValueType = targetValueType;

            this.keyConversion = keyConversion;
            this.valueConversion = valueConversion;

            this.workingTargetType = workingTargetType;
            this.creation = creation;

            this.arguments = immutable(arguments);
            this.properties = immutable(properties);
            this.dynamicObject = dynamicObject;
        }

        static CompiledConversion direct(TypeMirror source, TypeMirror target) {
            return simple(Kind.DIRECT, source, target);
        }

        static CompiledConversion rawCast(TypeMirror source, TypeMirror target) {
            return simple(Kind.RAW_CAST, source, target);
        }

        static CompiledConversion scalar(Kind kind, TypeMirror source, TypeMirror target, ScalarPlan scalar) {
            return simple(kind, source, target, scalar, null);
        }

        static CompiledConversion enumMapping(TypeMirror source, TypeMirror target, List<String> names) {
            return new CompiledConversion(
                    Kind.ENUM, source, target,
                    null, null, null, null, null,
                    null, null, null, null, null, null,
                    null, null, null, null, null,
                    names, null, null, null);
        }

        static CompiledConversion codec(Kind kind, TypeMirror source, TypeMirror target, CodecPlan codec) {
            return simple(kind, source, target, null, codec);
        }

        static CompiledConversion oneOf(TypeMirror source, TypeMirror target) {
            return simple(Kind.ONE_OF, source, target);
        }

        static CompiledConversion method(TypeMirror source, TypeMirror target,
                                         ExecutableElement method, TypeElement mapperType) {

            return new CompiledConversion(
                    Kind.METHOD,
                    source,
                    target,
                    method,
                    mapperType,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null, null, null, null);
        }

        static CompiledConversion optional(TypeMirror source, TypeMirror target, TypeMirror sourceContent,
                                            TypeMirror targetContent, CompiledConversion child) {
            return new CompiledConversion(
                    Kind.OPTIONAL, source, target, null, null,
                    sourceContent, targetContent, child,
                    null, null, null, null, null, null,
                    null, null, null, null, null,
                    null, null, null, null);
        }

        static CompiledConversion container(TypeMirror source, TypeMirror target, TypeMirror sourceElement,
                                            TypeMirror targetElement, CompiledConversion elementConversion, ShapePlan shape) {

            return new CompiledConversion(
                    Kind.CONTAINER,
                    source,
                    target,
                    null,
                    null,
                    sourceElement,
                    targetElement,
                    elementConversion,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null, null, null, shape);
        }

        static CompiledConversion map(TypeMirror source, TypeMirror target, TypeMirror sourceKey,
                                      TypeMirror sourceValue, TypeMirror targetKey, TypeMirror targetValue,
                                      CompiledConversion keyConversion, CompiledConversion valueConversion, ShapePlan shape) {

            return new CompiledConversion(
                    Kind.MAP,
                    source,
                    target,
                    null,
                    null,
                    null,
                    null,
                    null,
                    sourceKey,
                    sourceValue,
                    targetKey,
                    targetValue,
                    keyConversion,
                    valueConversion,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null, null, null, shape);
        }

        static CompiledConversion structural(TypeMirror source, TypeMirror target, TypeMirror workingTarget,
                                             CreatorPlan creation, List<StructuralArgument> arguments,
                                             List<StructuralProperty> properties, DynamicObjectPlan dynamicObject, ShapePlan shape) {

            return new CompiledConversion(
                    Kind.STRUCTURAL,
                    source,
                    target,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    workingTarget,
                    creation,
                    arguments,
                    properties,
                    dynamicObject,
                    null, null, null, shape);
        }

        private static CompiledConversion simple(Kind kind, TypeMirror source, TypeMirror target) {
            return simple(kind, source, target, null, null);
        }

        private static CompiledConversion simple(Kind kind, TypeMirror source, TypeMirror target,
                                                 ScalarPlan scalar, CodecPlan codec) {

            return new CompiledConversion(
                    kind,
                    source,
                    target,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null, scalar, codec, null);
        }

        Kind kind() {
            return kind;
        }

        List<String> enumNames() {
            return enumNames;
        }

        TypeMirror sourceType() {
            return sourceType;
        }

        TypeMirror targetType() {
            return targetType;
        }

        ExecutableElement method() {
            return method;
        }

        TypeElement mapperType() {
            return mapperType;
        }

        TypeMirror sourceElementType() {
            return sourceElementType;
        }

        TypeMirror targetElementType() {
            return targetElementType;
        }

        CompiledConversion elementConversion() {
            return elementConversion;
        }

        TypeMirror sourceKeyType() {
            return sourceKeyType;
        }

        TypeMirror sourceValueType() {
            return sourceValueType;
        }

        TypeMirror targetKeyType() {
            return targetKeyType;
        }

        TypeMirror targetValueType() {
            return targetValueType;
        }

        CompiledConversion keyConversion() {
            return keyConversion;
        }

        CompiledConversion valueConversion() {
            return valueConversion;
        }

        TypeMirror workingTargetType() {
            return workingTargetType;
        }

        CreatorPlan creation() {
            return creation;
        }

        List<StructuralArgument> arguments() {
            return arguments;
        }

        List<StructuralProperty> properties() {
            return properties;
        }

        DynamicObjectPlan dynamicObject() {
            return dynamicObject;
        }

        private static <T> List<T> immutable(List<T> values) {
            return values == null ? Collections.<T>emptyList()
                    : Collections.unmodifiableList(new ArrayList<T>(values));
        }
    }

    /*
     * --------------------------------------------------------------
     * Structural Models
     * --------------------------------------------------------------
     */

    static final class StructuralArgument {

        private final String name;

        private final NodeAccess source;
        private final TypeMirror targetType;

        private final CompiledConversion conversion;

        StructuralArgument(String name, NodeAccess source, TypeMirror targetType,
                           CompiledConversion conversion) {
            this.name = name;
            this.source = source;
            this.targetType = targetType;
            this.conversion = conversion;
        }

        String name() {
            return name;
        }

        NodeAccess source() {
            return source;
        }

        TypeMirror targetType() {
            return targetType;
        }

        CompiledConversion conversion() {
            return conversion;
        }
    }

    static final class StructuralProperty {

        private final String name;

        private final NodeAccess source;
        private final NodeAccess target;

        private final CompiledConversion conversion;

        final boolean ignoreNull;

        StructuralProperty(String name, NodeAccess source, NodeAccess target,
                           CompiledConversion conversion, boolean ignoreNull) {
            this.ignoreNull = ignoreNull;
            this.name = name;
            this.source = source;
            this.target = target;
            this.conversion = conversion;
        }

        String name() {
            return name;
        }

        NodeAccess source() {
            return source;
        }

        NodeAccess target() {
            return target;
        }

        CompiledConversion conversion() {
            return conversion;
        }
    }

    static final class DynamicProperty {

        private final String name;

        private final NodeAccess source;
        private final CompiledConversion conversion;

        DynamicProperty(String name, NodeAccess source, CompiledConversion conversion) {
            this.name = name;
            this.source = source;
            this.conversion = conversion;
        }

        String name() {
            return name;
        }

        NodeAccess source() {
            return source;
        }

        CompiledConversion conversion() {
            return conversion;
        }
    }

    static final class DynamicObjectPlan {

        enum Kind {
            STATIC_PROPERTIES,
            ENTRIES,
            DYNAMIC_MEMBERS,
            RUNTIME_ENTRIES
        }

        private final Kind kind;
        private final CompiledNodeKind sourceKind;

        private final TypeMirror targetValueType;

        private final List<DynamicProperty> properties;

        private final CompiledConversion valueConversion;

        private final Set<String> excludedNames;

        DynamicObjectPlan(Kind kind, CompiledNodeKind sourceKind, TypeMirror targetValueType,
                          List<DynamicProperty> properties, CompiledConversion valueConversion,
                          Set<String> excludedNames) {
            this.kind = kind;
            this.sourceKind = sourceKind;
            this.targetValueType = targetValueType;
            this.properties = properties == null ? Collections.<DynamicProperty>emptyList()
                    : Collections.unmodifiableList(new ArrayList<DynamicProperty>(properties));
            this.valueConversion = valueConversion;
            this.excludedNames = excludedNames == null ? Collections.<String>emptySet()
                    : Collections.unmodifiableSet(new LinkedHashSet<String>(excludedNames));
        }

        Kind kind() {
            return kind;
        }

        CompiledNodeKind sourceKind() {
            return sourceKind;
        }

        TypeMirror targetValueType() {
            return targetValueType;
        }

        List<DynamicProperty> properties() {
            return properties;
        }

        CompiledConversion valueConversion() {
            return valueConversion;
        }

        Set<String> excludedNames() {
            return excludedNames;
        }
    }
}
