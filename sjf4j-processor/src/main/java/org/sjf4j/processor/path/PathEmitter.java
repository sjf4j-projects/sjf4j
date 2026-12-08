package org.sjf4j.processor.path;

import org.sjf4j.processor.code.MethodSignature;
import org.sjf4j.processor.code.JavaExpressions;
import org.sjf4j.processor.code.OptionalEmitter;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.access.NodeReadEmitter;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.code.JavaWriter;
import org.sjf4j.processor.code.NameAllocator;
import org.sjf4j.processor.access.NodeWriteEmitter;
import org.sjf4j.processor.type.TypeSystem;
import org.sjf4j.processor.path.PathPlan.Step;
import org.sjf4j.processor.creator.CreatorEmitter;
import org.sjf4j.processor.discovery.ExternalNodeMetadata;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/** Emits direct Java source for fully compiled Get/Put path plans. */
final class PathEmitter {

    private final CompilationContext context;
    private final TypeSystem types;
    private final NodeReadEmitter reads;

    PathEmitter(CompilationContext context) {
        this.context = context;
        this.types = context.types;
        this.reads = new NodeReadEmitter(context.types);

    }

    void emit(PathPlan plan, GeneratedClass generated) {
        if (plan instanceof PathPlan.Get) {
            generated.addMethod(out -> emitGet(out, (PathPlan.Get) plan));
        } else if (plan instanceof PathPlan.Put) {
            generated.addMethod(out -> emitPut(out, (PathPlan.Put) plan));
        } else {
            throw new AssertionError("Unsupported compiled path plan");
        }
    }

    /*
     * --------------------------------------------------------------
     * Emit
     * --------------------------------------------------------------
     */

    private void emitGet(
            JavaWriter out,
            PathPlan.Get resolved) {

        ExecutableElement method = resolved.plan.method;
        NameAllocator names = names(method);

        out.line("@Override");
        out.beginBlock(MethodSignature.override(method, false));

        String root = resolved.plan.root.getSimpleName().toString();
        String missing = getMissing(method, resolved.plan);

        if (!resolved.plan.root
                .asType()
                .getKind()
                .isPrimitive()) {

            out.line(
                    "if (" +
                            root +
                            " == null) " +
                            missing);
        }

        String current = root;

        for (Step step : resolved.steps) {
            current = readPresentOwner(out, names, step.resolved.ownerType(), current, missing, false);
            String next = names.newName(stepHint(step));
            emitRead(out, step, current, next, names, ReadMode.TOLERANT, missing);
            current = next;
        }

        TypeMirror returnType = method.getReturnType();
        CompiledNodeKind kind = types.nodeKind(resolved.resultType);
        if (returnType.getKind().isPrimitive() && kind.isOptional() && kind != CompiledNodeKind.OPTIONAL) {
            // A terminal primitive wrapper can return its content directly.
            out.line("if (!" + OptionalEmitter.isPresent(kind, current, true) + ") " + missing);
            out.line("return " + OptionalEmitter.get(kind, current) + ";");
            out.endBlock();
            return;
        }
        String projected = reads.projectOptional(out, names, resolved.resultType, returnType, current, true);
        if (returnType.getKind().isPrimitive() && !projected.equals(current)) {
            out.line("if (" + projected + " == null) " + missing);
        }
        current = projected;
        out.line(
                "return " +
                        current +
                        ";");

        out.endBlock();
    }

    /*
     * --------------------------------------------------------------
     * Emit Put
     * --------------------------------------------------------------
     */

    private void emitPut(
            JavaWriter out,
            PathPlan.Put resolved) {

        if (resolved.plan.ensure) {
            emitEnsurePut(
                    out,
                    resolved);
        } else {
            emitPlainPut(
                    out,
                    resolved);
        }
    }

