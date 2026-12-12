package org.sjf4j.processor.creator;

import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Standard compiled construction rules shared by mapping and binding.
 *
 * <p>Selection preserves the existing mapper contract: record canonical
 * constructor, public no-args constructor, or exactly one public constructor.
 * Binding-specific creator annotation selection is handled by resolveBinding.</p>
 */
public final class StandardCreatorResolver {

    private final CompilationContext context;
    private final TypeSystem types;

    public StandardCreatorResolver(CompilationContext context) {
        this.context = context;
        this.types = context.types;
    }

    /**
     * Resolves a standard construction strategy, reporting diagnostics through
     * the caller so that its generated class can be invalidated as appropriate.
     */
    public CreatorPlan resolve(TypeMirror workingType,
                               String explicitCreatorHint, Consumer<String> error) {
        workingType = types.concrete(workingType);
        TypeElement type = types.typeElement(workingType);

        if (type == null) {
            error.accept("cannot create target type " + workingType);
            return null;
        }
        if (type.getKind() == ElementKind.INTERFACE) {
            error.accept("target type " + workingType + " is an interface and requires " + explicitCreatorHint);
            return null;
        }
        if (type.getModifiers().contains(Modifier.ABSTRACT)) {
            error.accept("target type " + workingType + " is abstract and requires " + explicitCreatorHint);
            return null;
        }
        if (!isTypeAccessible(type)) {
            error.accept("target type " + workingType + " is not accessible from generated code");
            return null;
        }

        if (isNonStaticInner(type)) {
            error.accept("target type " + workingType + " is a non-static inner class");
            return null;
        }

        List<ExecutableElement> constructors = constructors(type);
        if ("RECORD".equals(type.getKind().name())) {
            ExecutableElement canonical = recordConstructor(type, constructors);
            if (canonical == null) {
                error.accept("cannot resolve canonical constructor for record " + workingType);
                return null;
            }
            if (!isMemberAccessible(canonical)) {
                error.accept("Creator is not accessible from generated code: " + canonical);
                return null;
            }
            return constructorPlan(workingType, canonical);
        }

        // An implicit no-args constructor is available when none is declared.
        if (constructors.isEmpty()) return CreatorPlan.noArgs(workingType, null);

        List<ExecutableElement> publicConstructors = new ArrayList<>();
        for (ExecutableElement constructor : constructors) {
            if (!constructor.getModifiers().contains(Modifier.PUBLIC)) continue;
            if (constructor.getParameters().isEmpty()) return CreatorPlan.noArgs(workingType, constructor);
            publicConstructors.add(constructor);
        }
        if (publicConstructors.size() == 1) return constructorPlan(workingType, publicConstructors.get(0));

        error.accept("target type " + workingType +
                (publicConstructors.isEmpty()
                        ? " has no public constructor"
                        : " has multiple public constructors and no public no-args constructor"));
        return null;
    }

    /**
     * Binding-specific creator selection. Explicit {@code @NodeCreator} or Jackson 2/3
     * {@code @JsonCreator} wins over the no-args path. Unannotated argument constructors
     * remain unsupported; mapper creator selection is unchanged.
     */
    public CreatorPlan resolveBinding(TypeMirror targetType, Consumer<String> error) {
        TypeMirror target = types.concrete(targetType);
        TypeElement type = types.typeElement(target);
        if (type == null || !isTypeAccessible(type)) {
            error.accept("Creator target is not accessible from generated code: " + target);
            return null;
        }
        ExecutableElement selected = null;
        for (Element enclosed : type.getEnclosedElements()) {
            if (enclosed.getKind() != ElementKind.CONSTRUCTOR
                    && enclosed.getKind() != ElementKind.METHOD) continue;
            ExecutableElement candidate = (ExecutableElement) enclosed;
            if (candidate.getAnnotation(NodeCreator.class) == null
                    && !context.annotations.hasJacksonCreator(candidate)) continue;
            if (selected != null) {
                boolean bothNodeCreators = selected.getAnnotation(NodeCreator.class) != null
                        && candidate.getAnnotation(NodeCreator.class) != null;
                error.accept((bothNodeCreators ? "multiple @NodeCreator definitions for "
                        : "multiple creator definitions for ") + target);
                return null;
            }
            selected = candidate;
        }
        if (selected == null) {
            CreatorPlan standard = resolve(target, "@NodeCreator or @JsonCreator", error);
            if (standard == null) return null;
            if (standard.kind() != CreatorPlan.Kind.NO_ARGS
                    && !"RECORD".equals(type.getKind().name())) {
                error.accept("read binding requires a public no-args constructor or explicit @NodeCreator or @JsonCreator: " + target);
                return null;
            }
            return bindingInvocation(standard, error);
        }

        if (!isMemberAccessible(selected)) {
            error.accept("Creator is not accessible from generated code: " + selected);
            return null;
        }
        if (selected.getKind() == ElementKind.CONSTRUCTOR) {
            if (type.getModifiers().contains(Modifier.ABSTRACT) || isNonStaticInner(type)) {
                error.accept("Creator target cannot be directly instantiated: " + target);
                return null;
            }
            return bindingInvocation(constructorPlan(target, selected), error);
        }
        if (!selected.getModifiers().contains(Modifier.STATIC)
                || selected.getReturnType().getKind() == TypeKind.VOID
                || !context.typeUtils.isAssignable(selected.getReturnType(), target)) {
            error.accept("Creator factory must be static and return " + target + ": " + selected);
            return null;
        }
        return bindingInvocation(CreatorPlan.factory(target, selected,
                resolvedParameterTypes(target, selected)), error);
    }

