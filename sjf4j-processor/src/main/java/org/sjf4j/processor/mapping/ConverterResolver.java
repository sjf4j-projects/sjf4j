package org.sjf4j.processor.mapping;

import org.sjf4j.annotation.mapping.ReusePolicy;
import org.sjf4j.processor.annotation.AnnotationValues;
import org.sjf4j.annotation.mapping.DynamicPolicy;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.discovery.CompiledMetadata;
import org.sjf4j.processor.discovery.ValueCodecMetadata;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Resolves compile-time value conversion for object mapping.
 *
 * <p>This class performs conversion selection only. It does not emit Java
 * source and does not generate structural/container helper methods.</p>
 */
public final class ConverterResolver {

    private static final String COMPILED_MAPPER = "org.sjf4j.annotation.mapping.CompiledMapper";

    private final CompilationContext context;
    private final TypeSystem types;
    private final CompiledMetadata metadata;

    private final TypeElement mapper;
    private final List<MappingPlan> plans;

    private final List<MethodCandidate> localMethods;
    private final List<ImportedMapper> importedMappers;

    public ConverterResolver(CompilationContext context, TypeElement mapper,
                             List<MappingPlan> plans, CompiledMetadata metadata) {
        this.context = context;
        this.types = context.types;
        this.metadata = metadata;
        this.mapper = mapper;
        this.plans = Collections.unmodifiableList(new ArrayList<MappingPlan>(plans));
        this.localMethods = Collections.unmodifiableList(resolveLocalMethods());
        this.importedMappers = Collections.unmodifiableList(resolveImportedMappers());
    }

    /**
     * Validates imported mapper declarations.
     *
     * <p>This should be called once before mapping compilation begins.</p>
     */
    public boolean validate(GeneratedClass generated) {
        boolean valid = true;

        for (ImportedMapper imported : importedMappers) {
            if (!hasAnnotation(imported.type, COMPILED_MAPPER)) {
                error(mapper, generated, "imported mapper " + imported.type.getQualifiedName() +
                        " is not annotated with @CompiledMapper");
                valid = false;
            }
        }

        for (MappingPlan plan : plans) {
            if (!validateReferences(plan, generated)) valid = false;
        }

        return valid;
    }

    private boolean validateReferences(MappingPlan plan, GeneratedClass generated) {
        boolean valid = true;

        for (String reference : plan.policy().converters) {
            if (!validateReference(plan, reference, "converters", generated)) valid = false;
        }

        for (MappingPlan.Rule rule : plan.rules()) {
            if (!rule.nestedMapper().isEmpty() &&
                    !validateReference(plan, rule.nestedMapper(), "nestedMapper", generated)) {
                valid = false;
            }
        }

        return valid;
    }

    private boolean validateReference(MappingPlan plan, String reference, String member,
                                      GeneratedClass generated) {
        String[] names = qualifiedReference(plan, reference, member, generated);

        if (names == null) return false;

        if (!referencedMethods(names[0], names[1]).isEmpty()) return true;

        error(plan.method(), generated, member + " reference '" + reference + "' cannot be resolved");

        return false;
    }

    /*
     * --------------------------------------------------------------
     * Resolve
     * --------------------------------------------------------------
     */

    /**
     * Resolves conversion for one selected mapping value.
     *
     * @param plan mapper method currently being compiled
     * @param rule explicit mapping rule, or null for auto mapping
     * @param sourceType selected source value type
     * @param targetType required target value type
     *
     * @return resolved conversion, or null after reporting an error
     */
    public Conversion resolve(MappingPlan plan, MappingPlan.Rule rule, TypeMirror sourceType,
                              TypeMirror targetType, GeneratedClass generated) {

        return resolve(plan, rule, sourceType, targetType, generated, false);
    }

    /**
     * Resolves a root conversion. The root method itself wins over other
     * automatic local candidates so MappingCompiler can expand it structurally.
     */
    public Conversion resolveRoot(MappingPlan plan, TypeMirror sourceType, TypeMirror targetType,
                                  GeneratedClass generated) {
        return resolve(plan, null, sourceType, targetType, generated, true);
    }

