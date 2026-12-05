package org.sjf4j.processor.creator;

import org.sjf4j.processor.type.CompiledNodeKind;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.Types;

/** Emits Java construction expressions; callers supply the resolved arguments and cast policy. */
public final class CreatorEmitter {

    private CreatorEmitter() {
    }

    /** No-arg construction using target-context generic inference. */
    public static String inferredNoArgs(CreatorPlan plan, Types types) {
        if (plan.kind() != CreatorPlan.Kind.NO_ARGS) throw new IllegalArgumentException("not a no-args creator");
        TypeElement element = (TypeElement) ((DeclaredType) plan.targetType()).asElement();
        return "new " + types.erasure(plan.targetType())
                + (element.getTypeParameters().isEmpty() ? "()" : "<>()");
    }

    public static String defaultContainer(CompiledNodeKind kind, String arguments) {
        return "new " + StandardCreatorResolver.defaultContainerName(kind) + "<>(" + arguments + ")";
    }

    public static String expression(CreatorPlan plan, Iterable<String> arguments, boolean explicitThis) {
        String call;
        switch (plan.kind()) {
            case NO_ARGS:
            case CONSTRUCTOR:
                call = "new " + plan.targetType();
                break;
            case FACTORY:
                ExecutableElement factory = plan.executable();
                String receiver = factory.getModifiers().contains(Modifier.STATIC)
                        ? factory.getEnclosingElement() + "." : explicitThis ? "this." : "";
                call = receiver + factory.getSimpleName();
                break;
            default:
                throw new AssertionError(plan.kind());
        }
        return call + "(" + String.join(", ", arguments) + ")";
    }
}
