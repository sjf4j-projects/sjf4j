package org.sjf4j.processor.path;

import org.sjf4j.NodeKind;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.discovery.RegexEngineResolver;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves a find expression once, from left to right, into composable typed
 * traversal steps. All supported selectors produce Java traversal code; a
 * dynamically typed node uses OBNT dispatch rather than whole-path fallback.
 */
final class FindCompiler {
    private final CompilationContext context;
    private final TypeSystem types;
    private final RegexEngine parsingEngine;
    private boolean allowFallback;
    private TypeMirror rootType;

    FindCompiler(CompilationContext context, String engine) {
        this.context = context;
        this.types = context.types;
        this.parsingEngine = RegexEngineResolver.parsingEngine(engine);
    }

    FindPlan compile(ExecutableElement method, GeneratedClass generated,
                     String expression, boolean allowFallback) {
        List<? extends VariableElement> parameters = method.getParameters();
        if (parameters.size() != 1) {
            fail(method, generated, parameters.isEmpty()
                    ? "@FindByPath method must have a root parameter"
                    : "@FindByPath does not support path parameters");
            return null;
        }

        TypeMirror returnType = method.getReturnType();
        if (!types.isSameErasure(returnType, types.listType())) {
            fail(method, generated, "@FindByPath return type must be List<T>, but was " + returnType);
            return null;
        }

        TypeMirror elementType = types.listWriteElementType(returnType);
        if (elementType == null) {
            fail(method, generated, "@FindByPath return List element type is not writable: " + returnType);
            return null;
        }

        JsonPath parsed;
        try {
            parsed = JsonPath.parse(expression, parsingEngine);
        } catch (NodeException e) {
            fail(method, generated, "Invalid JSON Path value: " + e.getMessage());
            return null;
        }

        PathSegment[] segments = parsed.segments();
        for (int i = 1; i < segments.length; i++) {
            if (segments[i] instanceof PathSegment.Param) {
                fail(method, generated, "@FindByPath does not support path parameters");
                return null;
            }
            if (segments[i] instanceof PathSegment.Append) {
                fail(method, generated, "@FindByPath does not support append segments");
                return null;
            }
            if (segments[i] instanceof PathSegment.Function) {
                fail(method, generated, "@FindByPath does not support function evaluation");
                return null;
            }
        }

        VariableElement root = parameters.get(0);
        this.allowFallback = allowFallback;
        this.rootType = root.asType();
        try {
            FindPlan.Step traversal = compilePath(root.asType(), segments, 1, elementType);
            return new FindPlan(method, root, expression, elementType, traversal);
        } catch (CompileFailure e) {
            fail(method, generated, "@FindByPath path '" + expression + "': " + e.getMessage());
            return null;
        }
    }

    private FindPlan.Step compilePath(TypeMirror owner, PathSegment[] segments, int index,
                                      TypeMirror resultType) {
        if (index == segments.length) {
            if (!types.isObject(resultType) &&
                    !types.isObject(owner) &&
                    !types.isCompileTimeUnknown(owner) &&
                    !types.isAssignableBoxedGeneric(owner, resultType)) {
                throw invalid("result type mismatch: cannot add " + owner +
                        " to List<" + resultType + ">");
            }
            return FindPlan.Step.collect(owner, resultType);
        }

        PathSegment segment = segments[index];
        if (segment instanceof PathSegment.Union) {
            List<FindPlan.Step> alternatives = new ArrayList<>();
            for (PathSegment selection : ((PathSegment.Union) segment).union) {
                alternatives.add(compileSelection(owner, selection, segments, index, resultType, true));
            }
            return new FindPlan.Step(FindPlan.Kind.UNION, segment, index, owner, owner,
                    null, null, alternatives);
        }
        return compileSelection(owner, segment, segments, index, resultType, false);
    }