    private Conversion resolve(MappingPlan plan, MappingPlan.Rule rule, TypeMirror sourceType,
                               TypeMirror targetType, GeneratedClass generated, boolean root) {
        if (sourceType == null || targetType == null) {
            error(plan.method(), generated, "cannot resolve mapping types");

            return null;
        }

        /*
         * Direct assignment is checked against the declared types before any
         * readable normalization. This preserves javac's wildcard/capture
         * safety and avoids turning a writable target capture into its upper
         * bound.
         */
        /*
         * An explicit nestedMapper must not be bypassed by direct assignment.
         * Method-level candidate methods remain preferences.
         */
        if ((rule == null || rule.nestedMapper().isEmpty()) &&
                plan.policy().reuse == ReusePolicy.ASSIGNABLE &&
                types.isAssignableBoxedGeneric(sourceType, targetType) &&
                !requiresRuntimeContainerConversion(sourceType, targetType)) {
            if (types.nodeKind(targetType).isOptional()
                    || types.nodeKind(sourceType).isOptional() && types.isObject(targetType)) {
                return Conversion.optionalReuse(sourceType, targetType);
            }
            return Conversion.direct(sourceType, targetType);
        }

        /*
         * Source values are read, so an extends wildcard/type variable may be
         * normalized to its readable upper bound. A target value is written; a
         * top-level wildcard/type variable cannot be treated as its upper bound.
         */
        sourceType = types.concrete(sourceType);

        if (targetType.getKind() == TypeKind.WILDCARD || targetType.getKind() == TypeKind.TYPEVAR) {
            error(plan.method(), generated, "mapping target type is not writable: " + targetType);

            return null;
        }

        /*
         * nestedMapper is explicit rather than a preference.
         */
        if (rule != null && !rule.nestedMapper().isEmpty()) return resolveExplicitMethod(plan, rule.nestedMapper(), sourceType, targetType, generated);

        /*
         * Method-level converter preferences.
         */
        List<String> preferredReferences = plan.policy().converters;
        Conversion preferred = resolvePreferred(preferredReferences, sourceType, targetType, plan, generated);

        if (!generated.isValid()) return null;

        if (preferred != null) {
            return root && preferred.method() == plan.method()
                    ? resolveAutomatic(plan, sourceType, targetType, generated, true) : preferred;
        }

        /*
         * Type-level @OneOf is a structural dispatch strategy rather than an
         * ordinary mapper method.
         */
        if (!types.nodeKind(sourceType).isOptional() && types.isOneOfType(targetType)) {
            try {
                metadata.oneOf(targetType);
            } catch (IllegalArgumentException e) {
                error(plan.method(), generated, e.getMessage());
                return null;
            }
            return Conversion.oneOf(sourceType, targetType);
        }

        /*
         * Local mapper methods.
         */
        if (root) {
            for (MethodCandidate candidate : localMethods) {
                if (candidate.method == plan.method() && compatible(candidate, sourceType, targetType)) {
                    return resolveAutomatic(plan, sourceType, targetType, generated, true);
                }
            }
        }

        MethodCandidate local = selectBestMethod(localMethods, sourceType, targetType,
                plan, generated, "local mapper");

        if (local == INVALID_METHOD) return null;

        if (local != null) return Conversion.method(sourceType, targetType, local.method, null);

        /*
         * Imported mapper methods.
         */
        List<MethodCandidate> imported = compatibleImportedMethods(sourceType, targetType);
        MethodCandidate importedMethod = selectBestMethod(imported, sourceType, targetType,
                plan, generated, "imported mapper");

        if (importedMethod == INVALID_METHOD) return null;

        if (importedMethod != null) return Conversion.method(sourceType, targetType, importedMethod.method, importedMethod.owner);

        return resolveAutomatic(plan, sourceType, targetType, generated, root);
    }

