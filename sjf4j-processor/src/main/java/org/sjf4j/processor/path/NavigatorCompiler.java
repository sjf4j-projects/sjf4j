package org.sjf4j.processor.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import java.util.Collection;

/**
 * Resolves access semantics for analyzed Navigator plans before any generated
 * Java methods are written. Get/Put and Find produce independent typed plans.
 */
final class NavigatorCompiler {
    private final PathCompiler path;
    private final FindCompiler find;
    private final InputPathCompiler input;

    NavigatorCompiler(CompilationContext context, String engine, Format format, Backend backend, TypeNames names) {
        this.path = new PathCompiler(context);
        this.find = new FindCompiler(context, engine);
        this.input = new InputPathCompiler(context, format, backend, names, find);
    }

    Collection<TypePlan> inputHelpers() {
        return input.helpers();
    }

    CompiledMethod compile(NavigatorPlan plan, GeneratedClass generated) {
        switch (plan.kind) {
            case GET:
                return CompiledMethod.path(path.compileGet(plan.get, generated));
            case PUT:
                return CompiledMethod.path(path.compilePut(plan.put, generated));
            case FIND:
                return CompiledMethod.find(find.compile(plan.method, generated,
                        plan.expression, plan.allowFallback));
            case INPUT_GET:
            case INPUT_FIND:
                return CompiledMethod.input(input.compile(plan, generated));
            default:
                throw new AssertionError(plan.kind);
        }
    }

    static final class CompiledMethod {
        final PathPlan path;
        final FindPlan find;
        final InputPathPlan input;

        private CompiledMethod(PathPlan path, FindPlan find, InputPathPlan input) {
            this.path = path;
            this.find = find;
            this.input = input;
        }

        static CompiledMethod path(PathPlan plan) {
            return plan == null ? null : new CompiledMethod(plan, null, null);
        }

        static CompiledMethod find(FindPlan plan) {
            return plan == null ? null : new CompiledMethod(null, plan, null);
        }

        static CompiledMethod input(InputPathPlan plan) {
            return plan == null ? null : new CompiledMethod(null, null, plan);
        }
    }
}
