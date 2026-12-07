package org.sjf4j.processor.mapping;

import org.sjf4j.processor.mapping.target.TargetPlan;
import org.sjf4j.annotation.mapping.ArrayPolicy;
import org.sjf4j.annotation.mapping.ObjectPolicy;
import org.sjf4j.annotation.mapping.RawPolicy;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.processor.creator.StandardCreatorResolver;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.ResolvedPath;
import org.sjf4j.processor.access.ResolvedStep;
import org.sjf4j.processor.code.GeneratedClass;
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
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a {@link MappingPlan} into a fully resolved mapping model.
 *
 * <p>This class performs mapping semantics and type resolution only. Generated
 * Java emission is deliberately kept separate so source generation does not
 * need to rediscover properties, paths, creators or converters.</p>
 */
public final class MappingCompiler {

    private final CompilationContext context;
    private final TypeSystem types;

    private final TypeElement mapper;

    private final CreatorResolver creators;
    private final ConverterResolver converters;

    public MappingCompiler(CompilationContext context, TypeElement mapper,
                           List<MappingPlan> plans, CompiledMetadata metadata) {
        this.context = context;
        this.types = context.types;
        this.mapper = mapper;
        this.creators = new CreatorResolver(context);
        this.converters = new ConverterResolver(context, mapper, plans, metadata);
    }

    /**
     * Validates mapper-wide dependencies such as imported mappers.
     */
    public boolean validate(GeneratedClass generated) {
        return converters.validate(generated);
    }

    /*
     * --------------------------------------------------------------
     * Compile
     * --------------------------------------------------------------
     */

    /**
     * Compiles one mapper method.
     *
     * @return compiled method, or {@code null} after a diagnostic
     */
    public CompiledMethod compile(MappingPlan plan, GeneratedClass generated) {
        /*
         * Root projections use one root conversion. The same also applies
         * to assignable POJO create mappings without explicit property rules:
         * reuse at the root must agree with nested-value reuse.
         */
        if (context.metadata.externalNode(plan.targetType()) != null) {
            if (plan.update() && plan.rules().isEmpty()) {
                error(plan.method(), generated, "automatic root ExternalNode update is not supported; use a create mapper");
                return null;
            }
            if (plan.create() && (!plan.rules().isEmpty() || plan.sources().size() != 1)) {
                error(plan.method(), generated, "root ExternalNode creation requires a single source and no property rules");
                return null;
            }
        }
        CompiledNodeKind targetKind = types.nodeKind(plan.targetType());
        boolean optionalSource = plan.sources().size() == 1 && plan.rules().isEmpty()
                && types.nodeKind(plan.primarySourceType()).isOptional();
        if (targetKind.isOptional() && (plan.update() || !plan.rules().isEmpty() || plan.sources().size() != 1)) {
            error(plan.method(), generated, "root Optional target requires a single source and a create method without property rules");
            return null;
        }
        if (targetKind.isOptional() || optionalSource && plan.create() || isRootProjection(plan)) {
            return compileRoot(plan, generated);
        }
        if (optionalSource && plan.update()) {
            CompiledNodeKind content = types.nodeKind(types.unwrapOptionalType(plan.primarySourceType()));
            if ((targetKind != CompiledNodeKind.OBJECT_POJO && targetKind != CompiledNodeKind.OBJECT_JOJO)
                    || (!content.isObject() && content != CompiledNodeKind.COMPILE_TIME_UNKNOWN)) {
                error(plan.method(), generated, "automatic Optional source update requires an object source and target");
                return null;
            }
        }

        CreatorPlan creation = null;
        TypeMirror targetType = plan.targetType();

        if (plan.create()) {
            creation = creators.resolve(mapper, plan, generated);

            if (creation == null || !creators.validateInvocation(creation,
                    plan.methodType().getThrownTypes(), plan.method(), generated)) return null;

            targetType = creation.targetType();
        }

        Map<String, MappingPlan.Rule> explicit = explicitRules(plan.rules());
        Set<String> ignored = ignoredTargets(plan.rules());
        List<ConstructorArgument> constructorArguments = new ArrayList<>();
        List<Assignment> assignments = new ArrayList<>();
        Set<String> consumed = new LinkedHashSet<>();
        Set<String> pathParents = new LinkedHashSet<>();

        /*
         * Constructor/record parameters must be resolved before ordinary
         * settable properties because they are required for object creation.
         */
        if (creation != null && creation.kind() == CreatorPlan.Kind.CONSTRUCTOR) {
            if (!compileConstructorArguments(plan, creation, explicit, ignored, consumed,
                    constructorArguments, generated)) return null;
        }

        /*
         * Explicit rules retain declaration order.
         */
        for (MappingPlan.Rule rule : plan.rules()) {
            if (rule.ignore()) {
                /*
                 * Validate that a plain ignored property actually exists.
                 * Required constructor arguments were already rejected above.
                 */
                if (!rule.targetPath() && !consumed.contains(rule.target())) {
                    NodeAccess access = context.access.resolveName(targetType, rule.target());

                    if (access == null) {
                        error(plan.method(), generated, "unknown mapping target '" + rule.target() + "'");

                        return null;
                    }
                }

                continue;
            }

            if (consumed.contains(rule.target())) continue;

            TargetPlan target = resolveTarget(targetType, rule, generated, plan.method());

            if (target == null) return null;

            Value value = resolveValue(plan, rule, defaultSourceName(rule), target.type(), true, generated);

            if (value == null) return null;

            Assignment assignment = compileAssignment(plan, target, value, rule, generated);
            if (assignment == null) return null;
            assignments.add(assignment);

            if (target.kind() == TargetPlan.Kind.PATH &&
                    target.steps().get(0).segment() instanceof PathSegment.Name) {
                pathParents.add(((PathSegment.Name) target.steps().get(0).segment()).name);
            }

            consumed.add(rule.target());
        }

        /*
         * Same-name automatic mapping for remaining settable target
         * properties.
         */
        Map<String, Property> properties = context.properties.resolve(targetType);

        for (Property property : properties.values()) {

            if (!property.settable()) continue;

            String name = property.name();

            if (consumed.contains(name) || pathParents.contains(name) ||
                    ignored.contains(name) || explicit.containsKey(name)) {
                continue;
            }

            NodeAccess targetAccess = context.access.resolveName(targetType, name);

            if (targetAccess == null || !targetAccess.writable()) continue;

            Value value = resolveValue(plan, null, name, targetAccess.writeType(), false, generated);

            /*
             * Auto mapping silently skips a property when the primary source
             * does not expose the same name through OBNT.
             */
            if (value == null) continue;

            Assignment assignment = compileAssignment(plan, TargetPlan.property(name, targetAccess),
                    value, null, generated);
            if (assignment == null) return null;
            assignments.add(assignment);
        }

        List<DynamicSource> dynamicSources =
                compileDynamicSources(plan, targetType, constructorArguments, assignments);

        String objectRootAdapter = plan.sources().size() == 1 && plan.rules().isEmpty()
                && types.nodeKind(plan.primarySourceType()) == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                ? context.metadata.externalNodeReference(plan.primarySourceType()) : null;
        return CompiledMethod.object(plan, targetType, creation, constructorArguments, assignments, dynamicSources,
                objectRootAdapter);
    }

