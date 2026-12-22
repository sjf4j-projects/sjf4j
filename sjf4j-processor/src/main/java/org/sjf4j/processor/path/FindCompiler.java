package org.sjf4j.processor.path;

import org.sjf4j.processor.discovery.ExternalNodeMetadata;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.code.GeneratedClass;
import org.sjf4j.processor.discovery.RegexEngineResolver;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.processor.type.CompiledNodeKind;
import org.sjf4j.processor.type.TypeSystem;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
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
        if (isWireValue(rootType)
                || isWireValue(elementType)) {
            fail(method, generated, "@FindByPath cannot use WireValue; it is not an OBNT node");
            return null;
        }
        try {
            FindPlan.Step traversal = compilePath(root.asType(), segments, 1, elementType);
            return new FindPlan(method, root, expression, elementType, traversal, needsAccess(traversal, false));
        } catch (CompileFailure e) {
            fail(method, generated, "@FindByPath path '" + expression + "': " + e.getMessage());
            return null;
        }
    }

    FindPlan compileRawSuffix(ExecutableElement method, GeneratedClass generated,
                              String expression, PathSegment[] segments, int start) {
        this.allowFallback = false;
        this.rootType = types.objectType();
        try {
            FindPlan.Step traversal = compilePath(rootType, segments, start, rootType);
            return new FindPlan(method, null, expression, rootType, traversal, needsAccess(traversal, false));
        } catch (CompileFailure e) {
            fail(method, generated, "@FindByPath path '" + expression + "': " + e.getMessage());
            return null;
        }
    }

    private FindPlan.Step compilePath(TypeMirror owner, PathSegment[] segments, int index,
                                      TypeMirror resultType) {
        if (isWireValue(owner)) {
            throw invalid("cannot navigate through WireValue; it is not an OBNT node");
        }
        if (index == segments.length) {
            TypeMirror projected = types.optionalProjectionType(owner, resultType);
            boolean dynamicProjection = types.isCompileTimeUnknown(projected)
                    && (!types.nodeKind(owner).isOptional() || !types.nodeKind(resultType).isOptional());
            if (!types.isAssignableBoxedGeneric(projected, resultType) && !dynamicProjection) {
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
        CompiledNodeKind ownerKind = context.types.nodeKind(owner);
        if (ownerKind.isOptional()) {
            TypeMirror content = context.access.readOwnerType(owner);
            CompiledNodeKind contentKind = types.nodeKind(content);
            if (segment instanceof PathSegment.Filter) {
                if (contentKind.isValue()) {
                    // A scalar filter selects the original node, including a
                    // present empty wrapper, rather than the projected content.
                    return scalarFilter(owner, segment, segments, index, resultType, false);
                }
                if (contentKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN
                        && context.metadata.externalNode(content) == null) {
                    // Unknown runtime content can be scalar or structural.
                    // NodeWalker already traverses transparent wrappers.
                    FilterPlan filter = compileFilter((PathSegment.Filter) segment, types.objectType());
                    return new FindPlan.Step(FindPlan.Kind.FILTER, segment, index, owner,
                            types.objectType(), null, compilePath(types.objectType(), segments, index + 1, resultType),
                            java.util.Collections.singletonList(scalarFilter(owner, segment, segments, index, resultType, false)),
                            filter, FindPlan.Traversal.DYNAMIC);
                }
            }
            FindPlan.Step next = compileSelection(content, segment, segments, index, resultType, optional);
            List<FindPlan.Step> alternatives = null;
            if (segment instanceof PathSegment.Filter) {
                alternatives = new ArrayList<>();
                alternatives.add(scalarFilter(owner, segment, segments, index, resultType, true));
                if (next.traversal == FindPlan.Traversal.DYNAMIC) {
                    alternatives.add(scalarFilter(owner, segment, segments, index, resultType, false));
                }
            }
            return new FindPlan.Step(FindPlan.Kind.UNWRAP, segment, index, owner, content, null, next, alternatives);
        }
        if (ownerKind.isValueCodec() && !(segment instanceof PathSegment.Filter)) {
            if (optional || segment instanceof PathSegment.Wildcard
                    || segment instanceof PathSegment.Slice || segment instanceof PathSegment.Descendant) {
                return FindPlan.Step.empty(owner);
            }
            throw invalid("cannot traverse logical value type " + owner);
        }
        if (segment instanceof PathSegment.Name || segment instanceof PathSegment.Index) {
            if (segment instanceof PathSegment.Index && ownerKind == CompiledNodeKind.ARRAY_SET) {
                return FindPlan.Step.empty(owner);
            }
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
                CompiledNodeKind kind = ownerKind;
                if (optional && kind != CompiledNodeKind.UNKNOWN
                        && kind != CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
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
            CompiledNodeKind kind = ownerKind;
            boolean slice = segment instanceof PathSegment.Slice;
            if (slice && kind == CompiledNodeKind.ARRAY_SET) {
                return FindPlan.Step.empty(owner);
            }
            NodeAccess iteration;
            if (kind == CompiledNodeKind.OBJECT_MAP || kind == CompiledNodeKind.OBJECT_JSON_OBJECT
                    || kind == CompiledNodeKind.OBJECT_JOJO) {
                iteration = context.access.resolveDynamicName(owner);
            } else if (kind == CompiledNodeKind.ARRAY_LIST || kind == CompiledNodeKind.ARRAY_ARRAY
                    || kind == CompiledNodeKind.ARRAY_JSON_ARRAY || kind == CompiledNodeKind.ARRAY_JAJO
                    || kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
                iteration = context.access.resolveIndex(owner);
            } else {
                // Set and POJO use their dedicated iterator / NodeWalker traversal.
                iteration = null;
            }

            TypeMirror value = elementType(owner, kind, iteration, slice, segment instanceof PathSegment.Filter);

            // An inapplicable selector on a known static shape selects nothing.
            if (value == null) {
                if (kind == CompiledNodeKind.UNKNOWN || kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
                    throw unsupported("cannot enumerate " + segment + " on " + owner);
                }
                return FindPlan.Step.empty(owner);
            }

            FilterPlan filter = null;
            if (segment instanceof PathSegment.Filter) {
                filter = compileFilter((PathSegment.Filter) segment, value);
            }

            FindPlan.Step next = compilePath(value, segments, index + 1, resultType);
            FindPlan.Kind selection = segment instanceof PathSegment.Wildcard
                    ? FindPlan.Kind.WILDCARD
                    : segment instanceof PathSegment.Filter ? FindPlan.Kind.FILTER
                    : FindPlan.Kind.SLICE;
            FindPlan.Traversal traversal = traversal(owner, kind, selection);
            return new FindPlan.Step(selection, segment, index, owner, value, iteration, next, null, filter, traversal);
        }

        if (segment instanceof PathSegment.Descendant) {
            if (index + 1 >= segments.length) {
                throw invalid("descendant '..' needs a following selector");
            }
            // A closed local AST can keep its common node type throughout recursion.
            // Other trees may cross arbitrary OBNT representations.
            TypeMirror recursiveType = types.objectType();
            NodeAccess recursion = null;
            if (ownerKind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) {
                ExternalNodeMetadata adapter = context.metadata.externalNode(owner);
                if (adapter != null) {
                    TypeMirror root = adapter.nodeType;
                    if (types.isSameErasure(root, adapter.childType)) {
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

    private FilterPlan compileFilter(PathSegment.Filter segment, TypeMirror value) {
        try {
            return new FilterCompiler(context).compile(segment.filterExpr, rootType, value);
        } catch (UnsupportedOperationException e) {
            if (!allowFallback) {
                throw unsupported(e.getMessage() +
                        "; use @CompiledNavigator(fallback=true) to allow runtime evaluation");
            }
            return FilterPlan.fallback();
        }
    }

    /** A present scalar wrapper, or a known empty structural wrapper, remains a filter candidate. */
    private FindPlan.Step scalarFilter(TypeMirror owner, PathSegment segment, PathSegment[] segments,
                                       int index, TypeMirror resultType, boolean emptyContent) {
        FilterPlan filter = compileFilter((PathSegment.Filter) segment, owner);
        FindPlan.Step next;
        if (!emptyContent) {
            next = compilePath(owner, segments, index + 1, resultType);
        } else if (index + 1 == segments.length) {
            next = types.isAssignableBoxedGeneric(owner, resultType)
                    ? FindPlan.Step.collect(owner, resultType)
                    : new FindPlan.Step(FindPlan.Kind.COLLECT_NULL, null, -1, owner, resultType,
                            null, null, null);
        } else if (segments[index + 1] instanceof PathSegment.Filter) {
            next = scalarFilter(owner, segments[index + 1], segments, index + 1, resultType, true);
        } else {
            next = FindPlan.Step.empty(owner);
        }
        return new FindPlan.Step(FindPlan.Kind.FILTER, segment, index, owner, owner,
                null, next, null, filter, FindPlan.Traversal.SCALAR);
    }

    private FindPlan.Traversal traversal(TypeMirror owner, CompiledNodeKind kind, FindPlan.Kind selection) {
        boolean slice = selection == FindPlan.Kind.SLICE;
        if (!slice) {
            switch (kind) {
                case OBJECT_MAP: return FindPlan.Traversal.MAP_VALUES;
                case ARRAY_LIST:
                case ARRAY_SET: return FindPlan.Traversal.ITERABLE;
                case OBJECT_JSON_OBJECT:
                case OBJECT_JOJO: return FindPlan.Traversal.OBJECT_FOREACH;
                case OBJECT_POJO: return FindPlan.Traversal.OBJECT_WALKER;
                default: break;
            }
        }
        if (kind == CompiledNodeKind.COMPILE_TIME_UNKNOWN) return FindPlan.Traversal.DYNAMIC;
        if (selection == FindPlan.Kind.FILTER && kind.isValue()) return FindPlan.Traversal.SCALAR;
        if (owner.getKind() == TypeKind.ARRAY) return FindPlan.Traversal.ARRAY_INDEXED;
        if (kind == CompiledNodeKind.ARRAY_LIST) return FindPlan.Traversal.LIST_INDEXED;
        return FindPlan.Traversal.INDEXED;
    }

    // A query-local Access is also reused by filter path predicates.
    // Bound descendant reads use their own depth-local frame.
    private boolean needsAccess(FindPlan.Step step, boolean bound) {
        if (step == null) return false;
        if (step.kind == FindPlan.Kind.FILTER
                || (step.kind == FindPlan.Kind.READ && step.access != null
                && !bound && step.access.kind() == NodeAccess.Kind.DYNAMIC)) return true;
        for (FindPlan.Step alternative : step.alternatives) {
            if (needsAccess(alternative, step.kind == FindPlan.Kind.UNION && bound)) return true;
        }
        return needsAccess(step.next, step.kind == FindPlan.Kind.DESCENDANT
                && (step.access == null || step.access.externalAdapter() == null));
    }

    private TypeMirror elementType(TypeMirror type, CompiledNodeKind kind, NodeAccess access,
                                   boolean slice, boolean filter) {
        if (slice && kind.isObject()) return null;
        if (access != null) {
            // A filter can evaluate the scalar owner as well as its children.
            // A heterogeneous adapter therefore needs an Object continuation.
            if (filter && access.kind() == NodeAccess.Kind.EXTERNAL
                    && !types.isSameErasure(type, access.readType())) {
                return types.objectType();
            }
            return access.readType();
        }
        if (kind == CompiledNodeKind.ARRAY_SET) return slice ? null : types.readElementType(type);
        if (kind == CompiledNodeKind.OBJECT_POJO && !slice) return types.objectType();
        // Filters can also evaluate one scalar/current node (runtime behavior).
        if (filter && kind.isValue()) return types.concrete(type);
        return null;
    }

    private boolean isWireValue(TypeMirror type) {
        while (types.nodeKind(type).isOptional()) {
            type = context.access.readOwnerType(type);
        }
        return types.nodeKind(type) == CompiledNodeKind.WIRE_VALUE;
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