    private void emitPlainPut(
            JavaWriter out,
            PathPlan.Put resolved) {

        NavigatorPlan.Put plan = resolved.plan;
        ExecutableElement method = plan.method;
        NameAllocator names = names(method);

        out.line("@Override");
        out.beginBlock(MethodSignature.override(method, false));

        String root = plan.root.getSimpleName().toString();
        String value = plan.value.getSimpleName().toString();

        String missing =
                plan.ifParentPresent
                        ? nullReturn(method)
                        : putMissingThrow(plan);

        if (!plan.root
                .asType()
                .getKind()
                .isPrimitive()) {

            out.line(
                    "if (" +
                            root +
                            " == null) " +
                            missing);
        }

        String current = root;

        for (Step step : resolved.steps) {
            current = readPresentOwner(out, names, step.resolved.ownerType(), current, missing, false);
            String next = names.newName(stepHint(step));
            emitRead(out, step, current, next, names, ReadMode.TOLERANT, missing);
            current = next;
        }
        current = readPresentOwner(out, names, resolved.target.resolved.ownerType(), current, missing, true);

        boolean needOld =
                method.getReturnType().getKind() != TypeKind.VOID &&
                        resolved.target.oldType != null;

        String old = needOld ? names.newName("oldValue") : null;
        emitWrite(out, resolved.target, current, value, old, names);
        emitOldReturn(out, method, old, resolved.target.oldType);

        out.endBlock();
    }

    private void emitEnsurePut(
            JavaWriter out,
            PathPlan.Put resolved) {

        NavigatorPlan.Put plan = resolved.plan;
        ExecutableElement method = plan.method;
        NameAllocator names = names(method);

        out.line("@Override");
        out.beginBlock(MethodSignature.override(method, false));

        String root = plan.root.getSimpleName().toString();
        String value = plan.value.getSimpleName().toString();

        out.line(
                "org.sjf4j.util.Asserts.notNull(" +
                        root +
                        ", " +
                        JavaWriter.stringLiteral(root) +
                        ");");

        String current = readPresentOwner(out, names, plan.root.asType(), root, putMissingThrow(plan), true);
        String access = null;
        if (resolved.needsEnsureAccess) {
            access = names.newName("access");
            out.line("org.sjf4j.node.NodeWalker.Access " + access + " = null;");
        }
        DynamicEnsureStep previousDynamic = null;
        for (int i = 0; i < resolved.steps.size(); i++) {
            Step step = resolved.steps.get(i);
            String next = names.newName(stepHint(step));
            if (step.resolved.access().kind() == NodeAccess.Kind.DYNAMIC) {
                Step following = i + 1 < resolved.steps.size() ? resolved.steps.get(i + 1) : resolved.target;
                previousDynamic = emitDynamicEnsure(out, step, following, current, next, access, previousDynamic, names);
                current = next;
                continue;
            }
            previousDynamic = null;

            /*
             * Intermediate append creates a fresh child immediately.
             */
            if (step.resolved.segment() instanceof PathSegment.Append) {
                out.line(
                        JavaExpressions.concreteType(types, types.optionalConstructionType(step.resultType)) +
                                " " +
                                next +
                                " = " +
                                creationExpression(step) +
                                ";");

                emitWrite(out, step, current,
                        NodeWriteEmitter.wrapOptional(types, step.resultType, next), null, names);

                current = next;
                continue;
            }

            emitRead(out, step, current, next, names, ReadMode.ENSURE, null);

            boolean wrapped = types.nodeKind(step.resultType).isOptional();
            if (wrapped) next = reads.unwrapOptional(out, names, step.resultType, next, false);
            if (!step.resultType.getKind().isPrimitive()) {
                TypeMirror contentType = wrapped ? context.access.readOwnerType(step.resultType) : step.resultType;
                String absent = logicalNull(contentType, next);
                out.beginBlock("if (" + absent + ")");
                if (!step.resolved.access().writable()) {
                    emitReadonlyEnsureFailure(out, step);
                } else if (!wrapped && types.isAssignableBoxedGeneric(
                        step.resultType, step.resolved.access().writeType())) {
                    out.line(next + " = " + creationExpression(step) + ";");
                    emitWrite(out, step, current, next, null, names);
                } else {
                    TypeMirror createdType = types.optionalConstructionType(step.creationType);
                    String created = names.newName("created");
                    out.line(JavaExpressions.concreteType(types, createdType) + " " + created
                            + " = " + creationExpression(step) + ";");
                    emitWrite(out, step, current,
                            NodeWriteEmitter.wrapOptional(types, step.creationType, created), null, names);
                    out.line(next + " = " + created + ";");
                }
                out.endBlock();
            }

            current = next;
        }

        if (plan.ifAbsent) {
            emitIfAbsent(out, resolved, current, value, names);

        } else {
            boolean needOld =
                    method.getReturnType().getKind() != TypeKind.VOID &&
                            resolved.target.oldType != null;

            String old = needOld ? names.newName("oldValue") : null;
            emitWrite(out, resolved.target, current, value, old, names);
            emitOldReturn(out, method, old, resolved.target.oldType);
        }

        out.endBlock();
    }