    /** Select and validate the assignment strategy before any source is emitted. */
    private Assignment compileAssignment(MappingPlan plan, TargetPlan target, Value value,
                                         MappingPlan.Rule rule, GeneratedClass generated) {
        Assignment.Kind strategy = Assignment.Kind.REPLACE;
        CompiledNodeKind arrayTargetKind = null;
        if (types.nodeKind(target.type()).isOptional() && rule != null
                && (rule.arrayExplicit() || rule.objectExplicit())) {
            error(plan.method(), generated, "Optional target property is replaced as a value; container update policies do not apply: "
                    + target.expression());
            return null;
        }
        if (target.kind() == TargetPlan.Kind.PATH) {
            // Explicit paths are writes, not implicit in-place container updates.
            strategy = Assignment.Kind.PATH;
        } else if (plan.update()) {
            CompiledNodeKind kind = types.nodeKind(target.type());
            NodeAccess access = target.propertyAccess();
            if (kind.isArray()) {
                ArrayPolicy policy = plan.arrayPolicy(rule);
                if (!access.readable()) {
                    error(plan.method(), generated,
                            "array update target '" + target.expression() + "' must be readable");
                    return null;
                }
                CompiledNodeKind existingKind = types.nodeKind(access.readType());
                if (existingKind == CompiledNodeKind.ARRAY_SET && policy == ArrayPolicy.SET) {
                    error(plan.method(), generated, "ArrayPolicy.SET requires an indexed target");
                    return null;
                }
                if (access.readType().getKind() == TypeKind.ARRAY && policy == ArrayPolicy.ADD) {
                    error(plan.method(), generated, "ArrayPolicy.ADD cannot update a Java array in place");
                    return null;
                }
                if (types.writeElementType(access.readType()) == null) {
                    error(plan.method(), generated,
                            "array update target '" + target.expression() + "' element type is not writable");
                    return null;
                }
                if (!validateArrayContents(plan, existingKind, policy, generated)) return null;
                strategy = Assignment.Kind.ARRAY_UPDATE;
                arrayTargetKind = existingKind;
            } else if (kind == CompiledNodeKind.OBJECT_MAP || kind == CompiledNodeKind.OBJECT_JSON_OBJECT
                    || kind == CompiledNodeKind.OBJECT_JOJO) {
                ObjectPolicy policy = plan.objectPolicy(rule);
                if (kind != CompiledNodeKind.OBJECT_MAP && policy != ObjectPolicy.PUT) {
                    error(plan.method(), generated, "ObjectPolicy." + policy + " requires a Map target");
                    return null;
                }
                if (!access.readable()) {
                    error(plan.method(), generated,
                            "object update target '" + target.expression() + "' must be readable");
                    return null;
                }
                strategy = kind == CompiledNodeKind.OBJECT_MAP && value.kind() == Value.Kind.READ
                        && value.conversion().kind() == ConverterResolver.Conversion.Kind.CONTAINER
                        ? Assignment.Kind.DIRECT_MAP_UPDATE : Assignment.Kind.OBJECT_UPDATE;
            }
        }
        return new Assignment(strategy, target, value, rule, arrayTargetKind);
    }

    private boolean validateArrayContents(MappingPlan plan, CompiledNodeKind kind,
                                          ArrayPolicy policy, GeneratedClass generated) {
        if (kind == CompiledNodeKind.ARRAY_SET && policy == ArrayPolicy.SET) {
            error(plan.method(), generated, "ArrayPolicy.SET requires an indexed target");
            return false;
        }
        if (kind == CompiledNodeKind.ARRAY_ARRAY && policy == ArrayPolicy.ADD) {
            error(plan.method(), generated, "ArrayPolicy.ADD cannot grow a Java array");
            return false;
        }
        return true;
    }

