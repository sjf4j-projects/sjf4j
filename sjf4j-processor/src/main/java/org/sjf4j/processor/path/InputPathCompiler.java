package org.sjf4j.processor.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.type.TypeCompiler;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.type.TypeMirror;
import java.util.Collection;
import java.util.Collections;

/**
 * Compiles serialized-input paths independently of node navigation.
 * Produces a typed plan for direct portable traversal and terminal reads.
 */
final class InputPathCompiler {
    private final CompilationContext context;
    private final Format format;
    private final Backend backend;
    private final TypeNames names;
    private final FindCompiler findCompiler;
    private BackendDescriptor descriptor;
    private TypeCompiler types;

    InputPathCompiler(CompilationContext context, Format format, Backend backend, TypeNames names,
                      FindCompiler findCompiler) {
        this.context = context;
        this.format = format;
        this.backend = backend;
        this.names = names;
        this.findCompiler = findCompiler;
    }

    Collection<TypePlan> helpers() {
        return types == null ? Collections.emptyList() : types.helpers();
    }

    InputPathPlan compile(NavigatorPlan plan, GeneratedClass generated) {
        boolean find = plan.kind == NavigatorPlan.Kind.INPUT_FIND;
        TypeMirror target = plan.method.getReturnType();
        if (find) {
            if (!context.types.isSameErasure(target, context.types.listType())) {
                error(plan, generated, "Streaming input @FindByPath return type must be List<T>, but was " + target);
                return null;
            }
            target = context.types.listWriteElementType(target);
            if (target == null) {
                error(plan, generated, "Streaming input @FindByPath return List element type is not writable");
                return null;
            }
        }

        PathSegment[] segments = plan.input.path.segments();
        if (segments.length == 0 || !(segments[0] instanceof PathSegment.Root) ||
                (!find && segments.length < 2)) {
            error(plan, generated, "Streaming input requires a non-root path");
            return null;
        }
        int descendant = -1;
        int descendantCount = 0;
        for (int i = 1; i < segments.length; i++) {
            PathSegment segment = segments[i];
            if (segment instanceof PathSegment.Index) {
                if (((PathSegment.Index) segment).index < 0) {
                    error(plan, generated, "Streaming input does not support negative array indexes");
                    return null;
                }
            } else if (segment instanceof PathSegment.Name ||
                    segment instanceof PathSegment.Append && ((PathSegment.Append) segment).isPointerToken()) {
                continue;
            } else if (!find && segment instanceof PathSegment.Param) {
                continue;
            } else if (find && segment instanceof PathSegment.Descendant) {
                if (i + 1 == segments.length) {
                    error(plan, generated, "Streaming input Descendant requires a following selector");
                    return null;
                }
                if (descendant < 0) descendant = i;
                descendantCount++;
            } else if (find && segment instanceof PathSegment.Wildcard) {
                continue;
            } else if (find && segment instanceof PathSegment.Slice) {
                PathSegment.Slice slice = (PathSegment.Slice) segment;
                if ((slice.start != null && slice.start < 0) ||
                        (slice.end != null && slice.end < 0) ||
                        (slice.step != null && slice.step <= 0)) {
                    error(plan, generated, "Streaming input slices require nonnegative bounds and a positive step");
                    return null;
                }
            } else {
                error(plan, generated, find
                        ? "Streaming input @FindByPath supports only Name, nonnegative Index, Wildcard, forward Slice and Descendant paths"
                        : "Streaming input supports only Name and nonnegative Index paths, or Param");
                return null;
            }
        }

        if (descendant >= 0) {
            for (int i = descendant + 1; i < segments.length; i++) {
                PathSegment step = segments[i];
                if (!(step instanceof PathSegment.Name ||
                        step instanceof PathSegment.Index && !((PathSegment.Index) step).isPointerToken() ||
                        step instanceof PathSegment.Wildcard || step instanceof PathSegment.Slice ||
                        step instanceof PathSegment.Descendant)) {
                    error(plan, generated, "Unsupported streaming Descendant selector: " + step);
                    return null;
                }
            }
        }

        if (descriptor == null) {
            try {
                descriptor = new BackendResolver(context).resolve(format, backend);
            } catch (BackendResolutionException e) {
                error(plan, generated, e.getMessage());
                return null;
            }
        }

        if (types == null) {
            types = new TypeCompiler(context, names,
                    context.metadata, false, false);
        }
        TypePlan value = types.compile(TypePlan.Direction.READ_FROM,
                target, plan.method, generated);
        if (value == null) return null;
        FindPlan nodeSuffix = null;
        if (descendant >= 0 && (descendantCount > 1 || !scalarTarget(value))) {
            nodeSuffix = findCompiler.compileRawSuffix(plan.method, generated,
                    plan.expression, segments, descendant);
            if (nodeSuffix == null) return null;
        }
        return new InputPathPlan(plan.method, segments, descriptor, value, find,
                plan.input.pathParameters, descendant, nodeSuffix);
    }

    private static boolean scalarTarget(TypePlan value) {
        if (value.scalar() != null || value.kind() == TypePlan.Kind.ENUM) return true;
        if (value.kind() == TypePlan.Kind.OPTIONAL) return scalarTarget(value.elementValue());
        return value.kind() == TypePlan.Kind.VALUE_CODEC
                && (value.codecRawScalar() != null || value.standardStringCodec() != null);
    }

    private void error(NavigatorPlan plan, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(plan.method, generated.originName() + ": " + message);
    }
}
