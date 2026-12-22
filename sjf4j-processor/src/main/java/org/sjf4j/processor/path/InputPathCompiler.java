package org.sjf4j.processor.path;

import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.path.FilterExpr;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.backend.BackendDescriptor;
import org.sjf4j.processor.backend.BackendResolutionException;
import org.sjf4j.processor.backend.BackendResolver;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.type.TypeCompiler;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeNames;
import org.sjf4j.processor.type.TypePlan;

import javax.lang.model.type.TypeMirror;
import java.util.Collection;
import java.util.Collections;

/**
 * Compiles serialized-input paths into a streaming prefix and, when enabled,
 * a local raw Node suffix.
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

        if (isWireValue(target)) {
            error(plan, generated, "Streaming input Navigator cannot return WireValue; it is not an OBNT node");
            return null;
        }

        PathSegment[] segments = plan.input.path.segments();
        if (segments.length == 0 || !(segments[0] instanceof PathSegment.Root) ||
                (!find && segments.length < 2)) {
            error(plan, generated, "Streaming input requires a non-root path");
            return null;
        }
        int fallbackIndex = -1;
        for (int i = 1; i < segments.length; i++) {
            PathSegment segment = segments[i];
            if (segment instanceof PathSegment.Index) {
                if (((PathSegment.Index) segment).index < 0) {
                    if (fallbackIndex < 0) fallbackIndex = i;
                }
            } else if (segment instanceof PathSegment.Name ||
                    segment instanceof PathSegment.Append && ((PathSegment.Append) segment).isPointerToken()) {
                continue;
            } else if (!find && segment instanceof PathSegment.Param) {
                continue;
            } else if (find && segment instanceof PathSegment.Wildcard) {
                continue;
            } else if (find && segment instanceof PathSegment.Slice) {
                PathSegment.Slice slice = (PathSegment.Slice) segment;
                if ((slice.start != null && slice.start < 0) ||
                        (slice.end != null && slice.end < 0) ||
                        (slice.step != null && slice.step <= 0)) {
                    if (fallbackIndex < 0) fallbackIndex = i;
                }
            } else if (find && (segment instanceof PathSegment.Descendant ||
                    segment instanceof PathSegment.Union || segment instanceof PathSegment.Filter)) {
                if (segment instanceof PathSegment.Descendant && i + 1 == segments.length) {
                    error(plan, generated, "Streaming input Descendant requires a following selector");
                    return null;
                }
                if (fallbackIndex < 0) fallbackIndex = i;
                if (usesRoot(segment)) fallbackIndex = 1;
            } else {
                error(plan, generated, find
                        ? "Streaming input @FindByPath supports only Name, Index, Wildcard, Slice, Descendant, Union and Filter paths"
                        : "Streaming input supports only Name and nonnegative Index paths, or Param");
                return null;
            }
        }

        if (fallbackIndex >= 0 && !plan.allowFallback) {
            error(plan, generated, "Streaming input path '" + plan.expression
                    + "' requires materialization; use @CompiledNavigator(fallback=true)");
            return null;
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
        if (find && fallbackIndex >= 0) {
            nodeSuffix = findCompiler.compileRawSuffix(plan.method, generated,
                    plan.expression, segments, fallbackIndex);
            if (nodeSuffix == null) return null;
        }
        return new InputPathPlan(plan.method, segments, descriptor, value, find,
                plan.input.pathParameters, fallbackIndex, nodeSuffix, plan.allowFallback);
    }

    private boolean isWireValue(TypeMirror type) {
        while (context.types.nodeKind(type).isOptional()) {
            type = context.access.readOwnerType(type);
        }
        return context.types.nodeKind(type) == CompiledNodeKind.WIRE_VALUE;
    }

    private static boolean usesRoot(PathSegment segment) {
        if (segment instanceof PathSegment.Filter) {
            return usesRoot(((PathSegment.Filter) segment).filterExpr);
        }
        if (segment instanceof PathSegment.Union) {
            for (PathSegment choice : ((PathSegment.Union) segment).union) {
                if (usesRoot(choice)) return true;
            }
        }
        return false;
    }

    private static boolean usesRoot(FilterExpr expr) {
        if (expr instanceof FilterExpr.PathExpr) {
            return ((FilterExpr.PathExpr) expr).path().rooted();
        }
        if (expr instanceof FilterExpr.UnaryExpr) {
            return usesRoot(((FilterExpr.UnaryExpr) expr).operand());
        }
        if (expr instanceof FilterExpr.BinaryExpr) {
            FilterExpr.BinaryExpr binary = (FilterExpr.BinaryExpr) expr;
            return usesRoot(binary.left()) || usesRoot(binary.right());
        }
        if (expr instanceof FilterExpr.FunctionExpr) {
            for (FilterExpr arg : ((FilterExpr.FunctionExpr) expr).arguments()) {
                if (usesRoot(arg)) return true;
            }
        }
        // Dynamic array literals and non-singular predicate paths are not
        // supported by the compiled predicate compiler.
        return false;
    }

    private void error(NavigatorPlan plan, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(plan.method, generated.originName() + ": " + message);
    }
}