    /*
     * --------------------------------------------------------------
     * Dynamic Sources
     * --------------------------------------------------------------
     */

    private List<DynamicSource> compileDynamicSources(MappingPlan plan, TypeMirror targetType,
                                                      List<ConstructorArgument> constructorArguments,
                                                      List<Assignment> assignments) {
        if (types.nodeKind(targetType) != CompiledNodeKind.OBJECT_JOJO) return Collections.emptyList();

        Map<VariableElement, Set<String>> excluded = new LinkedHashMap<>();
        Set<String> declaredTargets = context.properties.resolve(targetType).keySet();

        for (VariableElement source : plan.sources()) {
            LinkedHashSet<String> names = new LinkedHashSet<>();
            names.addAll(declaredTargets);
            excluded.put(source, names);
        }

        for (ConstructorArgument argument : constructorArguments) {
            consumeValue(excluded, argument.value());
        }

        for (Assignment assignment : assignments) {
            consumeValue(excluded, assignment.value());
        }

        /*
         * Ignored mappings do not produce Value instances, but their selected
         * source member is still consumed and must not fall through into the
         * JOJO dynamic namespace.
         */
        for (MappingPlan.Rule rule : plan.rules()) {
            if (!rule.ignore()) continue;

            String selector = rule.explicitSource() ? rule.source() : defaultSourceName(rule);
            consumeSelector(plan, excluded, selector);
        }

        List<DynamicSource> result = new ArrayList<>();

        for (VariableElement source : plan.sources()) {
            CompiledNodeKind kind = types.nodeKind(types.unwrapOptionalType(plan.sourceType(source)));

            switch (kind) {
            case OBJECT_MAP:
            case OBJECT_JSON_OBJECT:
            case OBJECT_JOJO:
            case COMPILE_TIME_UNKNOWN:
                    result.add(new DynamicSource(source, kind, excluded.get(source)));
                    break;

                default:
                    /*
                     * A POJO contributes only statically selected properties.
                     * JOJO is intentionally different: only its dynamic backing
                     * entries participate in the remainder copy.
                     */
                    break;
            }
        }

        return result;
    }

    private void consumeValue(Map<VariableElement, Set<String>> excluded, Value value) {

        if (value == null) return;

        if (value.kind() == Value.Kind.READ) {
            consumeRead(excluded, value.read());

            return;
        }

        for (Read read : value.inputs()) {
            consumeRead(excluded, read);
        }
    }

    private void consumeRead(Map<VariableElement, Set<String>> excluded, Read read) {
        if (read == null || read.steps().isEmpty()) return;

        PathSegment segment = read.steps().get(0).segment();
        if (!(segment instanceof PathSegment.Name)) return;

        Set<String> names = excluded.get(read.root());

        if (names != null) {
            names.add(((PathSegment.Name) segment).name);
        }
    }

    private void consumeSelector(MappingPlan plan, Map<VariableElement, Set<String>> excluded,
                                 String selector) {
        if (selector == null || selector.isEmpty()) return;

        SourceSelector selected = sourceSelector(plan, selector);
        String expression = selected.expression;

        String name = null;

        if (expression.isEmpty() || "$".equals(expression)) return;

        if (!isPath(expression)) {
            name = expression;

        } else {
            try {
                PathSegment[] segments = JsonPath.parse(expression).segments();

                if (segments.length > 1 && segments[1] instanceof PathSegment.Name) {
                    name = ((PathSegment.Name) segments[1]).name;
                }

            } catch (NodeException ignored) {
                return;
            }
        }

        if (name == null || name.isEmpty()) return;

        Set<String> names = excluded.get(selected.root);

        if (names != null) {
            names.add(name);
        }
    }

    /*
     * --------------------------------------------------------------
     * Root Mapping
     * --------------------------------------------------------------
     */