    /** Built-in conversion selection, shared by root and nested conversion points. */
    private Conversion resolveAutomatic(MappingPlan plan, TypeMirror sourceType, TypeMirror targetType,
                                        GeneratedClass generated, boolean root) {
        /*
         * CAST is a Java operation on the raw runtime value, not an OBNT
         * conversion. Resolve it only after explicit mapper methods, but
         * before codec, scalar and structural conversion strategies.
         * Container keys and values are independently resolved, so a
         * statically known Map<String,Object> is still traversed normally.
         */
        if (types.nodeKind(sourceType) == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                && !types.isObject(targetType)
                && plan.policy().dynamics == DynamicPolicy.CAST) {
            return Conversion.rawCast(sourceType, targetType);
        }

        // A wrapper adds one layer to the existing conversion graph.
        if (types.nodeKind(sourceType).isOptional() || types.nodeKind(targetType).isOptional()) {
            return types.isObject(targetType) ? Conversion.optionalReuse(sourceType, targetType)
                    : Conversion.optional(sourceType, targetType);
        }

        /*
         * Logical values are codec leaves, even when their raw representation
         * is a Map or List. Explicit/local/imported mapper methods above retain
         * their precedence over automatic codec conversion.
         */
        if (isExternalScalarConversion(sourceType, targetType)) return Conversion.scalar(sourceType, targetType);
        if (isCodecConversion(sourceType, targetType)) return resolveCodecConversion(plan, sourceType, targetType, generated);

        Conversion externalTarget = externalTargetConversion(sourceType, targetType);
        if (externalTarget != null) return externalTarget;

        /*
         * Recursive container conversion. Container generic arguments are
         * intentionally resolved directionally by ConversionCompiler:
         * ? extends T may contribute a readable source element type but never
         * a writable target element type.
         */
        if (isContainerConversion(sourceType, targetType)) return Conversion.container(sourceType, targetType);

        /*
         * Outside container conversion, unresolved generic structure remains
         * unsupported. Direct assignment and explicit mapper methods above are
         * still allowed when javac considers them type-safe.
         */
        if ((!types.isFullyConcrete(sourceType) || !types.isFullyConcrete(targetType))
                && !(root && isStructuralConversion(sourceType, targetType)
                && (types.isFullyConcrete(sourceType) || types.nodeKind(sourceType) == CompiledNodeKind.OBJECT_MAP)
                && (types.isFullyConcrete(targetType) || types.nodeKind(targetType) == CompiledNodeKind.OBJECT_MAP))) {
            error(plan.method(), generated,
                    "compiled mapping requires fully concrete non-container types: " + sourceType + " -> " + targetType);

            return null;
        }

        /*
         * Strict scalar conversion.
         */
        if (isScalarConversion(sourceType, targetType)) return Conversion.scalar(sourceType, targetType);

        /*
         * Structural OBNT conversion.
         */
        if (isStructuralConversion(sourceType, targetType)) return Conversion.structural(sourceType, targetType);

        error(plan.method(), generated, "cannot map value from " + sourceType + " to " + targetType);

        return null;
    }

    /*
     * --------------------------------------------------------------
     * Explicit Nested Mapper
     * --------------------------------------------------------------
     */

    private Conversion resolveExplicitMethod(MappingPlan plan, String reference, TypeMirror sourceType,
                                             TypeMirror targetType, GeneratedClass generated) {
        String[] names = qualifiedReference(plan, reference, "nestedMapper", generated);

        if (names == null) return null;

        List<MethodCandidate> candidates = referencedMethods(names[0], names[1]);

        if (candidates.isEmpty()) {
            error(plan.method(), generated, "nestedMapper '" + reference + "' cannot be resolved");

            return null;
        }

        candidates = compatibleMethods(candidates, sourceType, targetType);

        if (candidates.isEmpty()) {
            error(plan.method(), generated,
                    "nestedMapper '" + reference + "' cannot map " + sourceType + " to " + targetType);

            return null;
        }

        MethodCandidate candidate = selectBestMethod(candidates, sourceType, targetType,
                plan, generated, "nestedMapper '" + reference + "'");

        if (candidate == null || candidate == INVALID_METHOD) return null;

        return Conversion.method(sourceType, targetType, candidate.method, candidate.owner);
    }

    /*
     * --------------------------------------------------------------
     * Preferred Converters
     * --------------------------------------------------------------
     */

    private Conversion resolvePreferred(List<String> references, TypeMirror sourceType, TypeMirror targetType,
                                        MappingPlan plan, GeneratedClass generated) {
        for (String reference : references) {
            String[] names = qualifiedReference(plan, reference, "converters", generated);

            if (names == null) return null;

            List<MethodCandidate> candidates = referencedMethods(names[0], names[1]);

            if (candidates.isEmpty()) {
                error(plan.method(), generated, "preferred mapper '" + reference + "' cannot be resolved");

                return null;
            }

            candidates = compatibleMethods(candidates, sourceType, targetType);

            if (candidates.isEmpty()) continue;

            MethodCandidate candidate = selectBestMethod(candidates, sourceType, targetType,
                    plan, generated, "preferred mapper '" + reference + "'");

            if (candidate == INVALID_METHOD) return null;

            if (candidate != null) return Conversion.method(sourceType, targetType, candidate.method, candidate.owner);
        }

        /*
         * If no preferred conversion matches this source/target pair,
         * normal conversion resolution continues.
         */
        return null;
    }