    private CreatorPlan bindingInvocation(CreatorPlan plan, Consumer<String> error) {
        String problem = invocationProblem(plan, java.util.Collections.singletonList(
                context.elements.getTypeElement("java.io.IOException").asType()));
        if (problem == null) return plan;
        error.accept(problem);
        return null;
    }

    private CreatorPlan constructorPlan(TypeMirror workingType,
                                        ExecutableElement constructor) {
        return CreatorPlan.constructor(workingType, constructor,
                resolvedParameterTypes(workingType, constructor));
    }

    private List<? extends TypeMirror> resolvedParameterTypes(TypeMirror owner, ExecutableElement constructor) {
        if (owner instanceof DeclaredType) {
            try {
                ExecutableType type = (ExecutableType) context.typeUtils.asMemberOf((DeclaredType) owner, constructor);
                return new ArrayList<>(type.getParameterTypes());
            } catch (IllegalArgumentException ignored) {
                // Fall through to the declared parameter types.
            }
        }
        List<TypeMirror> result = new ArrayList<>();
        for (VariableElement parameter : constructor.getParameters()) {
            result.add(parameter.asType());
        }
        return result;
    }

    private static List<ExecutableElement> constructors(TypeElement type) {
        List<ExecutableElement> result = new ArrayList<>();
        for (Element element : type.getEnclosedElements()) {
            if (element.getKind() == ElementKind.CONSTRUCTOR) {
                result.add((ExecutableElement) element);
            }
        }
        return result;
    }

    private static ExecutableElement recordConstructor(TypeElement type, List<ExecutableElement> constructors) {
        List<Element> components = new ArrayList<>();
        for (Element element : type.getEnclosedElements()) {
            if ("RECORD_COMPONENT".equals(element.getKind().name())) {
                components.add(element);
            }
        }
        for (ExecutableElement constructor : constructors) {
            List<? extends VariableElement> parameters = constructor.getParameters();
            if (parameters.size() != components.size()) continue;
            boolean match = true;
            for (int i = 0; i < parameters.size(); i++) {
                if (!parameters.get(i).getSimpleName().contentEquals(components.get(i).getSimpleName())) {
                    match = false;
                    break;
                }
            }
            if (match) return constructor;
        }
        return null;
    }

    /** The shared default implementation, independent of operation eligibility. */
    public TypeMirror defaultContainerType(CompiledNodeKind kind) {
        return context.elements.getTypeElement(defaultContainerName(kind)).asType();
    }

    static String defaultContainerName(CompiledNodeKind kind) {
        switch (kind) {
            case ARRAY_LIST: return "java.util.ArrayList";
            case ARRAY_SET: return "java.util.LinkedHashSet";
            case OBJECT_MAP: return "java.util.LinkedHashMap";
            default: throw new IllegalArgumentException("not a default collection kind: " + kind);
        }
    }