    private CompiledMethod compileRoot(MappingPlan plan, GeneratedClass generated) {

        if (plan.sources().size() != 1) {
            error(plan.method(), generated,
                    "root structural/container mapping requires exactly one source parameter");

            return null;
        }

        VariableElement source = plan.primarySource();
        TypeMirror declaredSourceType = plan.primarySourceType();
        TypeMirror sourceType = plan.update() ? types.unwrapOptionalType(declaredSourceType) : declaredSourceType;
        CompiledNodeKind targetKind = types.nodeKind(plan.targetType());

        if (plan.update() && converters.isCodecConversion(
                sourceType, plan.targetType())) {
            error(plan.method(), generated,
                    "root ValueCodec update is not supported: "
                            + sourceType + " -> " + plan.targetType()
                            + "; use a create mapper returning the converted value");
            return null;
        }

        if (plan.update() && targetKind == CompiledNodeKind.OBJECT_MAP &&
                types.nodeKind(sourceType) != CompiledNodeKind.OBJECT_MAP) {
            error(plan.method(), generated, "root Map update requires a declared Map source");

            return null;
        }

        if (plan.update() && !targetKind.isArray() && targetKind != CompiledNodeKind.OBJECT_MAP) {
            error(plan.method(), generated, "automatic root update requires an array-like or Map target: "
                    + plan.targetType());
            return null;
        }

        ConverterResolver.Conversion conversion;

        if (plan.update() && types.nodeKind(sourceType) == CompiledNodeKind.OBJECT_MAP &&
                targetKind == CompiledNodeKind.OBJECT_MAP) {
            conversion = ConverterResolver.Conversion.container(sourceType, plan.targetType());

        } else {
            conversion = converters.resolveRoot(plan, sourceType, plan.targetType(), generated);
        }

        if (conversion == null) return null;

        /*
         * The current mapper method itself is naturally a compatible local
         * mapper method. At the root that would recurse immediately, so replace
         * self-selection with the underlying structural/container strategy.
         */
        if (conversion.kind() == ConverterResolver.Conversion.Kind.METHOD &&
                conversion.method() == plan.method()) {
            conversion = rootFallbackConversion(plan, sourceType, plan.targetType(), generated);

            if (conversion == null) {
                error(plan.method(), generated,
                        "cannot resolve root mapping from " + sourceType + " to " + plan.targetType());

                return null;
            }
        }

        boolean arrayUpdate = plan.update() && targetKind.isArray();
        if (arrayUpdate) {
            if (types.writeElementType(plan.targetType()) == null) {
                error(plan.method(), generated, "root array update target element type is not writable");
                return null;
            }
            if (!validateArrayContents(plan, targetKind, plan.policy().arrays, generated)) return null;
        }

        CompiledMethod.RootKind rootKind = plan.create() ? CompiledMethod.RootKind.CREATE
                : arrayUpdate ? CompiledMethod.RootKind.ARRAY_UPDATE : CompiledMethod.RootKind.MAP_UPDATE;
        boolean guardNull = arrayUpdate
                ? context.metadata.externalNode(sourceType) != null
                : plan.create() && plan.targetType().getKind().isPrimitive()
                && (conversion.optionalConversion()
                || conversion.kind() == ConverterResolver.Conversion.Kind.SCALAR
                && context.metadata.externalNode(conversion.sourceType()) != null);
        return CompiledMethod.root(plan,
                new Read(source, new ResolvedPath(declaredSourceType, Collections.emptyList(), declaredSourceType)), conversion,
                rootKind, targetKind, guardNull);
    }

    private ConverterResolver.Conversion rootFallbackConversion(MappingPlan plan, TypeMirror source,
                                                                 TypeMirror target, GeneratedClass generated) {

        if (types.nodeKind(target).isOptional() && types.isCompileTimeUnknown(source)
                && plan.policy().raws == RawPolicy.CAST) {
            return ConverterResolver.Conversion.rawCast(source, target);
        }
        if (types.nodeKind(source).isOptional() || types.nodeKind(target).isOptional()) {
            return types.isObject(target) ? ConverterResolver.Conversion.optionalReuse(source, target)
                    : ConverterResolver.Conversion.optional(source, target);
        }
        if (converters.isExternalScalarConversion(source, target)) {
            return types.nodeKind(source) == CompiledNodeKind.COMPILE_TIME_UNKNOWN && plan.policy().raws == RawPolicy.CAST
                    ? ConverterResolver.Conversion.rawCast(source, target)
                    : ConverterResolver.Conversion.scalar(source, target);
        }
        if (converters.isCodecConversion(source, target)) return converters.resolveCodecConversion(plan, source, target, generated);
        ConverterResolver.Conversion externalTarget = converters.externalTargetConversion(source, target);
        if (externalTarget != null) {
            return types.nodeKind(source) == CompiledNodeKind.COMPILE_TIME_UNKNOWN && plan.policy().raws == RawPolicy.CAST
                    ? ConverterResolver.Conversion.rawCast(source, target) : externalTarget;
        }

        CompiledNodeKind sourceKind = types.nodeKind(source);
        CompiledNodeKind targetKind = types.nodeKind(target);

        if ((sourceKind.isArray() ||
                sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) &&
                targetKind.isArray()) {

            return ConverterResolver.Conversion.container(source, target);
        }

        if (sourceKind == CompiledNodeKind.OBJECT_MAP &&
                targetKind == CompiledNodeKind.OBJECT_MAP) {

            return ConverterResolver.Conversion.container(source, target);
        }

        if ((sourceKind.isObject() ||
                sourceKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) &&
                targetKind.isObject()) {

            return ConverterResolver.Conversion.structural(source, target);
        }

        return null;
    }

    private boolean isRootProjection(MappingPlan plan) {

        if (!plan.rules().isEmpty()) return false;

        /*
         * Reuse an assignable POJO regardless of its position in the mapping
         * graph. Explicit property rules and update methods still use normal
         * object mapping.
         */
        if (plan.create() && plan.sources().size() == 1 &&
                types.nodeKind(plan.targetType()) == CompiledNodeKind.OBJECT_POJO &&
                types.isAssignableBoxedGeneric(plan.primarySourceType(), plan.targetType())) {
            return true;
        }

        if (plan.create() && plan.sources().size() == 1 &&
                (context.metadata.externalNode(plan.targetType()) != null
                        || converters.isExternalScalarConversion(plan.primarySourceType(), plan.targetType()))) {
            return true;
        }

        // Root logical values do not have ordinary settable POJO members.
        if (plan.sources().size() == 1 && converters.isCodecConversion(
                plan.primarySourceType(), plan.targetType())) {
            return true;
        }

        CompiledNodeKind kind = types.nodeKind(plan.targetType());

        switch (kind) {
            case OBJECT_MAP:
            case OBJECT_JSON_OBJECT:

            case ARRAY_ARRAY:
            case ARRAY_LIST:
            case ARRAY_SET:
            case ARRAY_JSON_ARRAY:
            case ARRAY_JAJO:
                return true;

            default:
                return types.isOneOfType(plan.targetType());
        }
    }