    private String[] qualifiedReference(MappingPlan plan, String reference, String member,
                                        GeneratedClass generated) {

        if (reference == null) {
            error(plan.method(), generated, member + " reference must use mapper::method");

            return null;
        }

        int separator = reference.indexOf("::");

        if (separator <= 0 || separator != reference.lastIndexOf("::") ||
                separator + 2 >= reference.length()) {
            error(plan.method(), generated, member + " reference '" + reference + "' must use mapper::method");

            return null;
        }

        return new String[]{reference.substring(0, separator), reference.substring(separator + 2)};
    }

    private List<MethodCandidate> referencedMethods(String mapperName, String methodName) {
        List<MethodCandidate> result = new ArrayList<>();

        if ("this".equals(mapperName)) {
            addNamedMethods(result, localMethods, methodName);

            return result;
        }

        for (ImportedMapper imported : importedMappers) {
            if (matchesMapperName(imported.type, mapperName)) {
                addNamedMethods(result, imported.methods, methodName);
            }
        }

        return result;
    }

    private void addNamedMethods(List<MethodCandidate> result, List<MethodCandidate> methods,
                                 String methodName) {
        for (MethodCandidate candidate : methods) {
            if (candidate.method.getSimpleName().contentEquals(methodName)) {
                result.add(candidate);
            }
        }
    }

    private List<MethodCandidate> compatibleMethods(List<MethodCandidate> candidates,
                                                    TypeMirror sourceType, TypeMirror targetType) {
        List<MethodCandidate> result = new ArrayList<>();

        for (MethodCandidate candidate : candidates) {
            if (compatible(candidate, sourceType, targetType)) {
                result.add(candidate);
            }
        }

        return result;
    }

    /*
     * --------------------------------------------------------------
     * Method Selection
     * --------------------------------------------------------------
     */

    private static final MethodCandidate INVALID_METHOD = new MethodCandidate(null, null, null, null);

    private MethodCandidate selectBestMethod(List<MethodCandidate> candidates, TypeMirror sourceType,
                                             TypeMirror targetType, MappingPlan plan,
                                             GeneratedClass generated, String description) {
        List<MethodCandidate> compatible = new ArrayList<>();

        for (MethodCandidate candidate : candidates) {
            if (candidate != null && compatible(candidate, sourceType, targetType)) {
                compatible.add(candidate);
            }
        }

        if (compatible.isEmpty()) return null;

        MethodCandidate best = compatible.get(0);
        for (int i = 1; i < compatible.size(); i++) {
            MethodCandidate candidate = compatible.get(i);
            int preference = compare(candidate, best, sourceType, targetType);

            if (preference > 0) {
                best = candidate;
                continue;
            }

            if (preference == 0) {
                error(plan.method(), generated, "ambiguous " + description + " methods for " +
                        sourceType + " -> " + targetType + ": " + methodName(best) +
                        " and " + methodName(candidate));

                return INVALID_METHOD;
            }
        }

        return best;
    }

    /**
     * Returns positive when first is preferred, negative when second is
     * preferred, or zero when neither is more specific.
     */
    private int compare(MethodCandidate first, MethodCandidate second,
                        TypeMirror sourceType, TypeMirror targetType) {
        boolean firstExactSource = types.isSameErasure(first.sourceType, sourceType);
        boolean secondExactSource = types.isSameErasure(second.sourceType, sourceType);

        if (firstExactSource != secondExactSource) return firstExactSource ? 1 : -1;

        boolean firstSourceMoreSpecific = types.isAssignableErasure(first.sourceType, second.sourceType);
        boolean secondSourceMoreSpecific = types.isAssignableErasure(second.sourceType, first.sourceType);

        if (firstSourceMoreSpecific != secondSourceMoreSpecific) return firstSourceMoreSpecific ? 1 : -1;

        boolean firstExactTarget = types.isSameErasure(first.targetType, targetType);
        boolean secondExactTarget = types.isSameErasure(second.targetType, targetType);

        if (firstExactTarget != secondExactTarget) return firstExactTarget ? 1 : -1;

        boolean firstTargetMoreSpecific = types.isAssignableErasure(first.targetType, second.targetType);
        boolean secondTargetMoreSpecific = types.isAssignableErasure(second.targetType, first.targetType);

        if (firstTargetMoreSpecific != secondTargetMoreSpecific) return firstTargetMoreSpecific ? 1 : -1;

        return 0;
    }