    /**
     * Resolves no-arg materialization of a missing path owner. Optional layers
     * are representation only; the creator constructs their innermost content.
     */
    public CreatorPlan resolveEnsure(TypeMirror representation, boolean objectShape,
                                     Consumer<String> error) {
        TypeMirror type = representation;
        if (types.nodeKind(type).isOptional()) {
            type = types.optionalConstructionType(type);
            if (type == null || !types.isFullyConcrete(type)) {
                error.accept("Cannot create ensure intermediate Optional content for " + representation);
                return null;
            }
        }
        if (type.getKind() == TypeKind.ARRAY) {
            error.accept("Cannot create ensure intermediate array container for " + type);
            return null;
        }
        TypeMirror map = context.elements.getTypeElement("java.util.Map").asType();
        TypeMirror list = context.elements.getTypeElement("java.util.List").asType();
        TypeMirror jsonArray = context.elements.getTypeElement("org.sjf4j.JsonArray").asType();
        if (types.isObject(type)) {
            type = defaultContainerType(objectShape ? CompiledNodeKind.OBJECT_MAP : CompiledNodeKind.ARRAY_LIST);
        } else if (objectShape && types.isSameErasure(type, map)) {
            type = defaultContainerType(CompiledNodeKind.OBJECT_MAP);
        } else if (!objectShape && types.isSameErasure(type, list)) {
            type = defaultContainerType(CompiledNodeKind.ARRAY_LIST);
        } else if (!objectShape && !types.isAssignableErasure(type, list)
                && !types.isAssignableErasure(type, jsonArray) && !types.isExternalNode(type)) {
            error.accept("Unsupported ensure intermediate array container type " + type);
            return null;
        }

        TypeMirror target = type;
        CreatorPlan plan = resolveNoArgs(target, problem -> error.accept("Ensure intermediate type " + target + " " + problem));
        if (plan == null) return null;
        String problem = invocationProblem(plan, java.util.Collections.emptyList());
        if (problem == null) return plan;
        error.accept(problem);
        return null;
    }

    /** Resolve an accessible direct no-arg constructor; no factory selection. */
    public CreatorPlan resolveNoArgs(TypeMirror target, Consumer<String> error) {
        TypeElement type = types.typeElement(target);
        String problem = null;
        if (type == null) problem = "is not a declared type";
        else if (type.getKind().isInterface() || type.getModifiers().contains(Modifier.ABSTRACT))
            problem = "is abstract or an interface";
        else if (isNonStaticInner(type)) problem = "is a non-static inner class";
        else if (!isTypeAccessible(type)) problem = "is not accessible from generated code";
        else {
            List<ExecutableElement> constructors = constructors(type);
            if (constructors.isEmpty()) return CreatorPlan.noArgs(target, null);
            for (ExecutableElement constructor : constructors) {
                if (constructor.getParameters().isEmpty() && isMemberAccessible(constructor)) {
                    return CreatorPlan.noArgs(target, constructor);
                }
            }
            problem = "must have an accessible no-arg constructor";
        }
        error.accept(problem);
        return null;
    }

    /** Reject checked exceptions that the generated invocation boundary cannot handle. */
    public String invocationProblem(CreatorPlan plan, List<? extends TypeMirror> allowed) {
        ExecutableElement executable = plan.executable();
        if (executable == null) return null;
        TypeMirror owner = plan.kind() == CreatorPlan.Kind.FACTORY
                && !executable.getModifiers().contains(Modifier.STATIC)
                ? context.owner.asType() : plan.targetType();
        List<? extends TypeMirror> thrown = executable.getThrownTypes();
        if (owner instanceof DeclaredType) {
            try {
                thrown = ((ExecutableType) context.typeUtils.asMemberOf((DeclaredType) owner, executable)).getThrownTypes();
            } catch (IllegalArgumentException ignored) {
                // Static factory owners may differ from the result type.
            }
        }
        TypeMirror runtimeException = context.elements.getTypeElement("java.lang.RuntimeException").asType();
        TypeMirror error = context.elements.getTypeElement("java.lang.Error").asType();
        for (TypeMirror exception : thrown) {
            if (types.isAssignable(exception, runtimeException) || types.isAssignable(exception, error)) continue;
            boolean handled = false;
            for (TypeMirror boundary : allowed) {
                if (types.isAssignable(exception, boundary)) {
                    handled = true;
                    break;
                }
            }
            if (!handled) return "creator declares unsupported checked exception " + exception + ": " + executable;
        }
        return null;
    }

    private static boolean isNonStaticInner(TypeElement type) {
        return type.getNestingKind() == NestingKind.MEMBER && !type.getModifiers().contains(Modifier.STATIC);
    }

    private boolean isMemberAccessible(ExecutableElement member) {
        Set<Modifier> modifiers = member.getModifiers();
        return !modifiers.contains(Modifier.PRIVATE)
                && (modifiers.contains(Modifier.PUBLIC)
                || context.elements.getPackageOf(member).equals(context.elements.getPackageOf(context.owner)));
    }

    /** Checks accessibility from the actual generated interface's package. */
    public boolean isTypeAccessible(TypeElement type) {
        PackageElement generatedPackage = context.elements.getPackageOf(context.owner);
        for (Element current = type; current instanceof TypeElement; current = current.getEnclosingElement()) {
            TypeElement currentType = (TypeElement) current;
            Set<Modifier> modifiers = currentType.getModifiers();
            if (modifiers.contains(Modifier.PRIVATE)) return false;
            if (!modifiers.contains(Modifier.PUBLIC)
                    && !context.elements.getPackageOf(currentType).equals(generatedPackage)) {
                return false;
            }
        }
        return true;
    }
}