    /**
     * Native Map/List reads need no write metadata on an existing path.
     * Resolve the declared child type only on creation or before a non-native
     * step, where the full write-access contract may be required.
     */
    private DynamicEnsureStep emitDynamicEnsure(JavaWriter out, Step step, Step following, String owner,
                                               String next, String access, DynamicEnsureStep previous,
                                               NameAllocator names) {
        boolean append = step.resolved.segment() instanceof PathSegment.Append;
        boolean index = isIndexStep(step);
        String argument = append ? "null" : index ? rawIndexExpression(step) : nameExpression(step);
        String type = names.newName("childType");
        DynamicEnsureStep current = new DynamicEnsureStep(previous, owner, type, index);
        out.line("Object " + next + ";");
        out.line("java.lang.reflect.Type " + type + " = null;");
        if (!append) {
            String container = index ? "java.util.List" : "java.util.Map";
            out.beginBlock("if (" + owner + " instanceof " + container + ")");
            out.line(next + " = org.sjf4j.node.NodeWalker.getIn" + (index ? "Array" : "Object")
                    + "(" + owner + ", " + argument + ");");
            out.beginBlock("if (org.sjf4j.JsonType.isNull(" + next + "))");
            if (index) {
                String size = names.newName("size");
                String position = names.newName("position");
                out.line("int " + size + " = ((java.util.List<?>) " + owner + ").size();");
                out.line("int " + position + " = " + argument + ";");
                out.line("if (" + position + " < 0) " + position + " += " + size + ";");
                out.line("if (" + position + " < 0 || " + position + " > " + size
                        + ") throw new org.sjf4j.exception.NodeException(\"Invalid ensure index\");");
            }
            emitResolveEnsureType(out, current);
            emitDynamicCreation(out, step, following, owner, next, type, names);
            out.endBlock();
            out.endBlock(" else {");
            out.indent();
        }
        if (previous != null) emitResolveEnsureType(out, previous);
        String ownerType = ensureOwnerType(current);
        out.line("if (" + access + " == null) " + access + " = new org.sjf4j.node.NodeWalker.Access();");
        out.line("org.sjf4j.node.NodeWalker.putAccessIn" + (index ? "Array" : "Object")
                + "(" + owner + ", " + ownerType + ", " + argument + ", " + access + ");");
        out.line(next + " = " + access + ".node;");
        out.line(type + " = " + access + ".type;");
        out.beginBlock("if (org.sjf4j.JsonType.isNull(" + next + "))");
        out.line("if (!" + access + ".puttable) throw new org.sjf4j.exception.NodeException("
                + JavaWriter.stringLiteral("Cannot create missing ensure intermediate '" + stepHint(step) + "'") + ");");
        emitDynamicCreation(out, step, following, owner, next, type, names);
        out.endBlock();
        if (!append) out.endBlock();
        return current;
    }

    /** Resolves only types from already-read native owners; never reads a property again. */
    private void emitResolveEnsureType(JavaWriter out, DynamicEnsureStep step) {
        out.beginBlock("if (" + step.type + " == null)");
        if (step.previous != null) emitResolveEnsureType(out, step.previous);
        out.line(step.type + " = org.sjf4j.util.Types.resolveTypeArgument("
                + ensureOwnerType(step) + ", " + (step.index ? "java.util.List.class, 0" : "java.util.Map.class, 1") + ");");
        out.endBlock();
    }

    private String ensureOwnerType(DynamicEnsureStep step) {
        return step.previous == null ? step.owner + ".getClass()"
                : "(" + step.previous.type + " == Object.class ? " + step.owner + ".getClass() : " + step.previous.type + ")";
    }

    private void emitDynamicCreation(JavaWriter out, Step step, Step following, String owner,
                                     String next, String type, NameAllocator names) {
        out.line(next + " = org.sjf4j.node.NodeWalker.create" + (isIndexStep(following) ? "Array" : "Object")
                + "Node(" + type + ");");
        emitWrite(out, step, owner, next, null, names);
    }

    /** Compile-time chain of deferred native child types. */
    private static final class DynamicEnsureStep {
        final DynamicEnsureStep previous;
        final String owner;
        final String type;
        final boolean index;