    private boolean compatible(MethodCandidate candidate, TypeMirror sourceType, TypeMirror targetType) {
        if (candidate.sourceType == null || candidate.targetType == null) return false;

        /*
         * Generated call:
         *
         *     converter(sourceValue)
         *
         * Therefore sourceValue must be assignable to the method parameter.
         */
        if (!types.isAssignableBoxedGeneric(sourceType, candidate.sourceType)) return false;

        /*
         * Method result must be assignable to the requested target.
         */
        return types.isAssignableBoxedGeneric(candidate.targetType, targetType);
    }

    private String methodName(MethodCandidate candidate) {
        if (candidate.owner == null) return candidate.method.getSimpleName().toString();

        return candidate.owner.getSimpleName() + "::" + candidate.method.getSimpleName();
    }

    /*
     * --------------------------------------------------------------
     * Local Mapper Methods
     * --------------------------------------------------------------
     */

    private List<MethodCandidate> resolveLocalMethods() {
        List<MethodCandidate> result = new ArrayList<>();

        for (MappingPlan plan : plans) {

            if (!plan.create()) continue;

            if (plan.sources().size() != 1) continue;

            ExecutableElement method = plan.method();
            result.add(new MethodCandidate(null, method, plan.primarySourceType(), plan.targetType()));
        }

        for (Element member : mapper.getEnclosedElements()) {
            if (member.getKind() != ElementKind.METHOD) continue;

            ExecutableElement method = (ExecutableElement) member;

            if (!method.getModifiers()
                    .contains(Modifier.DEFAULT) ||
                    method.getReturnType()
                            .getKind() ==
                            TypeKind.VOID ||
                    method.getParameters()
                            .size() != 1 ||
                    !method.getTypeParameters()
                            .isEmpty()) {

                continue;
            }

            VariableElement source = method.getParameters().get(0);
            result.add(new MethodCandidate(null, method, source.asType(), method.getReturnType()));
        }

        return result;
    }

    /*
     * --------------------------------------------------------------
     * Imported Mappers
     * --------------------------------------------------------------
     */

    private List<ImportedMapper> resolveImportedMappers() {
        AnnotationMirror compiledMapper = AnnotationValues.find(mapper, COMPILED_MAPPER);

        if (compiledMapper == null) return Collections.emptyList();

        List<TypeMirror> importedTypes = typeArrayValue(compiledMapper, "importing");
        List<ImportedMapper> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (TypeMirror importedType : importedTypes) {
            TypeElement imported = types.typeElement(types.concrete(importedType));

            if (imported == null) continue;

            String name = imported.getQualifiedName().toString();

            if (!seen.add(name)) continue;

            result.add(new ImportedMapper(imported, resolveImportedMethods(imported)));
        }

        return result;
    }

    private List<MethodCandidate> resolveImportedMethods(TypeElement imported) {
        List<MethodCandidate> result = new ArrayList<>();

        for (Element member : context.elements.getAllMembers(imported)) {
            if (member.getKind() != ElementKind.METHOD) continue;

            ExecutableElement method = (ExecutableElement) member;
            if (method.getModifiers().contains(Modifier.STATIC)) continue;

            if (method.getReturnType().getKind() == TypeKind.VOID) continue;

            if (method.getParameters().size() != 1) continue;

            if (!method.getTypeParameters().isEmpty()) continue;

            ExecutableType methodType = types.resolveMethodType(imported.asType(), method);

            if (methodType == null) continue;

            result.add(new MethodCandidate(imported, method,
                    methodType.getParameterTypes().get(0), methodType.getReturnType()));
        }

        return result;
    }

    private List<MethodCandidate> compatibleImportedMethods(TypeMirror sourceType, TypeMirror targetType) {
        List<MethodCandidate> result = new ArrayList<>();

        for (ImportedMapper imported : importedMappers) {
            if (!hasAnnotation(imported.type, COMPILED_MAPPER)) continue;

            for (MethodCandidate candidate : imported.methods) {
                if (compatible(candidate, sourceType, targetType)) {
                    result.add(candidate);
                }
            }
        }

        return result;
    }

    private boolean matchesMapperName(TypeElement mapper, String name) {
        return mapper.getSimpleName().contentEquals(name) || mapper.getQualifiedName().contentEquals(name);
    }

    /*
     * --------------------------------------------------------------
     * Conversion Categories
     * --------------------------------------------------------------
     */