    private FindPlan.Step compileSelection(TypeMirror owner, PathSegment segment,
                                           PathSegment[] segments, int index,
                                           TypeMirror resultType, boolean optional) {
        NodeKind ownerKind = NavigatorCodec.kind(context, owner);
        if (ownerKind.isValueCodec() && !(segment instanceof PathSegment.Filter)) {
            if (optional || segment instanceof PathSegment.Wildcard
                    || segment instanceof PathSegment.Slice || segment instanceof PathSegment.Descendant) {
                return FindPlan.Step.empty(owner);
            }
            throw invalid("cannot traverse logical value type " + owner);
        }
        if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Index) {
            NodeAccess access;
            if (segment instanceof PathSegment.Name) {
                access = context.access.resolveName(owner, ((PathSegment.Name) segment).name);
                if (access != null && access.kind() == NodeAccess.Kind.MAP &&
                        !types.hasSafeStringPathKey(owner)) {
                    throw invalid("cannot use String path key with Map key type " +
                            types.mapDeclaredKeyType(owner));
                }
            } else {
                access = context.access.resolveIndex(owner);
            }

            if (access == null) {
                // An inapplicable static union choice selects nothing. A normal
                // unresolved member remains a compile-time model error.
                NodeKind kind = ownerKind;
                if (optional && kind != NodeKind.UNKNOWN
                        && kind != NodeKind.COMPILE_TIME_UNKNOWN) {
                    return FindPlan.Step.empty(owner);
                }
                throw unsupported("cannot compile " + segment + " on " + owner);
            }
            if (!access.readable()) {
                throw invalid("property " + segment + " of " + owner + " is not readable");
            }
            TypeMirror value = access.readType();
            FindPlan.Step next = compilePath(value, segments, index + 1, resultType);
            return new FindPlan.Step(FindPlan.Kind.READ, segment, index, owner, value,
                    access, next, null);
        }

        if (segment instanceof PathSegment.Wildcard ||
                segment instanceof PathSegment.Slice ||
                segment instanceof PathSegment.Filter) {
            NodeKind kind = ownerKind;
            boolean slice = segment instanceof PathSegment.Slice;
            if (slice && kind == NodeKind.ARRAY_SET) {
                throw invalid("Set does not support indexed slice selection");
            }
            TypeMirror value = elementType(owner, !slice, segment instanceof PathSegment.Filter);
            if (kind == NodeKind.COMPILE_TIME_UNKNOWN) {
                NodeAccess access = context.access.resolveIndex(owner);
                // A filter also accepts the scalar owner. Only share its typed
                // continuation when owner and child have the same static type.
                if (access != null && access.kind() == NodeAccess.Kind.EXTERNAL
                        && (!(segment instanceof PathSegment.Filter)
                        || types.isSameErasure(owner, access.readType()))) {
                    value = access.readType();
                }
            }

            // An inapplicable selector on a known static shape selects nothing.
            if (value == null) {
                if (kind == NodeKind.UNKNOWN || kind == NodeKind.COMPILE_TIME_UNKNOWN) {
                    throw unsupported("cannot enumerate " + segment + " on " + owner);
                }
                return FindPlan.Step.empty(owner);
            }

            FilterPlan filter = null;
            if (segment instanceof PathSegment.Filter) {
                try {
                    filter = new FilterCompiler(context).compile(
                            ((PathSegment.Filter) segment).filterExpr, rootType, value);
                } catch (UnsupportedOperationException e) {
                    if (!allowFallback) {
                        throw unsupported(e.getMessage() +
                                "; use @CompiledNavigator(fallback=true) to allow runtime evaluation");
                    }
                    filter = FilterPlan.fallback();
                }
            }

            NodeAccess iteration;
            if (kind == NodeKind.OBJECT_MAP || kind == NodeKind.OBJECT_JSON_OBJECT
                    || kind == NodeKind.OBJECT_JOJO) {
                iteration = context.access.resolveDynamicName(owner);
            } else if (kind == NodeKind.ARRAY_LIST || kind == NodeKind.ARRAY_ARRAY
                    || kind == NodeKind.ARRAY_JSON_ARRAY || kind == NodeKind.ARRAY_JAJO
                    || kind == NodeKind.COMPILE_TIME_UNKNOWN) {
                iteration = context.access.resolveIndex(owner);
            } else {
                // Set and POJO use their dedicated iterator / NodeWalker traversal.
                iteration = null;
            }

            FindPlan.Step next = compilePath(value, segments, index + 1, resultType);
            FindPlan.Kind selection = segment instanceof PathSegment.Wildcard
                    ? FindPlan.Kind.WILDCARD
                    : segment instanceof PathSegment.Filter ? FindPlan.Kind.FILTER
                    : FindPlan.Kind.SLICE;
            return new FindPlan.Step(selection, segment, index, owner, value, iteration, next, null, filter);
        }

