package org.sjf4j.processor.path;

import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.creator.StandardCreatorResolver;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.ResolvedStep;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.processor.type.CompiledNodeKind;

import org.sjf4j.processor.path.PathPlan.Step;
import org.sjf4j.processor.creator.CreatorPlan;
import org.sjf4j.processor.discovery.ExternalNodeMetadata;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Compiles analyzed Get/Put paths into immutable plans, without emitting Java. */
final class PathCompiler {

    private final CompilationContext context;
    private final TypeSystem types;
    private final StandardCreatorResolver creators;

    private final TypeMirror stringType;

    PathCompiler(CompilationContext context) {
        this.context = context;
        this.types = context.types;
        this.creators = new StandardCreatorResolver(context);

        this.stringType = type(String.class.getName());
    }

    /*
     * --------------------------------------------------------------
     * Compile
     * --------------------------------------------------------------
     */

    PathPlan.Get compileGet(
            NavigatorPlan.Get plan,
            GeneratedClass generated) {

        if (isWireValue(plan.root.asType())
                || isWireValue(plan.method.getReturnType())) {
            error(plan.method, generated, "@GetByPath cannot use WireValue; it is not an OBNT node");
            return null;
        }

        TypeMirror currentType = plan.root.asType();
        List<Step> steps = new ArrayList<>();
        PathSegment[] segments = plan.path.segments();

        for (int i = 1; i < segments.length; i++) {
            Step step = resolveStep(currentType, segments[i], plan.pathParameters,
                    plan.method, generated, "@GetByPath", false);

            if (step == null) return null;

            if (step.resolved.access() == null ||
                    !step.resolved.access().readable()) {

                accessError(
                        plan.method,
                        generated,
                        currentType,
                        step,
                        true);

                return null;
            }

            steps.add(step);

            currentType = step.resultType;
            if (isWireValue(currentType)) {
                error(plan.method, generated, "@GetByPath cannot select WireValue; it is not an OBNT node");
                return null;
            }
        }

        TypeMirror projected = types.optionalProjectionType(currentType, plan.method.getReturnType());
        if (!types.isAssignableBoxedGeneric(
                projected,
                plan.method.getReturnType())) {

            error(
                    plan.method,
                    generated,
                    "@GetByPath return type mismatch: cannot assign " +
                            projected +
                            " to " +
                            plan.method.getReturnType());

            return null;
        }

        return new PathPlan.Get(plan, steps, currentType);
    }

    /*
     * --------------------------------------------------------------
     * Compile Put
     * --------------------------------------------------------------
     */