        DynamicEnsureStep(DynamicEnsureStep previous, String owner, String type, boolean index) {
            this.previous = previous;
            this.owner = owner;
            this.type = type;
            this.index = index;
        }
    }

    /** Uses write metadata for unknown owners; creation follows the actual child representation. */
    private void emitDynamicEnsure(JavaWriter out, Step step, Step following, String owner,
                                   String next, String access, boolean previousDynamic, NameAllocator names) {
        boolean append = step.resolved.segment() instanceof PathSegment.Append;
        boolean index = isIndexStep(step);
        String argument = append ? "null" : index ? rawIndexExpression(step) : nameExpression(step);
        String ownerType = previousDynamic
                ? "(" + access + ".type == Object.class ? " + owner + ".getClass() : " + access + ".type)"
                : owner + ".getClass()";
        out.line("org.sjf4j.node.NodeWalker.putAccessIn" + (index ? "Array" : "Object")
                + "(" + owner + ", " + ownerType + ", " + argument + ", " + access + ");");
        out.line("Object " + next + " = " + access + ".node;");
        out.beginBlock("if (org.sjf4j.JsonType.of(" + next + ").isNull())");
        out.line("if (!" + access + ".puttable) throw new org.sjf4j.exception.NodeException("
                + JavaWriter.stringLiteral("Cannot create missing ensure intermediate '" + stepHint(step) + "'") + ");");
        out.line(next + " = org.sjf4j.node.NodeWalker.create" + (isIndexStep(following) ? "Array" : "Object")
                + "Node(" + access + ".type);");
        emitWrite(out, step, owner, next, null, names);
        out.endBlock();
    }

    /*
     * --------------------------------------------------------------
     * Path Read
     * --------------------------------------------------------------
     */

    /** Projects typed wrappers. Tolerant dynamic reads own their shape checks. */
    private String readPresentOwner(JavaWriter out, NameAllocator names, TypeMirror type,
                                    String owner, String missing, boolean writeParent) {
        if (types.nodeKind(type).isOptional()) {
            owner = reads.unwrapOptional(out, names, type, owner, true);
            type = context.access.readOwnerType(type);
            out.line("if (" + (writeParent ? logicalNull(type, owner) : owner + " == null") + ") " + missing);
        } else if (writeParent && types.isCompileTimeUnknown(type)) {
            out.line("if (" + logicalNull(type, owner) + ") " + missing);
        }
        return owner;
    }

    /** Logical JSON null, including registered or locally resolved external nodes. */
    private String logicalNull(TypeMirror type, String value) {
        ExternalNodeMetadata adapter = context.metadata.externalNode(type);
        if (adapter != null) {
            return value + " == null || " + adapter.reference() + ".jsonType(" + value + ").isNull()";
        }
        if (types.isCompileTimeUnknown(type)) {
            return "org.sjf4j.JsonType.isNull(" + value + ")";
        }
        return reads.logicalNull(type, value);
    }

    private void emitRead(
            JavaWriter out,
            Step step,
            String owner,
            String target,
            NameAllocator names,
            ReadMode mode,
            String missing) {

        TypeMirror type = step.resolved.access().readType();

        switch (step.resolved.access().kind()) {
            case PROPERTY:
            case MAP:
            case JSON_OBJECT:
                out.line(JavaExpressions.concreteType(types, type) + " " + target + " = " +
                        reads.name(step.resolved.access(), owner, nameExpression(step)) + ";");
                break;

            case LIST:
                emitIndexedRead(
                        out,
                        step,
                        owner,
                        target,
                        names,
                        type,
                        mode,
                        missing,
                        false);
                break;

            case ARRAY:
                emitIndexedRead(
                        out,
                        step,
                        owner,
                        target,
                        names,
                        type,
                        mode,
                        missing,
                        true);
                break;

            case JSON_ARRAY:
                emitIndexedRead(
                        out,
                        step,
                        owner,
                        target,
                        names,
                        type,
                        mode,
                        missing,
                        false);
                break;

            case EXTERNAL: {
                NodeAccess access = step.resolved.access();
                boolean index = isIndexStep(step);
                checkExternalShape(out, step, access.externalAdapter(), owner, index,
                        mode == ReadMode.TOLERANT ? missing : null);
                String expression = index ? reads.index(access, owner, rawIndexExpression(step))
                        : reads.name(access, owner, nameExpression(step));
                out.line(JavaExpressions.concreteType(types, type) + " " + target + " = " + expression + ";");
                break;
            }

            case DYNAMIC:
                if (mode == ReadMode.TOLERANT) {
                    boolean index = isIndexStep(step);
                    emitObjectResult(out, type, target, "org.sjf4j.node.NodeWalker.tryGetIn"
                            + (index ? "Array" : "Object") + "(" + owner + ", "
                            + (index ? rawIndexExpression(step) : nameExpression(step)) + ")");
                } else {
                    emitObjectResult(out, type, target, isIndexStep(step)
                            ? reads.index(step.resolved.access(), owner, rawIndexExpression(step))
                            : reads.name(step.resolved.access(), owner, nameExpression(step)));
                }
                break;

            default:
                throw new AssertionError(
                        "Unsupported NodeAccess kind: " +
                                step.resolved.access().kind());
        }

        if (mode == ReadMode.TOLERANT &&
                !type.getKind().isPrimitive()) {

            out.line(
                    "if (" +
                            target +
                            " == null) " +
                            missing);
        }
    }