        if (segment instanceof PathSegment.Descendant) {
            if (index + 1 >= segments.length) {
                throw invalid("descendant '..' needs a following selector");
            }
            // A closed local AST can keep its common node type throughout recursion.
            // Other trees may cross arbitrary OBNT representations.
            TypeMirror recursiveType = types.objectType();
            NodeAccess recursion = null;
            if (ownerKind == NodeKind.COMPILE_TIME_UNKNOWN) {
                NodeAccess access = context.access.resolveIndex(owner);
                if (access != null && access.kind() == NodeAccess.Kind.EXTERNAL) {
                    TypeMirror root = ((javax.lang.model.type.DeclaredType)
                            context.externalNode(owner).asType()).getTypeArguments().get(0);
                    if (types.isSameErasure(root, access.readType())) {
                        recursiveType = root;
                        recursion = context.access.resolveIndex(root);
                    } else {
                        throw unsupported("descendant traversal requires a homogeneous local ExternalNode");
                    }
                }
            }
            FindPlan.Step next = compilePath(recursiveType, segments, index + 1, resultType);
            return new FindPlan.Step(FindPlan.Kind.DESCENDANT, segment, index,
                    owner, recursiveType, recursion, next, null);
        }
        throw unsupported("unsupported path segment " + segment);
    }

    private TypeMirror elementType(TypeMirror type, boolean allowObject, boolean allowScalarFilter) {
        type = types.concrete(type);
        NodeKind kind = NavigatorCodec.kind(context, type);
        if (allowObject && (kind == NodeKind.OBJECT_MAP
                || kind == NodeKind.OBJECT_JSON_OBJECT || kind == NodeKind.OBJECT_JOJO
                || kind == NodeKind.OBJECT_POJO)) {
            return kind == NodeKind.OBJECT_MAP
                    ? types.mapReadValueType(type) : types.objectType();
        }
        if (type.getKind() == TypeKind.ARRAY) {
            return types.concrete(((ArrayType) type).getComponentType());
        }
        if (kind == NodeKind.ARRAY_LIST) return types.listReadElementType(type);
        if (kind == NodeKind.ARRAY_SET) return allowObject ? types.setReadElementType(type) : null;
        if (kind == NodeKind.ARRAY_JSON_ARRAY || kind == NodeKind.ARRAY_JAJO
                || kind == NodeKind.COMPILE_TIME_UNKNOWN) {
            return types.objectType();
        }
        // Filters can also evaluate one scalar/current node (runtime behavior).
        if (allowObject && allowScalarFilter && kind.isValue()) return type;
        return null;
    }

    private static CompileFailure unsupported(String detail) {
        return new CompileFailure(detail, true);
    }

    private static CompileFailure invalid(String detail) {
        return new CompileFailure(detail, false);
    }

    private void fail(ExecutableElement method, GeneratedClass generated, String message) {
        generated.invalidate();
        context.error(method, generated.originName() + ": " + message);
    }

    private static final class CompileFailure extends RuntimeException {
        final boolean recoverable;

        CompileFailure(String message, boolean recoverable) {
            super(message);
            this.recoverable = recoverable;
        }
    }
}