    /** A logical value must not be compiled as an ordinary structural POJO. */
    boolean isCodecConversion(TypeMirror source, TypeMirror target) {
        return types.nodeKind(source).isValueCodec() || types.nodeKind(target).isValueCodec();
    }

    /**
     * Raw-to-value decoding requires an assignable raw class. Value-to-raw
     * encoding permits SJF4J's strict scalar adapters, or a directly
     * assignable object/array raw representation. Unknown Object values still
     * require runtime validation.
     */
    Conversion resolveCodecConversion(MappingPlan plan, TypeMirror source, TypeMirror target,
                                      GeneratedClass generated) {

        boolean sourceCodec = types.nodeKind(source).isValueCodec();
        boolean targetCodec = types.nodeKind(target).isValueCodec();
        TypeMirror sourceRaw = sourceCodec ? metadata.codecRawType(source, null) : source;
        TypeMirror targetRaw = targetCodec ? metadata.codecRawType(target, null) : target;
        List<ValueCodecMetadata> targetFormats = targetCodec
                ? metadata.valueCodecs(target) : Collections.emptyList();

        if (!targetFormats.isEmpty()
                && !types.isSameErasure(target, targetFormats.get(0).valueType)) {
            error(plan.method(), generated, "cannot decode a ValueCodec into subtype " + target
                    + "; declare a codec for the target type");
            return null;
        }

        if (sourceRaw != null && (targetRaw != null || !targetFormats.isEmpty())
                && types.nodeKind(sourceRaw) != CompiledNodeKind.COMPILE_TIME_UNKNOWN
                && (targetRaw == null
                || types.nodeKind(targetRaw) != CompiledNodeKind.COMPILE_TIME_UNKNOWN)) {

            boolean compatible;
            if (targetCodec) {
                // Validate the actual selected format, not any format in the
                // shape group. This must agree with generated read selection.
                if (!targetFormats.isEmpty()) {
                    ValueCodecMetadata selected = metadata.valueCodecForRead(target, types.jsonType(sourceRaw));
                    targetRaw = selected == null ? null : selected.rawType;
                }
                compatible = targetRaw != null && types.isAssignableErasure(
                        types.boxed(sourceRaw), types.boxed(targetRaw));
            } else {
                CompiledNodeKind sourceKind = types.nodeKind(sourceRaw);
                CompiledNodeKind targetKind = types.nodeKind(targetRaw);
                if (sourceKind.isNumber() && targetKind.isNumber()) {
                    compatible = true;
                } else if (sourceKind.isString() && targetKind.isString()) {
                    compatible = true;
                } else {
                    compatible = types.isAssignableErasure(
                            types.boxed(sourceRaw), types.boxed(targetRaw));
                }
            }

            if (!compatible) {
                error(plan.method(), generated,
                        "incompatible ValueCodec raw types for " + source
                                + " -> " + target + ": " + sourceRaw
                                + " cannot be converted to "
                                + (targetRaw == null ? "registered codec raw types" : targetRaw));
                return null;
            }
        }

        // Nodes.to(Map/List.class) projects ordinary containers; it does not
        // encode a source ValueCodec. Use the value-to-raw path explicitly.
        CompiledNodeKind targetKind = types.nodeKind(target);
        if (sourceCodec && !targetCodec
                && (targetKind == CompiledNodeKind.OBJECT_MAP
                || targetKind == CompiledNodeKind.ARRAY_LIST)) {
            return Conversion.codecEncode(source, target);
        }
        return Conversion.valueCodec(source, target);
    }

    private boolean isScalarConversion(TypeMirror source, TypeMirror target) {
        source = types.concrete(source);
        target = types.concrete(target);
        CompiledNodeKind sourceKind = types.nodeKind(source);

        if (sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) return isScalar(target);

        CompiledNodeKind targetKind = types.nodeKind(target);

        /*
         * Number -> Number
         */
        if (sourceKind.isNumber() && targetKind.isNumber()) return true;

        /*
         * String / char / enum / string-backed @NodeValue conversions.
         */
        if (sourceKind.isString() && targetKind.isString()) return true;

        /*
         * Boolean is intentionally strict. Non-boolean coercions are not
         * generated.
         */
        if (sourceKind.isBoolean() && targetKind.isBoolean()) return true;

        /*
         * @NodeValue participates according to its compile-time raw JSON kind.
         */
        if (sourceKind.isValueCodec() || targetKind.isValueCodec()) return sameScalarFamily(sourceKind, targetKind);

        return false;
    }