    /*
     * --------------------------------------------------------------
     * Create
     * --------------------------------------------------------------
     */

    private boolean compileConstructorArguments(MappingPlan plan, CreatorPlan creation,
                                                Map<String, MappingPlan.Rule> explicit, Set<String> ignored,
                                                Set<String> consumed, List<ConstructorArgument> result,
                                                GeneratedClass generated) {
        ExecutableElement constructor = creation.executable();
        List<? extends VariableElement> parameters = constructor.getParameters();
        List<? extends TypeMirror> parameterTypes = creation.parameterTypes();

        for (int i = 0; i < parameters.size(); i++) {
            VariableElement parameter = parameters.get(i);
            TypeMirror parameterType = parameterTypes.get(i);
            String name = context.annotations.propertyName(parameter, parameter.getSimpleName().toString());
            MappingPlan.Rule rule = explicit.get(name);

            if (ignored.contains(name) || rule != null && rule.ignore()) {
                error(plan.method(), generated,
                        "constructor target cannot ignore required argument '" + name + "'");

                return false;
            }

            /*
             * A target path can never supply a constructor argument. Only an
             * exact plain target name participates here.
             */
            if (rule != null && rule.targetPath()) {
                rule = null;
            }

            Value value = resolveValue(plan, rule, name, parameterType, true, generated);

            if (value == null) {
                error(plan.method(), generated,
                        "cannot resolve source value for required constructor argument '" + name + "'");

                return false;
            }

            result.add(new ConstructorArgument(name, parameterType, value));

            consumed.add(name);
        }

        return true;
    }

    /*
     * --------------------------------------------------------------
     * Resolve Value
     * --------------------------------------------------------------
     */

    private Value resolveValue(MappingPlan plan, MappingPlan.Rule rule, String fallbackSource,
                               TypeMirror targetType, boolean required, GeneratedClass generated) {
        if (rule != null && rule.computed()) return resolveCompute(plan, rule, fallbackSource, targetType, generated);

        String selector = rule != null && !rule.source().isEmpty() ? rule.source() : fallbackSource;
        Read read = resolveRead(plan, selector, required, generated);

        if (read == null) return null;

        ConverterResolver.Conversion conversion = converters.resolve(plan, rule, read.type(), targetType, generated);

        if (conversion == null) return null;

        return Value.read(targetType, read, conversion);
    }

    private Value resolveCompute(MappingPlan plan, MappingPlan.Rule rule, String fallbackSource,
                                 TypeMirror targetType, GeneratedClass generated) {
        List<String> selectors = new ArrayList<>();
        String compute = rule.compute().trim();

        if (compute.contains("::") && !compute.startsWith("this::")) {
            error(plan.method(), generated, "compute method references support only this::defaultMethod: " + compute);

            return null;
        }

        if (compute.startsWith("this::")) {
            ExecutableElement helper = resolveComputeHelper(plan, compute.substring(6).trim(), generated);

            if (helper == null) return null;

            if (rule.sources().isEmpty() && rule.source().isEmpty()) {
                for (VariableElement parameter : helper.getParameters()) {
                    selectors.add(parameter.getSimpleName().toString());
                }
            }
        }

        if (selectors.isEmpty() && !rule.sources().isEmpty()) {
            selectors.addAll(rule.sources());

        } else if (selectors.isEmpty() && !rule.source().isEmpty()) {
            selectors.add(rule.source());

        } else if (selectors.isEmpty() && !compute.startsWith("this::") &&
                fallbackSource != null && !fallbackSource.isEmpty()) {
            selectors.add(fallbackSource);
        }

        if (selectors.isEmpty() && !compute.startsWith("this::")) {
            error(plan.method(), generated, "computed mapping for target '" + rule.target() + "' has no sources");

            return null;
        }

        List<Read> reads = new ArrayList<>();
        for (String selector : selectors) {
            Read read = resolveRead(plan, selector, true, generated);

            if (read == null) return null;

            reads.add(read);
        }

        return Value.compute(targetType, reads, rule.compute());
    }

    private ExecutableElement resolveComputeHelper(MappingPlan plan, String name, GeneratedClass generated) {

        if (name.isEmpty()) {
            error(plan.method(), generated, "compute method reference must use the form this::defaultMethod");

            return null;
        }

        ExecutableElement result = null;

        for (Element member : mapper.getEnclosedElements()) {
            if (member.getKind() != ElementKind.METHOD || !member.getSimpleName().contentEquals(name)) continue;

            ExecutableElement method = (ExecutableElement) member;

            if (!method.getModifiers()
                    .contains(Modifier.DEFAULT) ||
                    method.getReturnType()
                            .getKind() ==
                            TypeKind.VOID ||
                    !method.getTypeParameters()
                            .isEmpty()) {

                continue;
            }

            if (result != null) {
                error(plan.method(), generated, "compute helper method '" + name + "' is ambiguous");

                return null;
            }

            result = method;
        }

        if (result == null) {
            error(plan.method(), generated,
                    "compute helper method '" + name + "' must be a current-interface default method");
        }

        return result;
    }