    private void emitIndexedRead(
            JavaWriter out,
            Step step,
            String owner,
            String target,
            NameAllocator names,
            TypeMirror type,
            ReadMode mode,
            String missing,
            boolean array) {

        String size = array ? owner + ".length" : owner + ".size()";
        String index = emitIndex(out, step, size, names);

        String expression = reads.index(step.resolved.access(), owner, index);

        if (mode == ReadMode.ENSURE) {
            out.line(
                    JavaExpressions.concreteType(types, type) +
                            " " +
                            target +
                            " = (" +
                            index +
                            " < 0 || " +
                            index +
                            " >= " +
                            size +
                            ") ? null : " +
                            expression +
                            ";");

            return;
        }

        out.line(
                "if (" +
                        index +
                        " < 0 || " +
                        index +
                        " >= " +
                        size +
                        ") " +
                        missing);

        out.line(
                JavaExpressions.concreteType(types, type) +
                        " " +
                        target +
                        " = " +
                        expression +
                        ";");
    }

    private void emitObjectResult(
            JavaWriter out,
            TypeMirror type,
            String target,
            String expression) {

        out.line(
                JavaExpressions.concreteType(types, type) +
                        " " +
                        target +
                        " = " +
                        objectExpression(
                                type,
                                expression) +
                        ";");
    }

    private String objectExpression(
            TypeMirror type,
            String expression) {

        if (types.isObject(type)) return expression;

        return JavaExpressions.cast(JavaExpressions.concreteType(types, type), expression);
    }

    /*
     * --------------------------------------------------------------
     * Path Write
     * --------------------------------------------------------------
     */

    /**
     * Emits one write. When {@code old} is null the previous value is not read
     * or captured.
     */
    private void emitWrite(
            JavaWriter out,
            Step step,
            String owner,
            String value,
            String old,
            NameAllocator names) {

        if (step.resolved.segment() instanceof PathSegment.Append) {
            emitAppend(
                    out,
                    step,
                    owner,
                    value);
            return;
        }

        switch (step.resolved.access().kind()) {
            case PROPERTY:
                if (old != null) {
                    emitPropertyOld(
                            out,
                            step,
                            owner,
                            old);
                }

                out.line(NodeWriteEmitter.name(step.resolved.access(), owner, null, value) + ";");
                return;

            case MAP: {
                String expression = NodeWriteEmitter.name(step.resolved.access(), owner, nameExpression(step), value);

                emitOptionalOld(out, step, old, expression);

                return;
            }

            case JSON_OBJECT: {
                String expression = NodeWriteEmitter.name(step.resolved.access(), owner, nameExpression(step), value);

                emitOptionalObjectOld(out, step, old, expression);

                return;
            }

            case LIST:
            case ARRAY:
            case JSON_ARRAY:
                emitIndexWrite(out, step, owner, value, old, names);
                return;

            case EXTERNAL:
                emitExternalWrite(out, step, step.resolved.access().externalAdapter(), owner, value, old);
                return;

            case DYNAMIC: {
                String expression = isIndexStep(step)
                        ? NodeWriteEmitter.index(step.resolved.access(), owner, rawIndexExpression(step), value)
                        : NodeWriteEmitter.name(step.resolved.access(), owner, nameExpression(step), value);

                emitOptionalObjectOld(out, step, old, expression);

                return;
            }

            default:
                throw new AssertionError(
                        "Unsupported NodeAccess kind: " +
                                step.resolved.access().kind());
        }
    }