    /** Native Java scalar <-> a statically selected external representation. */
    boolean isExternalScalarConversion(TypeMirror source, TypeMirror target) {
        return types.nodeKind(source) == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                && isPlainScalar(target) && context.metadata.externalNode(source) != null
                || types.nodeKind(target) == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                && isPlainScalar(source) && context.metadata.externalNode(target) != null;
    }

    /** Native containers have a known shape; an unknown source without a local adapter stays runtime. */
    Conversion externalTargetConversion(TypeMirror source, TypeMirror target) {
        if (context.metadata.externalNode(target) == null) return null;
        CompiledNodeKind sourceKind = types.nodeKind(source);
        if (sourceKind.isArray()) return Conversion.container(source, target);
        if (sourceKind.isObject()) return Conversion.structural(source, target);
        if (sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN && context.metadata.externalNode(source) == null) {
            return Conversion.scalar(source, target);
        }
        return null;
    }

    private boolean isPlainScalar(TypeMirror type) {
        CompiledNodeKind kind = types.nodeKind(type);
        return !kind.isValueCodec() && (kind.isString() || kind.isNumber() || kind.isBoolean());
    }

    private boolean isScalar(TypeMirror type) {
        CompiledNodeKind kind = types.nodeKind(type);

        return kind.isString()
                || kind.isNumber()
                || kind.isBoolean()
                || kind == CompiledNodeKind.VALUE_NULL;
    }

    private boolean sameScalarFamily(CompiledNodeKind first, CompiledNodeKind second) {
        return first.isString() &&
                second.isString()
                || first.isNumber() &&
                second.isNumber()
                || first.isBoolean() &&
                second.isBoolean()
                || first == CompiledNodeKind.VALUE_NULL &&
                second == CompiledNodeKind.VALUE_NULL;
    }

    private boolean isContainerConversion(TypeMirror source, TypeMirror target) {
        CompiledNodeKind sourceKind = types.nodeKind(source);
        CompiledNodeKind targetKind = types.nodeKind(target);

        if ((sourceKind.isArray() ||
                sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) &&
                targetKind.isArray()) {

            return true;
        }

        /*
         * Map<K,V> -> Map<K2,V2> is recursive container conversion.
         *
         * Map -> POJO, POJO -> Map, JsonObject -> Map, etc. belong to
         * structural mapping instead.
         */
        return sourceKind == CompiledNodeKind.OBJECT_MAP &&
                targetKind == CompiledNodeKind.OBJECT_MAP;
    }

    /**
     * Raw Java containers expose Object members to the mapper type system. Do
     * not let Java's unchecked raw-to-parameterized assignment bypass SJF4J's
     * runtime member conversion when the target requires a concrete type.
     */
    private boolean requiresRuntimeContainerConversion(TypeMirror source, TypeMirror target) {
        return requiresRuntimeMemberConversion(source, target, new LinkedHashSet<>());
    }

    /**
     * Recursively check declared content before accepting an unchecked generic
     * assignment. A known external or polymorphic type is not a raw Object.
     * Equal types need no conversion, even when their runtime JSON shape varies.
     */
    private boolean requiresRuntimeMemberConversion(TypeMirror source, TypeMirror target,
                                                     Set<String> visited) {
        if (source == null || target == null || types.isObject(target)
                || context.typeUtils.isSameType(source, target)) return false;
        if (!types.isAssignableBoxedGeneric(source, target)) return true;
        if (!visited.add(source + " -> " + target)) return false;

        CompiledNodeKind sourceKind = types.nodeKind(source);
        CompiledNodeKind targetKind = types.nodeKind(target);
        if (sourceKind.isOptional() && targetKind.isOptional()) {
            return requiresRuntimeMemberConversion(types.optionalReadType(source),
                    types.optionalWriteType(target), visited);
        }
        if (sourceKind.isArray() && targetKind.isArray()) {
            return requiresRuntimeMemberConversion(types.readElementType(source),
                    types.writeElementType(target), visited);
        }
        if (sourceKind == CompiledNodeKind.OBJECT_MAP && targetKind == CompiledNodeKind.OBJECT_MAP) {
            return requiresRuntimeMemberConversion(types.mapReadKeyType(source),
                    types.mapWriteKeyType(target), visited)
                    || requiresRuntimeMemberConversion(types.mapReadValueType(source),
                    types.mapWriteValueType(target), visited);
        }
        return false;
    }