    PathPlan.Put compilePut(
            NavigatorPlan.Put plan,
            GeneratedClass generated) {

        if (types.nodeKind(plan.root.asType()) == CompiledNodeKind.WIRE_VALUE
                || isWireValue(plan.value.asType())) {
            error(plan.method, generated, plan.annotation + " cannot use WireValue; it is not an OBNT node");
            return null;
        }

        TypeMirror currentType = plan.root.asType();
        PathSegment[] segments = plan.path.segments();
        List<Step> steps = new ArrayList<>();

        /*
         * Phase 1:
         * resolve the complete intermediate path.
         */
        for (int i = 1; i < segments.length - 1; i++) {
            PathSegment segment = segments[i];
            Step step = resolveStep(currentType, segment, plan.pathParameters,
                    plan.method, generated, plan.annotation, segment instanceof PathSegment.Append);

            if (step == null) return null;

            if (segment instanceof PathSegment.Append) {
                if (!plan.ensure) {
                    error(
                            plan.method,
                            generated,
                            plan.annotation +
                                    " append segment must be the final path segment");
                    return null;
                }

                if (step.resolved.access() == null ||
                        !step.resolved.access().writable()) {

                    accessError(
                            plan.method,
                            generated,
                            currentType,
                            step,
                            false);

                    return null;
                }

            } else {
                if (step.resolved.access() == null ||
                        !step.resolved.access().readable()) {

                    accessError(
                            plan.method,
                            generated,
                            currentType,
                            step,
                            true);

                    return null;
                }

                if (plan.ensure &&
                        (step.resolved.access().kind() == NodeAccess.Kind.LIST ||
                                step.resolved.access().kind() == NodeAccess.Kind.MAP) &&
                        step.resolved.access().writeType() == null) {

                    error(
                            plan.method,
                            generated,
                            plan.annotation +
                                    " cannot materialize through wildcard container " +
                                    step.resolved.ownerType());

                    return null;
                }

            }

            steps.add(step);

            currentType = step.resultType;
        }

        /*
         * Resolve final write target.
         */
        Step target = resolveStep(currentType, segments[segments.length - 1],
                plan.pathParameters, plan.method, generated, plan.annotation, true);

        if (target == null) return null;

        if (target.resolved.access() == null ||
                !target.resolved.access().writable()) {

            accessError(
                    plan.method,
                    generated,
                    currentType,
                    target,
                    false);

            return null;
        }

        if (plan.ifAbsent &&
                !(target.resolved.segment() instanceof PathSegment.Append)) {

            if (!target.resolved.access().readable()) {
                accessError(
                        plan.method,
                        generated,
                        currentType,
                        target,
                        true);

                return null;
            }

            /*
             * Primitive values cannot represent absence.
             */
            if (target.resolved.access()
                    .readType()
                    .getKind()
                    .isPrimitive()) {

                error(
                        plan.method,
                        generated,
                        plan.annotation +
                                " cannot target primitive value " +
                                target.resolved.access().readType());

                return null;
            }
        }

        TypeMirror valueType = target.resolved.access().writeType();

        if (!types.isAssignableBoxedGeneric(
                plan.value.asType(),
                valueType)) {

            error(
                    plan.method,
                    generated,
                    plan.annotation +
                            " value type mismatch: cannot assign " +
                            plan.value.asType() +
                            " to " +
                            valueType);

            return null;
        }

        TypeMirror oldType = target.oldType;

        if (!validatePutReturn(
                plan,
                target,
                oldType,
                generated)) {

            return null;
        }

        /*
         * Phase 2:
         * now that the whole path is structurally valid, prepare allocation
         * expressions needed by ensure traversal.
         */
        if (plan.ensure &&
                !prepareEnsureCreations(
                        plan,
                        steps,
                        target,
                        generated)) {

            return null;
        }

        return new PathPlan.Put(plan, steps, target);
    }

    private boolean validatePutReturn(
            NavigatorPlan.Put plan,
            Step target,
            TypeMirror oldType,
            GeneratedClass generated) {

        TypeMirror returnType = plan.method.getReturnType();

        if (returnType.getKind() == TypeKind.VOID) return true;

        /*
         * Append has no old value.
         */
        if (oldType == null) {
            if (returnType.getKind().isPrimitive()) {
                error(
                        plan.method,
                        generated,
                        plan.annotation +
                                " return type mismatch: append returns null");

                return false;
            }

            return true;
        }

        if (!types.isAssignableBoxedGeneric(
                oldType,
                returnType)) {

            error(
                    plan.method,
                    generated,
                    plan.annotation +
                            " return type mismatch: cannot assign " +
                            oldType +
                            " to " +
                            returnType);

            return false;
        }

        /*
         * A primitive method return cannot represent any nullable result.
         *
         * Reference-valued properties/containers may return null as the old
         * value. Conditional put variants may also return null without writing.
         */
        if (returnType.getKind().isPrimitive()) {
            boolean nullable = plan.ifParentPresent || plan.ifAbsent || !oldType.getKind().isPrimitive();

            if (nullable) {
                error(
                        plan.method,
                        generated,
                        plan.annotation +
                                " primitive return type cannot represent a null old value");

                return false;
            }
        }

        return true;
    }