    private void emitPropertyOld(
            JavaWriter out,
            Step step,
            String owner,
            String old) {

        if (!step.resolved.access().readable()) {
            out.line(
                    "Object " +
                            old +
                            " = null;");
            return;
        }

        out.line(JavaExpressions.concreteType(types, step.resolved.access().readType()) + " " + old + " = " +
                reads.name(step.resolved.access(), owner, nameExpression(step)) + ";");
    }

    private void emitOptionalOld(
            JavaWriter out,
            Step step,
            String old,
            String expression) {

        if (old == null) {
            out.line(
                    expression +
                            ";");
            return;
        }

        out.line(
                JavaExpressions.concreteType(types, step.oldType) +
                        " " +
                        old +
                        " = " +
                        expression +
                        ";");
    }

    private void emitOptionalObjectOld(
            JavaWriter out,
            Step step,
            String old,
            String expression) {

        if (old == null) {
            out.line(
                    expression +
                            ";");
            return;
        }

        TypeMirror type = step.oldType;

        out.line(
                JavaExpressions.concreteType(types, type) +
                        " " +
                        old +
                        " = " +
                        objectExpression(
                                type,
                                expression) +
                        ";");
    }

    /*
     * --------------------------------------------------------------
     * Indexed Write
     * --------------------------------------------------------------
     */

    private void emitIndexWrite(
            JavaWriter out,
            Step step,
            String owner,
            String value,
            String old,
            NameAllocator names) {

        if (step.resolved.segment() instanceof PathSegment.Append) {
            throw new AssertionError(
                    "Append must use emitAppend");
        }

        boolean array = step.resolved.access().kind() == NodeAccess.Kind.ARRAY;
        String size = array ? owner + ".length" : owner + ".size()";
        String index = emitIndex(out, step, size, names);

        if (array) {
            out.line(
                    "if (" +
                            index +
                            " == " +
                            owner +
                            ".length) " +
                            "throw new org.sjf4j.exception.NodeException(" +
                            JavaWriter.stringLiteral(
                                    "cannot append to a Java array") +
                            ");");

            out.line(
                    "if (" +
                            index +
                            " < 0 || " +
                            index +
                            " >= " +
                            owner +
                            ".length) " +
                            "throw new org.sjf4j.exception.NodeException(" +
                            JavaWriter.stringLiteral(
                                    "invalid Java array index") +
                            ");");

            if (old != null) {
                out.line(
                        JavaExpressions.concreteType(types, step.oldType) +
                                " " +
                                old +
                                " = " +
                                owner +
                                "[" +
                                index +
                                "];");
            }

            out.line(NodeWriteEmitter.index(step.resolved.access(), owner, index, value) + ";");

            return;
        }

        if (old != null) {
            out.line(
                    JavaExpressions.concreteType(types, step.oldType) +
                            " " +
                            old +
                            ";");
        }

        out.beginBlock(
                "if (" +
                        index +
                        " >= 0 && " +
                        index +
                        " < " +
                        owner +
                        ".size())");

        if (old != null) {
            out.line(
                    old +
                            " = " +
                            (step.resolved.access().kind() == NodeAccess.Kind.LIST
                                    || types.isObject(step.oldType)
                                    ? "" : "(" + JavaExpressions.concreteType(types, step.oldType) + ") ") +
                            NodeWriteEmitter.index(step.resolved.access(), owner, index, value) +
                            ";");
        } else {
            out.line(NodeWriteEmitter.index(step.resolved.access(), owner, index, value) + ";");
        }

        out.endBlock(
                " else if (" +
                        index +
                        " == " +
                        owner +
                        ".size()) {");

        out.indent();

        out.line(NodeWriteEmitter.append(step.resolved.access(), owner, value) + ";");

        if (old != null) {
            out.line(
                    old +
                            " = null;");
        }

        out.endBlock(" else {");
        out.indent();

        String container = step.resolved.access().kind() == NodeAccess.Kind.JSON_ARRAY ? "JsonArray" : "List";

        out.line(
                "throw new org.sjf4j.exception.NodeException(" +
                        JavaWriter.stringLiteral(
                                "cannot set at index ") +
                        " + " +
                        index +
                        " + " +
                        JavaWriter.stringLiteral(
                                " in " +
                                        container +
                                        " of size ") +
                        " + " +
                        owner +
                        ".size());");

        out.endBlock();
    }

