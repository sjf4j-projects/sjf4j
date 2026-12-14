package org.sjf4j.processor.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;
import org.sjf4j.processor.code.GeneratedClass;

/**
 * Compiles serialized-input paths independently of node navigation.
 * D1 validates the streaming contract; D2 will lower supported paths.
 */
final class InputPathCompiler {
    private final CompilationContext context;
    private final Backend backend;
    private BackendDescriptor descriptor;

    InputPathCompiler(CompilationContext context, Backend backend) {
        this.context = context;
        this.backend = backend;
    }

    void compile(NavigatorPlan plan, GeneratedClass generated) {
        if (plan.kind == NavigatorPlan.Kind.INPUT_FIND) {
            error(plan, generated, "Streaming input @FindByPath is not supported yet");
            return;
        }

        JsonPath path;
        try {
            path = JsonPath.parse(plan.expression);
        } catch (NodeException e) {
            error(plan, generated, "Invalid JSON Path value: " + e.getMessage());
            return;
        }
        PathSegment[] segments = path.segments();
        if (!plan.expression.trim().startsWith("$") || segments.length < 2 ||
                !(segments[0] instanceof PathSegment.Root)) {
            error(plan, generated, "Streaming input requires a non-root JSONPath starting with '$'");
            return;
        }
        for (int i = 1; i < segments.length; i++) {
            PathSegment segment = segments[i];
            if (segment instanceof PathSegment.Index) {
                if (((PathSegment.Index) segment).index < 0) {
                    error(plan, generated, "Streaming input does not support negative array indexes");
                    return;
                }
            } else if (!(segment instanceof PathSegment.Name)) {
                error(plan, generated, "Streaming input supports only Name and nonnegative Index paths");
                return;
            }
        }

        if (descriptor == null) {
            try {
                descriptor = new BackendResolver(context).resolve(Format.JSON, backend);
            } catch (BackendResolutionException e) {
                error(plan, generated, e.getMessage());
                return;
            }
        }

        // Do not generate a throwing method or silently fall back to a full tree.
        error(plan, generated, "Streaming input path emission is not supported yet");
    }

    private void error(NavigatorPlan plan, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(plan.method, generated.originName() + ": " + message);
    }
}