    /*
     * --------------------------------------------------------------
     * Source Read
     * --------------------------------------------------------------
     */

    private Read resolveRead(MappingPlan plan, String selector, boolean required,
                             GeneratedClass generated) {
        if (selector == null || selector.isEmpty()) {

            if (required) {
                error(plan.method(), generated, "mapping source must not be empty");
            }

            return null;
        }

        SourceSelector resolved = sourceSelector(plan, selector);

        VariableElement root = resolved.root;
        String expression = resolved.expression;

        if (expression.isEmpty() || "$".equals(expression)) {
            TypeMirror rootType = plan.sourceType(root);
            return new Read(root, new ResolvedPath(rootType, Collections.emptyList(), rootType));
        }

        if (isPath(expression)) return resolvePathRead(plan, root, expression, required, generated);

        TypeMirror rootType = plan.sourceType(root);
        ResolvedStep step = context.paths.resolveStep(rootType,
                new PathSegment.Name(PathSegment.Root.INSTANCE, expression));
        NodeAccess access = step.access();

        if (access == null || !access.readable()) {

            if (required) {
                error(plan.method(), generated, "source '" + selector + "' is not readable");
            }

            return null;
        }

        return new Read(root, new ResolvedPath(rootType, Collections.singletonList(step), access.readType()));
    }