    private void emitAppend(JavaWriter out, Step step, String owner, String value) {
        String adapter = step.resolved.access().externalAdapter();
        if (adapter != null) checkExternalShape(out, step, adapter, owner, true, null);
        out.line(NodeWriteEmitter.append(step.resolved.access(), owner, value) + ";");
    }

    private void checkExternalShape(JavaWriter out, Step step, String adapter, String owner,
                                    boolean index, String missing) {
        if (!index && step.parameter != null) {
            out.line("org.sjf4j.util.Asserts.notNull(" + nameExpression(step) + ", \"key\");");
        }
        out.line("if (" + adapter + ".jsonType(" + owner + ") != org.sjf4j.JsonType."
                + (index ? "ARRAY" : "OBJECT") + ") "
                + (missing != null ? missing : "throw new org.sjf4j.exception.NodeException("
                + JavaWriter.stringLiteral(index ? "expected array node" : "expected object node") + ");"));
    }

    private void emitExternalWrite(JavaWriter out, Step step, String adapter, String owner, String value, String old) {
        boolean index = isIndexStep(step);
        checkExternalShape(out, step, adapter, owner, index, null);
        if (!index) {
            emitOptionalOld(out, step, old, NodeWriteEmitter.name(step.resolved.access(), owner, nameExpression(step), value));
            return;
        }

        String position = rawIndexExpression(step);
        if (old != null) out.line(JavaExpressions.concreteType(types, step.oldType) + " " + old + ";");
        out.beginBlock("if (" + adapter + ".sizeInArray(" + owner + ") == " + position + ")");
        out.line(NodeWriteEmitter.append(step.resolved.access(), owner, value) + ";");
        if (old != null) out.line(old + " = null;");
        out.endBlock(" else {");
        out.indent();
        String expression = NodeWriteEmitter.index(step.resolved.access(), owner, position, value);
        out.line((old == null ? "" : old + " = ") + expression + ";");
        out.endBlock();
    }

    /*
     * --------------------------------------------------------------
     * Put If Absent
     * --------------------------------------------------------------
     */

    private void emitIfAbsent(
            JavaWriter out,
            PathPlan.Put resolved,
            String owner,
            String value,
            NameAllocator names) {

        Step target = resolved.target;

        if (target.resolved.segment() instanceof PathSegment.Append) {
            emitWrite(out, target, owner, value, null, names);
            emitNullReturn(out, resolved.plan.method);

            return;
        }

        String old = names.newName("oldValue");
        emitRead(out, target, owner, old, names, ReadMode.ENSURE, null);

        TypeMirror oldType = target.resolved.access().readType();
        TypeMirror contentType = context.access.readOwnerType(oldType);
        String absent;
        if (types.nodeKind(oldType).isOptional() && types.isCompileTimeUnknown(contentType)) {
            String content = reads.unwrapOptional(out, names, oldType, old, false);
            absent = logicalNull(contentType, content);
        } else {
            absent = logicalNull(oldType, old);
        }
        out.beginBlock("if (" + (absent.equals(old + " == null")
                ? old + " != null" : "!(" + absent + ")") + ")");

        if (resolved.plan.method
                .getReturnType()
                .getKind() == TypeKind.VOID) {

            out.line("return;");
        } else {
            out.line(
                    "return " +
                            old +
                            ";");
        }

        out.endBlock();

        emitWrite(out, target, owner, value, null, names);
        emitNullReturn(out, resolved.plan.method);
    }

    private String creationExpression(Step step) {
        if (step.creation != null) return CreatorEmitter.inferredNoArgs(step.creation, context.typeUtils);
        TypeMirror content = types.optionalConstructionType(step.creationType);
        String owner = step.creationAdapter == null ? "org.sjf4j.node.NodeWalker" : step.creationAdapter;
        return JavaExpressions.cast(JavaExpressions.concreteType(types, content),
                owner + ".create" + (step.objectCreation ? "Object" : "Array")
                        + "Node(" + context.typeUtils.erasure(content) + ".class)");
    }

    /*
     * --------------------------------------------------------------
     * Path Arguments
     * --------------------------------------------------------------
     */

