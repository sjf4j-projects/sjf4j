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
        out.line("org.sjf4j.NodeKind.requireObnt(" + root + ");");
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
            emitRead(out, step, current, next, names, missing);
            out.line("org.sjf4j.NodeKind.requireObnt(" + next + ");");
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
        out.line("org.sjf4j.NodeKind.requireObnt(" + root + ");");
        out.line("org.sjf4j.NodeKind.requireObnt(" + value + ");");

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
            emitRead(out, step, current, next, names, missing);
            current = next;
        }
        boolean dynamicTarget = resolved.target.resolved.access().kind() == NodeAccess.Kind.DYNAMIC;
        current = readPresentOwner(out, names, resolved.target.resolved.ownerType(), current, missing, !dynamicTarget);
        if (dynamicTarget && !plan.ifParentPresent) {
            out.line("if (org.sjf4j.util.Optionals.isNullOrEmpty(" + current + ")) " + missing);
        }

        boolean needOld =
                method.getReturnType().getKind() != TypeKind.VOID &&
                        resolved.target.oldType != null;

        String old = needOld ? names.newName("oldValue") : null;
        if (dynamicTarget && plan.ifParentPresent) {
            emitConditionalDynamicWrite(out, resolved.target, current, value, old);
        } else {
            emitWrite(out, resolved.target, current, value, old, names);
        }
        emitOldReturn(out, method, old, resolved.target.oldType);

        out.endBlock();
    }

    /** Combines final parent-null handling and structural dispatch in the same write. */
    private void emitConditionalDynamicWrite(JavaWriter out, Step step, String owner, String value, String old) {
        if (step.resolved.segment() instanceof PathSegment.Append) {
            out.line("org.sjf4j.node.NodeWalker.addInArrayIfParentPresent(" + owner + ", " + value + ");");
        } else {
            boolean index = isIndexStep(step);
            emitOptionalObjectOld(out, step, old, "org.sjf4j.node.NodeWalker.putIn"
                    + (index ? "Array" : "Object") + "IfParentPresent(" + owner + ", "
                    + (index ? rawIndexExpression(step) : nameExpression(step)) + ", " + value + ")");
        }
    }

    private void emitEnsurePut(
            JavaWriter out,
            PathPlan.Put resolved) {

        NavigatorPlan.Put plan = resolved.plan;
        ExecutableElement method = plan.method;
        NameAllocator names = names(method);

        out.line("@Override");
        out.beginBlock(MethodSignature.override(method, false));
        out.line("org.sjf4j.NodeKind.requireObnt(" + plan.root.getSimpleName() + ");");
        out.line("org.sjf4j.NodeKind.requireObnt(" + plan.value.getSimpleName() + ");");

        String root = plan.root.getSimpleName().toString();
        String value = plan.value.getSimpleName().toString();

        String current = root;
        if (types.nodeKind(plan.root.asType()).isOptional()) {
            current = readPresentOwner(out, names, plan.root.asType(), root, putMissingThrow(plan), false);
        }
        for (int i = 0; i < resolved.steps.size(); i++) {
            Step step = resolved.steps.get(i);
            if (step.resolved.access().kind() == NodeAccess.Kind.DYNAMIC) {
                int end = i + 1;
                while (end < resolved.steps.size()
                        && resolved.steps.get(end).resolved.access().kind() == NodeAccess.Kind.DYNAMIC) {
                    end++;
                }
                current = emitDynamicEnsure(out, names, resolved, i, end, current);
                i = end - 1;
                continue;
            }
            String next = names.newName(stepHint(step));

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

            emitRead(out, step, current, next, names, null);

            boolean wrapped = types.nodeKind(step.resultType).isOptional();
            if (wrapped) next = reads.unwrapOptional(out, names, step.resultType, next, false);
            if (!step.resultType.getKind().isPrimitive()) {
                TypeMirror contentType = wrapped ? context.access.readOwnerType(step.resultType) : step.resultType;
                String absent = reads.logicalNull(contentType, next);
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
     * Emits a linear fast prefix and a single slow continuation for consecutive
     * dynamic selectors. The first missing location owns all later write metadata.
     */
    private String emitDynamicEnsure(JavaWriter out, NameAllocator names, PathPlan.Put resolved,
                                     int start, int end, String root) {
        int count = end - start;
        String[] children = new String[count];
        for (int i = 0; i < count; i++) {
            children[i] = names.newName(stepHint(resolved.steps.get(start + i)));
            out.line("Object " + children[i] + " = null;");
        }
        String missing = names.newName("missing");
        String fast = names.newName("ensureFast");
        out.line("int " + missing + " = -1;");
        out.beginBlock(fast + ":");
        for (int i = 0; i < count; i++) {
            Step step = resolved.steps.get(start + i);
            String owner = i == 0 ? root : children[i - 1];
            if (step.resolved.segment() instanceof PathSegment.Append) {
                out.line(missing + " = " + i + ";");
                out.line("break " + fast + ";");
                break;
            }
            out.line(children[i] + " = org.sjf4j.node.NodeWalker.tryGetIn"
                    + (isIndexStep(step) ? "Array" : "Object") + "(" + owner + ", " + ensureSelector(step) + ");");
            out.beginBlock("if (org.sjf4j.util.Optionals.isNullOrEmpty(" + children[i] + "))");
            out.line(missing + " = " + i + ";");
            out.line("break " + fast + ";");
            out.endBlock();
        }
        out.endBlock();

        out.beginBlock("if (" + missing + " >= 0)");
        String access = names.newName("access");
        out.line("org.sjf4j.node.NodeWalker.Access " + access + " = new org.sjf4j.node.NodeWalker.Access();");
        for (int i = 0; i < count; i++) {
            Step step = resolved.steps.get(start + i);
            Step following = start + i + 1 < resolved.steps.size()
                    ? resolved.steps.get(start + i + 1) : resolved.target;
            String owner = i == 0 ? root : children[i - 1];
            String child = children[i];
            String selector = ensureSelector(step);
            boolean index = isIndexStep(step);
            boolean append = step.resolved.segment() instanceof PathSegment.Append;
            String ownerType = i == 0 ? owner + ".getClass()"
                    : "(" + access + ".type == Object.class ? " + owner + ".getClass() : " + access + ".type)";
            String read = i == 0 || append ? "false" : missing + " < " + i;
            out.line("org.sjf4j.node.NodeWalker.accessForPutIn" + (index ? "Array" : "Object")
                    + "(" + owner + ", " + ownerType + ", " + selector + ", " + access + ", " + read + ");");
            if (i > 0 && !append) {
                out.line("if (" + read + ") " + child + " = " + access + ".node;");
            }
            if (!append) {
                out.beginBlock("if (" + missing + " <= " + i
                        + " && org.sjf4j.util.Optionals.isNullOrEmpty(" + child + "))");
            }
            out.line("if (!" + access + ".puttable) throw new org.sjf4j.exception.NodeException(\"cannot create intermediate\");");
            out.line(child + " = org.sjf4j.node.NodeWalker.create"
                    + (isIndexStep(following) ? "Array" : "Object") + "Node(" + access + ".type);");
            if (append) {
                out.line("org.sjf4j.node.NodeWalker.addInArray(" + owner + ", " + child + ");");
            } else {
                out.line("org.sjf4j.node.NodeWalker.putIn" + (index ? "Array" : "Object")
                        + "(" + owner + ", " + selector + ", " + child + ");");
                out.endBlock();
            }
        }
        out.endBlock();
        return children[count - 1];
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
            out.line("if (" + (writeParent ? reads.logicalNull(type, owner) : owner + " == null") + ") " + missing);
        } else if (writeParent && types.isCompileTimeUnknown(type)) {
            out.line("if (" + reads.logicalNull(type, owner) + ") " + missing);
        }
        return owner;
    }

    private void emitRead(
            JavaWriter out,
            Step step,
            String owner,
            String target,
            NameAllocator names,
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
                        missing,
                        false);
                break;

            case EXTERNAL: {
                NodeAccess access = step.resolved.access();
                boolean index = isIndexStep(step);
                checkExternalShape(out, step, access.externalAdapter(), owner, index,
                        missing);
                String expression = index ? reads.index(access, owner, rawIndexExpression(step))
                        : reads.name(access, owner, nameExpression(step));
                out.line(JavaExpressions.concreteType(types, type) + " " + target + " = " + expression + ";");
                break;
            }

            case DYNAMIC:
                if (missing != null) {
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

        if (missing != null &&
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
            String missing,
            boolean array) {

        String size = array ? owner + ".length" : owner + ".size()";
        String index = emitIndex(out, step, size, names);

        String expression = reads.index(step.resolved.access(), owner, index);

        if (missing == null) {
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
        emitRead(out, target, owner, old, names, null);

        TypeMirror oldType = target.resolved.access().readType();
        TypeMirror contentType = context.access.readOwnerType(oldType);
        String absent;
        if (types.nodeKind(oldType).isOptional() && types.isCompileTimeUnknown(contentType)) {
            String content = reads.unwrapOptional(out, names, oldType, old, false);
            absent = reads.logicalNull(contentType, content);
        } else {
            absent = reads.logicalNull(oldType, old);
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

    private String ensureSelector(Step step) {
        if (step.resolved.segment() instanceof PathSegment.Append) return "null";
        return isIndexStep(step) ? rawIndexExpression(step) : nameExpression(step);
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

}
