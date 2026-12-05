package org.sjf4j.processor.creator;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;

/** Emits Java construction expressions; callers supply the resolved arguments and cast policy. */
public final class CreatorEmitter {

    private CreatorEmitter() {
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