    private String emitIndex(
            JavaWriter out,
            Step step,
            String size,
            NameAllocator names) {

        String index = names.newName("index");

        if (step.resolved.segment() instanceof PathSegment.Index) {
            int value = ((PathSegment.Index) step.resolved.segment()).index;

            out.line(
                    "int " +
                            index +
                            " = " +
                            staticIndex(
                                    value,
                                    size) +
                            ";");

        } else {
            String parameter = step.parameter.getSimpleName().toString();

            out.line(
                    "int " +
                            index +
                            " = " +
                            parameter +
                            " >= 0 ? " +
                            parameter +
                            " : " +
                            size +
                            " + " +
                            parameter +
                            ";");
        }

        return index;
    }

    private static String staticIndex(int index, String size) {
        if (index >= 0) return Integer.toString(index);

        if (index == Integer.MIN_VALUE) return size + " + " + index;

        return size + " - " + (-index);
    }

    private String nameExpression(
            Step step) {

        if (step.resolved.segment() instanceof PathSegment.Name) {
            return JavaWriter.stringLiteral(
                    ((PathSegment.Name)
                            step.resolved.segment()).name);
        }

        return step.parameter.getSimpleName().toString();
    }

    private String rawIndexExpression(
            Step step) {

        if (step.resolved.segment() instanceof PathSegment.Index) {
            return Integer.toString(
                    ((PathSegment.Index)
                            step.resolved.segment()).index);
        }

        return step.parameter.getSimpleName().toString();
    }

    private boolean isIndexStep(
            Step step) {

        if (step.resolved.segment() instanceof PathSegment.Index ||
                step.resolved.segment() instanceof PathSegment.Append) {

            return true;
        }

        return step.resolved.segment() instanceof PathSegment.Param && step.parameter != null
                && step.parameter.asType().getKind() == TypeKind.INT;
    }

    private NameAllocator names(
            ExecutableElement method) {

        return NameAllocator.forMethod(method);
    }

    /*
     * --------------------------------------------------------------
     * Return Values
     * --------------------------------------------------------------
     */

    private String getMissing(
            ExecutableElement method,
            NavigatorPlan.Get plan) {

        if (!method.getReturnType()
                .getKind()
                .isPrimitive()) {

            return "return null;";
        }

        return "throw new org.sjf4j.exception.NodeException(" +
                JavaWriter.stringLiteral("@GetByPath primitive result is missing: method " +
                        method.getSimpleName() + " returns " + method.getReturnType() +
                        " for path " + plan.path.toExpr()) + ");";
    }

    private String putMissingThrow(
            NavigatorPlan.Put plan) {

        return "throw new org.sjf4j.exception.NodeException(" +
                JavaWriter.stringLiteral(plan.annotation + " missing parent: method " +
                        plan.method.getSimpleName() + " for path " + plan.path.toExpr()) + ");";
    }

    private String nullReturn(ExecutableElement method) {
        return method.getReturnType().getKind() == TypeKind.VOID ? "return;" : "return null;";
    }

    private void emitOldReturn(
            JavaWriter out,
            ExecutableElement method,
            String old,
            TypeMirror oldType) {

        if (method.getReturnType()
                .getKind() == TypeKind.VOID) {

            return;
        }

        if (oldType == null) {
            out.line("return null;");
            return;
        }

        if (old == null) {
            throw new AssertionError(
                    "Old value variable was not emitted");
        }

        out.line(
                "return " +
                        old +
                        ";");
    }

    private void emitNullReturn(
            JavaWriter out,
            ExecutableElement method) {

        if (method.getReturnType()
                .getKind() == TypeKind.VOID) {

            out.line("return;");
        } else {
            out.line("return null;");
        }
    }

    /*
     * --------------------------------------------------------------
     * Helpers
     * --------------------------------------------------------------
     */

    private String stepHint(Step step) {
        if (step.resolved.segment() instanceof PathSegment.Name) return ((PathSegment.Name) step.resolved.segment()).name;

        if (step.resolved.segment() instanceof PathSegment.Param) return ((PathSegment.Param) step.resolved.segment()).param;

        if (step.resolved.segment() instanceof PathSegment.Append) return "value";

        return "item";
    }

    private void emitReadonlyEnsureFailure(
            JavaWriter out,
            Step step) {

        out.line(
                "throw new org.sjf4j.exception.NodeException(" +
                        JavaWriter.stringLiteral(
                                "Cannot create missing ensure intermediate '" +
                                        stepHint(step) +
                                        "' on " +
                                        step.resolved.ownerType() +
                                        ": access is read-only") +
                        ");");
    }

    private enum ReadMode {
        TOLERANT,
        ENSURE
    }

}