    private boolean isStructuralConversion(TypeMirror source, TypeMirror target) {

        CompiledNodeKind sourceKind = types.nodeKind(source);
        CompiledNodeKind targetKind = types.nodeKind(target);

        return (sourceKind.isObject() ||
                sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN)
                && targetKind.isObject();
    }

    /*
     * --------------------------------------------------------------
     * Annotation Helpers
     * --------------------------------------------------------------
     */

    private boolean hasAnnotation(Element element, String qualifiedName) {
        return AnnotationValues.find(element, qualifiedName) != null;
    }

    @SuppressWarnings("unchecked")
    private List<TypeMirror> typeArrayValue(AnnotationMirror annotation, String name) {
        AnnotationValue value = AnnotationValues.withDefaults(context.elements, annotation, name);
        if (value == null || !(value.getValue() instanceof List)) return Collections.emptyList();

        List<TypeMirror> result = new ArrayList<>();

        for (AnnotationValue item : (List<? extends AnnotationValue>) value.getValue()) {
            Object raw = item.getValue();

            if (raw instanceof TypeMirror) {
                result.add((TypeMirror) raw);
            }
        }

        return result;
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
     * Models
     * --------------------------------------------------------------
     */

    /**
     * Selected conversion strategy.
     */
    static final class Conversion {

        enum Kind {
            DIRECT,
            METHOD,
            ONE_OF,
            RAW_CAST,
            SCALAR,
            VALUE_CODEC,
            CODEC_ENCODE,
            OPTIONAL,
            OPTIONAL_REUSE,
            CONTAINER,
            STRUCTURAL
        }

        private final Kind kind;

        private final TypeMirror sourceType;
        private final TypeMirror targetType;

        /*
         * METHOD only.
         */
        private final ExecutableElement method;

        /*
         * METHOD only.
         *
         * null means the method belongs to the current mapper.
         * non-null means the method belongs to an imported mapper.
         */
        private final TypeElement mapperType;

        private Conversion(Kind kind, TypeMirror sourceType, TypeMirror targetType,
                           ExecutableElement method, TypeElement mapperType) {
            this.kind = kind;
            this.sourceType = sourceType;
            this.targetType = targetType;
            this.method = method;
            this.mapperType = mapperType;
        }

        static Conversion direct(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.DIRECT, sourceType, targetType, null, null);
        }

        static Conversion method(TypeMirror sourceType, TypeMirror targetType,
                                 ExecutableElement method, TypeElement mapperType) {
            return new Conversion(Kind.METHOD, sourceType, targetType, method, mapperType);
        }

        static Conversion oneOf(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.ONE_OF, sourceType, targetType, null, null);
        }

        static Conversion rawCast(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.RAW_CAST, sourceType, targetType, null, null);
        }

        static Conversion scalar(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.SCALAR, sourceType, targetType, null, null);
        }

        static Conversion valueCodec(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.VALUE_CODEC, sourceType, targetType, null, null);
        }

        static Conversion codecEncode(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.CODEC_ENCODE, sourceType, targetType, null, null);
        }

        static Conversion optional(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.OPTIONAL, sourceType, targetType, null, null);
        }

        static Conversion optionalReuse(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.OPTIONAL_REUSE, sourceType, targetType, null, null);
        }

        boolean optionalConversion() {
            return kind == Kind.OPTIONAL || kind == Kind.OPTIONAL_REUSE;
        }

        static Conversion container(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.CONTAINER, sourceType, targetType, null, null);
        }

        static Conversion structural(TypeMirror sourceType, TypeMirror targetType) {
            return new Conversion(Kind.STRUCTURAL, sourceType, targetType, null, null);
        }

        Kind kind() {
            return kind;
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

        boolean importedMethod() {
            return kind == Kind.METHOD && mapperType != null;
        }
    }

    private static final class MethodCandidate {

        /*
         * null for current mapper methods.
         */
        final TypeElement owner;

        final ExecutableElement method;

        final TypeMirror sourceType;
        final TypeMirror targetType;

        MethodCandidate(TypeElement owner, ExecutableElement method,
                        TypeMirror sourceType, TypeMirror targetType) {
            this.owner = owner;
            this.method = method;
            this.sourceType = sourceType;
            this.targetType = targetType;
        }
    }

    private static final class ImportedMapper {

        final TypeElement type;
        final List<MethodCandidate> methods;

        ImportedMapper(TypeElement type, List<MethodCandidate> methods) {
            this.type = type;
            this.methods = Collections.unmodifiableList(new ArrayList<MethodCandidate>(methods));
        }
    }
}