    /*
     * --------------------------------------------------------------
     * Ensure
     * --------------------------------------------------------------
     */

    private boolean prepareEnsureCreations(
            NavigatorPlan.Put plan,
            List<Step> steps,
            Step target,
            GeneratedClass generated) {

        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            // Runtime write metadata determines the actual child type for dynamic owners.
            if (step.resolved.access().kind() == NodeAccess.Kind.DYNAMIC) continue;

            PathSegment next =
                    i + 1 < steps.size()
                            ? steps.get(i + 1).resolved.segment()
                            : target.resolved.segment();

            if (step.resolved.segment() instanceof PathSegment.Append) {
                Step created = planCreation(step, step.resultType, next, plan, generated);
                if (created == null) return false;
                steps.set(i, created);

                continue;
            }

            if (step.resultType.getKind().isPrimitive() ||
                    !step.resolved.access().writable()) {

                continue;
            }

            TypeMirror createType = ensureCreationType(step, plan.method, generated);

            if (createType == null) return false;

            Step created = planCreation(step, createType, next, plan, generated);
            if (created == null) return false;
            steps.set(i, created);
        }

        return true;
    }

    /**
     * Selects a type that is both valid as the created runtime child and can be
     * assigned through the write side of the access.
     */
    private TypeMirror ensureCreationType(
            Step step,
            ExecutableElement method,
            GeneratedClass generated) {

        NodeAccess access = step.resolved.access();
        TypeMirror type = context.access.ensureCreationType(access);
        if (type == null) {
            error(method, generated, "Ensure intermediate read/write type mismatch on "
                    + step.resolved.ownerType() + ": cannot reconcile "
                    + access.readType() + " and " + access.writeType());
        }
        return type;
    }

    /*
     * --------------------------------------------------------------
     * Resolve
     * --------------------------------------------------------------
     */

    private Step resolveStep(
            TypeMirror ownerType,
            PathSegment segment,
            Map<String, VariableElement> parameters,
            ExecutableElement method,
            GeneratedClass generated,
            String annotation,
            boolean write) {

        TypeMirror accessOwner = context.access.readOwnerType(ownerType);
        if (context.types.nodeKind(accessOwner).isValueCodec()) {
            error(method, generated, annotation + " cannot traverse logical value type " + ownerType);
            return null;
        }
        ResolvedStep resolved;
        VariableElement parameter = null;

        if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Index ||
                segment instanceof PathSegment.Append) {
            resolved = context.paths.resolveStep(ownerType, segment);

        } else if (segment instanceof PathSegment.Param) {
            String name = ((PathSegment.Param) segment).param;
            parameter = parameters.get(name);

            if (parameter == null) {
                error(
                        method,
                        generated,
                        annotation +
                                " path parameter '{" +
                                name +
                                "}' has no matching method parameter");

                return null;
            }

            if (isString(parameter.asType())) {
                resolved = context.paths.resolveParameter(ownerType, (PathSegment.Param) segment, true);

            } else if (parameter.asType().getKind() ==
                    TypeKind.INT) {

                resolved = context.paths.resolveParameter(ownerType, (PathSegment.Param) segment, false);

            } else {
                error(
                        method,
                        generated,
                        annotation +
                                " path parameter '" +
                                parameter.getSimpleName() +
                                "' must be String or int");

                return null;
            }

        } else {
            error(
                    method,
                    generated,
                    annotation +
                            " contains unsupported path segment " +
                            segment);

            return null;
        }

        NodeAccess access = resolved.access();
        if (access != null &&
                access.kind() == NodeAccess.Kind.MAP &&
                !types.hasSafeStringPathKey(accessOwner)) {

            TypeMirror key = types.mapDeclaredKeyType(accessOwner);

            error(
                    method,
                    generated,
                    annotation +
                            " cannot use a String path key with Map key type " +
                            (key == null ? "raw" : key));

            return null;
        }

        TypeMirror resultType = access == null ? null
                : write ? access.writeType() : access.readType();
        TypeMirror oldType = access == null || segment instanceof PathSegment.Append ? null
                : access.readable() ? access.readType() : types.objectType();
        return new Step(resolved, parameter, resultType, oldType, null, null, null, false);
    }

    /*
     * --------------------------------------------------------------
     * Create
     * --------------------------------------------------------------
     */

    private Step planCreation(Step step, TypeMirror type, PathSegment next,
                              NavigatorPlan.Put plan, GeneratedClass generated) {
        boolean objectShape = isObjectSegment(next, plan.pathParameters);
        TypeMirror content = types.optionalConstructionType(type);
        if (content != null && types.isExternalNode(content) && types.isFullyConcrete(content)) {
            ExternalNodeMetadata adapter = context.metadata.externalNode(content);
            return step.withCreation(null, type, adapter == null ? null : adapter.reference(), objectShape);
        }
        CreatorPlan creation = creators.resolveEnsure(type, objectShape,
                problem -> error(plan.method, generated, problem));
        return creation == null ? null : step.withCreation(creation, type, null, objectShape);
    }

    private boolean isObjectSegment(
            PathSegment segment,
            Map<String, VariableElement> parameters) {

        if (segment instanceof PathSegment.Name) return true;

        if (segment instanceof PathSegment.Param) {
            VariableElement parameter = parameters.get(((PathSegment.Param) segment).param);

            return parameter != null &&
                    isString(
                            parameter.asType());
        }

        return false;
    }

    private boolean isString(TypeMirror type) {
        return types.isSameErasure(type, stringType);
    }

    private void accessError(
            ExecutableElement method,
            GeneratedClass generated,
            TypeMirror ownerType,
            Step step,
            boolean read) {

        String mode = read ? "readable" : "writable";

        if (step.resolved.segment() instanceof PathSegment.Name) {
            error(
                    method,
                    generated,
                    "Cannot resolve " +
                            mode +
                            " property '" +
                            ((PathSegment.Name)
                                    step.resolved.segment()).name +
                            "' on " +
                            ownerType);

            return;
        }

        if (step.resolved.segment() instanceof PathSegment.Append) {
            error(
                    method,
                    generated,
                    "Cannot append on " +
                            ownerType);

            return;
        }

        if (step.resolved.segment() instanceof PathSegment.Index) {
            error(
                    method,
                    generated,
                    "Cannot resolve " +
                            mode +
                            " index [" +
                            ((PathSegment.Index)
                                    step.resolved.segment()).index +
                            "] on " +
                            ownerType);

            return;
        }

        if (step.resolved.segment() instanceof PathSegment.Param) {
            String name = ((PathSegment.Param) step.resolved.segment()).param;

            if (step.parameter != null &&
                    isString(
                            step.parameter.asType())) {

                error(
                        method,
                        generated,
                        "Cannot resolve " +
                                mode +
                                " dynamic member '{" +
                                name +
                                "}' on " +
                                ownerType);

            } else {
                error(
                        method,
                        generated,
                        "Cannot resolve " +
                                mode +
                                " dynamic index '{" +
                                name +
                                "}' on " +
                                ownerType);
            }

            return;
        }

        error(
                method,
                generated,
                "Cannot resolve " +
                        mode +
                        " path access on " +
                        ownerType);
    }

    private void error(
            Element element,
            GeneratedClass generated,
            String message) {

        generated.invalidate();

        context.error(
                element,
                generated.originName() +
                        ": " +
                        message);
    }

    private boolean isWireValue(TypeMirror type) {
        while (types.nodeKind(type).isOptional()) {
            type = context.access.readOwnerType(type);
        }
        return types.nodeKind(type) == CompiledNodeKind.WIRE_VALUE;
    }

    private TypeMirror type(String qualifiedName) {
        return context.elements.getTypeElement(qualifiedName).asType();
    }
}