    private Read resolvePathRead(MappingPlan plan, VariableElement root, String expression,
                                 boolean required, GeneratedClass generated) {

        JsonPath path;

        try {
            path = JsonPath.parse(expression);

        } catch (NodeException e) {
            if (required) {
                error(plan.method(), generated,
                        "invalid source path '" + expression + "': " + e.getMessage());
            }

            return null;
        }

        ResolvedPath resolved = context.paths.resolve(plan.sourceType(root), path.segments(),
                (i, last, segment) -> {
                    if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Index) return true;
                    if (required) {
                        error(plan.method(), generated,
                                "source path '" + expression + "' supports only name and index segments");
                    }
                    return false;
                },
                (i, last, step) -> {
                    NodeAccess access = step.access();
                    if (access == null || !access.readable()) {
                        if (required) {
                            error(plan.method(), generated,
                                    "source path '" + expression + "' is not readable at segment " + i);
                        }
                        return null;
                    }
                    return access.readType();
                });
        return resolved == null ? null : new Read(root, resolved);
    }

    /**
     * Supports:
     *
     * <pre>
     * name
     * $.profile.name
     * /profile/name
     * user:name
     * user:$.profile.name
     * user:/profile/name
     * </pre>
     *
     * <p>Unqualified sources always use the first source parameter.</p>
     */
    private SourceSelector sourceSelector(MappingPlan plan, String selector) {
        int colon = selector.indexOf(':');

        if (colon > 0) {
            String prefix = selector.substring(0, colon);

            for (VariableElement source : plan.sources()) {
                if (source.getSimpleName().contentEquals(prefix)) return new SourceSelector(source, selector.substring(colon + 1));
            }
        }

        return new SourceSelector(plan.primarySource(), selector);
    }

    /*
     * --------------------------------------------------------------
     * Target Write
     * --------------------------------------------------------------
     */

    private TargetPlan resolveTarget(TypeMirror rootType, MappingPlan.Rule rule,
                                 GeneratedClass generated, ExecutableElement method) {

        if (!rule.targetPath()) {
            NodeAccess access = context.access.resolveName(rootType, rule.target());

            if (access == null) {
                error(method, generated, "unknown mapping target '" + rule.target() + "'");

                return null;
            }

            if (!access.writable()) {
                error(method, generated, "mapping target '" + rule.target() + "' is not writable");

                return null;
            }

            return TargetPlan.property(rule.target(), access);
        }

        JsonPath path;

        try {
            path = JsonPath.parse(rule.target());

        } catch (NodeException e) {
            error(method, generated, "invalid target path '" + rule.target() + "': " + e.getMessage());

            return null;
        }

        PathSegment[] segments = path.segments();

        if (segments.length <= 1) {
            error(method, generated, "target path must contain a non-root child");

            return null;
        }

        ResolvedPath resolved = context.paths.resolve(rootType, segments,
                (i, last, segment) -> {
                    if (segment instanceof PathSegment.Name) return true;
                    if (segment instanceof PathSegment.Index) {
                        if (rule.mode() == TargetPlan.WriteMode.ENSURE) {
                            error(method, generated, "@EnsureMapping does not support index target segments");
                            return false;
                        }
                        return true;
                    }
                    if (segment instanceof PathSegment.Append && last &&
                            rule.mode() == TargetPlan.WriteMode.STRICT) return true;
                    error(method, generated,
                            "unsupported target path segment at index " + i + " in '" + rule.target() + "'");
                    return false;
                },
                (i, last, step) -> {
                    NodeAccess access = step.access();
                    if (access == null) {
                        error(method, generated, "cannot resolve target path '" + rule.target() + "' at segment " + i);
                        return null;
                    }
                    if (last) {
                        if (!access.writable()) {
                            error(method, generated, "target path '" + rule.target() + "' is not writable");
                            return null;
                        }
                        return access.writeType();
                    }
                    if (!access.readable()) {
                        error(method, generated,
                                "target path '" + rule.target() + "' is not readable at segment " + i);
                        return null;
                    }
                    // Ensure may need to create and assign a missing intermediate OBNT node.
                    if (rule.mode() == TargetPlan.WriteMode.ENSURE && !access.writable()) {
                        error(method, generated, "@EnsureMapping target path '" + rule.target() +
                                "' contains a read-only intermediate segment");
                        return null;
                    }
                    return access.readType();
                });
        if (resolved == null) return null;
        if (rule.mode() != TargetPlan.WriteMode.ENSURE) return TargetPlan.path(rule.target(), rule.mode(), resolved);

        StandardCreatorResolver standard = new StandardCreatorResolver(context);
        List<TargetPlan.EnsureCreation> creations = new ArrayList<>();
        for (int i = 0; i < resolved.steps().size() - 1; i++) {
            NodeAccess access = resolved.steps().get(i).access();
            TypeMirror representation = context.access.ensureCreationType(access);
            if (representation == null) {
                error(method, generated, "@EnsureMapping intermediate read/write type mismatch: "
                        + access.readType() + " and " + access.writeType());
                return null;
            }
            CreatorPlan creator = standard.resolveEnsure(representation, true,
                    problem -> error(method, generated, problem));
            if (creator == null) return null;
            creations.add(new TargetPlan.EnsureCreation(representation, creator));
        }
        return TargetPlan.ensurePath(rule.target(), resolved, creations);
    }

    /*
     * --------------------------------------------------------------
     * Rule Helpers
     * --------------------------------------------------------------
     */

    private Map<String, MappingPlan.Rule> explicitRules(List<MappingPlan.Rule> rules) {
        Map<String, MappingPlan.Rule> result = new LinkedHashMap<>();

        for (MappingPlan.Rule rule : rules) {
            result.put(rule.target(), rule);
        }

        return result;
    }

    private Set<String> ignoredTargets(List<MappingPlan.Rule> rules) {
        Set<String> result = new LinkedHashSet<>();

        for (MappingPlan.Rule rule : rules) {
            if (rule.ignore()) {
                result.add(rule.target());
            }
        }

        return result;
    }

    /**
     * When source is omitted, use the target property name.
     *
     * <p>For a target path, only a final name segment has an obvious default
     * source name. Index/append paths therefore require source or compute.</p>
     */
    private String defaultSourceName(MappingPlan.Rule rule) {

        if (!rule.targetPath()) return rule.target();

        try {
            PathSegment[] segments = JsonPath.parse(rule.target()).segments();

            if (segments.length > 1) {
                PathSegment tail = segments[segments.length - 1];

                if (tail instanceof PathSegment.Name) return ((PathSegment.Name) tail).name;
            }
        } catch (NodeException ignored) {
            /*
             * Target validation reports the real diagnostic.
             */
        }

        return "";
    }

    private boolean isPath(String value) {
        return value != null && !value.isEmpty() && (value.charAt(0) == '$' || value.charAt(0) == '/');
    }

    private void error(Element element, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(element, generated.originName() + ": " + message);
    }

    /*
     * --------------------------------------------------------------
     * Compiled Model
     * --------------------------------------------------------------
     */

    /**
     * Fully validated mapper-method model.
     */
    static final class CompiledMethod {

        enum Kind {
            OBJECT,
            ROOT
        }

        enum RootKind { CREATE, ARRAY_UPDATE, MAP_UPDATE }

        private final Kind kind;
        final RootKind rootKind;
        final CompiledNodeKind rootTargetKind;
        final boolean guardRootConversionNull;
        final String objectRootAdapter;

        private final MappingPlan plan;

        private final TypeMirror targetType;

        private final CreatorPlan creation;

        private final List<ConstructorArgument> constructorArguments;

        private final List<Assignment> assignments;

        private final List<DynamicSource> dynamicSources;

        private final Read rootSource;

        private final ConverterResolver.Conversion rootConversion;

        private CompiledMethod(Kind kind, MappingPlan plan, TypeMirror targetType,
                               CreatorPlan creation,
                               List<ConstructorArgument> constructorArguments, List<Assignment> assignments,
                               List<DynamicSource> dynamicSources, Read rootSource,
                               ConverterResolver.Conversion rootConversion, RootKind rootKind,
                               CompiledNodeKind rootTargetKind, boolean guardRootConversionNull, String objectRootAdapter) {
            this.kind = kind;
            this.plan = plan;
            this.targetType = targetType;
            this.creation = creation;

            this.constructorArguments = constructorArguments == null
                    ? Collections.<ConstructorArgument>emptyList()
                    : Collections.unmodifiableList(new ArrayList<ConstructorArgument>(constructorArguments));

            this.assignments = assignments == null ? Collections.<Assignment>emptyList()
                    : Collections.unmodifiableList(new ArrayList<Assignment>(assignments));

            this.dynamicSources = dynamicSources == null ? Collections.<DynamicSource>emptyList()
                    : Collections.unmodifiableList(new ArrayList<DynamicSource>(dynamicSources));

            this.rootSource = rootSource;
            this.rootConversion = rootConversion;
            this.rootKind = rootKind;
            this.rootTargetKind = rootTargetKind;
            this.guardRootConversionNull = guardRootConversionNull;
            this.objectRootAdapter = objectRootAdapter;
        }

        static CompiledMethod object(MappingPlan plan, TypeMirror targetType,
                                     CreatorPlan creation,
                                     List<ConstructorArgument> constructorArguments, List<Assignment> assignments,
                                     List<DynamicSource> dynamicSources, String objectRootAdapter) {
            return new CompiledMethod(Kind.OBJECT, plan, targetType, creation,
                    constructorArguments, assignments, dynamicSources, null, null, null, null, false, objectRootAdapter);
        }

        static CompiledMethod root(MappingPlan plan, Read source, ConverterResolver.Conversion conversion,
                                   RootKind rootKind, CompiledNodeKind targetKind, boolean guardNull) {
            return new CompiledMethod(Kind.ROOT, plan, plan.targetType(), null,
                    null, null, null, source, conversion, rootKind, targetKind, guardNull, null);
        }

        Kind kind() {
            return kind;
        }

        MappingPlan plan() {
            return plan;
        }

        TypeMirror targetType() {
            return targetType;
        }

        CreatorPlan creation() {
            return creation;
        }

        List<ConstructorArgument> constructorArguments() {
            return constructorArguments;
        }

        List<Assignment> assignments() {
            return assignments;
        }

        List<DynamicSource> dynamicSources() {
            return dynamicSources;
        }

        Read rootSource() {
            return rootSource;
        }

        ConverterResolver.Conversion rootConversion() {
            return rootConversion;
        }
    }

    static final class ConstructorArgument {

        private final String name;
        private final TypeMirror type;
        private final Value value;

        ConstructorArgument(String name, TypeMirror type, Value value) {
            this.name = name;
            this.type = type;
            this.value = value;
        }

        String name() {
            return name;
        }

        TypeMirror type() {
            return type;
        }

        Value value() {
            return value;
        }
    }

    static final class Assignment {

        enum Kind {
            PATH, REPLACE, ARRAY_UPDATE, OBJECT_UPDATE, DIRECT_MAP_UPDATE
        }

        private final Kind kind;
        private final TargetPlan target;
        private final Value value;

        private final MappingPlan.Rule rule;
        final CompiledNodeKind arrayTargetKind;

        Assignment(Kind kind, TargetPlan target, Value value, MappingPlan.Rule rule, CompiledNodeKind arrayTargetKind) {
            this.kind = kind;
            this.target = target;
            this.value = value;
            this.rule = rule;
            this.arrayTargetKind = arrayTargetKind;
        }

        Kind kind() {
            return kind;
        }

        TargetPlan target() {
            return target;
        }

        Value value() {
            return value;
        }

        MappingPlan.Rule rule() {
            return rule;
        }
    }

    static final class DynamicSource {

        private final VariableElement source;
        private final CompiledNodeKind kind;
        private final Set<String> excludedNames;

        DynamicSource(VariableElement source, CompiledNodeKind kind, Set<String> excludedNames) {
            this.source = source;
            this.kind = kind;
            this.excludedNames = excludedNames == null ? Collections.<String>emptySet()
                    : Collections.unmodifiableSet(new LinkedHashSet<String>(excludedNames));
        }

        VariableElement source() {
            return source;
        }

        CompiledNodeKind kind() {
            return kind;
        }

        Set<String> excludedNames() {
            return excludedNames;
        }
    }

    static final class Value {

        enum Kind {
            READ,
            COMPUTE
        }

        private final Kind kind;
        private final TypeMirror type;

        private final Read read;

        private final ConverterResolver.Conversion conversion;

        private final List<Read> inputs;

        private final String compute;

        private Value(Kind kind, TypeMirror type, Read read, ConverterResolver.Conversion conversion,
                      List<Read> inputs, String compute) {
            this.kind = kind;
            this.type = type;
            this.read = read;
            this.conversion = conversion;

            this.inputs = inputs == null ? Collections.<Read>emptyList()
                    : Collections.unmodifiableList(new ArrayList<Read>(inputs));

            this.compute = compute;
        }

        static Value read(TypeMirror targetType, Read read, ConverterResolver.Conversion conversion) {
            return new Value(Kind.READ, targetType, read, conversion, null, null);
        }

        static Value compute(TypeMirror targetType, List<Read> inputs, String compute) {
            return new Value(Kind.COMPUTE, targetType, null, null, inputs, compute);
        }

        Kind kind() {
            return kind;
        }

        TypeMirror type() {
            return type;
        }

        Read read() {
            return read;
        }

        ConverterResolver.Conversion conversion() {
            return conversion;
        }

        List<Read> inputs() {
            return inputs;
        }

        String compute() {
            return compute;
        }
    }

    static final class Read {

        private final VariableElement root;
        private final ResolvedPath path;

        Read(VariableElement root, ResolvedPath path) {
            this.root = root;
            this.path = path;
        }

        VariableElement root() {
            return root;
        }

        TypeMirror rootType() {
            return path.rootType();
        }

        List<ResolvedStep> steps() {
            return path.steps();
        }

        TypeMirror type() {
            return path.resultType();
        }

        boolean rootValue() {
            return path.steps().isEmpty();
        }

        /** A transparent owner may be absent even when its Java reference exists. */
        boolean hasOptionalOwner(TypeSystem types) {
            for (ResolvedStep step : steps()) {
                if (types.nodeKind(step.ownerType()).isOptional()) return true;
            }
            return false;
        }
    }

    private static final class SourceSelector {

        final VariableElement root;
        final String expression;

        SourceSelector(VariableElement root, String expression) {
            this.root = root;
            this.expression = expression;
        }
    }
}
