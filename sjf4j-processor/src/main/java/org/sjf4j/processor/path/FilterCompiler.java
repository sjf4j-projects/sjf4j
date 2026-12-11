package org.sjf4j.processor.path;

import org.sjf4j.path.FilterExpr;
import org.sjf4j.path.PathSegment;
import org.sjf4j.processor.CompilationContext;
import org.sjf4j.processor.access.NodeAccess;
import org.sjf4j.processor.property.Property;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import java.util.ArrayList;
import java.util.List;

/** Lowers the supported subset of FilterExpr into an immutable generation plan. */
final class FilterCompiler {
    private final CompilationContext context;

    FilterCompiler(CompilationContext context) {
        this.context = context;
    }

    FilterPlan compile(FilterExpr expression, TypeMirror rootType, TypeMirror currentType) {
        // Bare paths test presence; function predicates consume their result.
        return compile(expression, rootType, currentType, expression instanceof FilterExpr.FunctionExpr);
    }

    private FilterPlan compile(FilterExpr expression, TypeMirror rootType, TypeMirror currentType,
                               boolean scalar) {
        if (expression instanceof FilterExpr.LiteralExpr) {
            Object value = ((FilterExpr.LiteralExpr) expression).value();
            if (value == null || value instanceof String || value instanceof Boolean
                    || value instanceof Double) {
                return FilterPlan.literal(value);
            }
            throw unsupported("literal type " + value.getClass().getName());
        }
        if (expression instanceof FilterExpr.RegexExpr) {
            return FilterPlan.literal(expression);
        }
        if (expression instanceof FilterExpr.ArrayExpr) {
            List<Object> values = ((FilterExpr.ArrayExpr) expression).literalValues();
            if (values == null) throw unsupported("dynamic array literal");
            for (Object value : values) {
                if (value != null && !(value instanceof String)
                        && !(value instanceof Boolean) && !(value instanceof Double)) {
                    throw unsupported("array literal type " + value.getClass().getName());
                }
            }
            return FilterPlan.literal(values);
        }
        if (expression instanceof FilterExpr.FunctionExpr) {
            FilterExpr.FunctionExpr function = (FilterExpr.FunctionExpr) expression;
            List<FilterExpr> args = function.arguments();
            if (args.isEmpty()) {
                // The runtime FilterExpr requires a target; retain its error
                // behavior under explicit fallback rather than changing it.
                throw unsupported("function " + function.name() + " without target");
            }
            String name = function.name();
            boolean regex = "match".equals(name) || "search".equals(name);
            boolean size = "length".equals(name) || "count".equals(name);
            boolean value = "value".equals(name);
            FilterPlan[] compiled = new FilterPlan[args.size()];
            for (int i = 0; i < args.size(); i++) {
                boolean valueRaw = regex || (i == 0 && (size || (value && scalar)));
                compiled[i] = compile(args.get(i), rootType, currentType, valueRaw);
            }
            if (regex) {
                if (compiled.length != 2) throw unsupported("function " + function.name() + " requires two arguments");
                return FilterPlan.regexFunction("match".equals(function.name())
                        ? FilterPlan.Kind.REGEX_MATCH : FilterPlan.Kind.REGEX_SEARCH, compiled[0], compiled[1],
                        regexMode(compiled[0], compiled[1], compiled[1].kind == FilterPlan.Kind.LITERAL
                                && compiled[1].literal instanceof String));
            }
            // Custom functions may be registered after code generation.
            return FilterPlan.function(function.name(), compiled, scalar);
        }
        if (expression instanceof FilterExpr.PathExpr) {
            PathSegment[] segments = ((FilterExpr.PathExpr) expression).path().segments();
            if (segments.length == 0) throw unsupported("empty path");
            boolean rooted = segments[0] instanceof PathSegment.Root;
            if (!rooted && !(segments[0] instanceof PathSegment.Current)) {
                throw unsupported("path root " + segments[0]);
            }
            List<String> names = new ArrayList<>();
            List<Object> selectors = new ArrayList<>();
            boolean indexed = false;
            for (int i = 1; i < segments.length; i++) {
                if (segments[i] instanceof PathSegment.Name) {
                    String name = ((PathSegment.Name) segments[i]).name;
                    names.add(name);
                    selectors.add(name);
                } else if (segments[i] instanceof PathSegment.Index) {
                    names.add(null);
                    selectors.add(((PathSegment.Index) segments[i]).index);
                    indexed = true;
                } else {
                    throw unsupported("path selector " + segments[i]);
                }
            }
            TypeMirror owner = rooted ? rootType : currentType;
            NodeAccess[] prefix = accessPrefix(owner, names);
            TypeMirror leaf = prefix.length == 0 ? owner : prefix[prefix.length - 1].readType();
            TypeMirror content = context.access.readOwnerType(leaf);
            boolean missingSuffix = prefix.length < names.size()
                    && context.types.nodeKind(content).isValueCodec();
            Property propertyCodec = null;
            if (scalar && prefix.length > 0 && prefix.length == names.size()) {
                NodeAccess last = prefix[prefix.length - 1];
                if (last.kind() == NodeAccess.Kind.PROPERTY) {
                    Property property = context.properties.resolveForBinding(
                            context.access.readOwnerType(last.ownerType())).get(names.get(names.size() - 1));
                    if (property != null && property.explicitCodec()) propertyCodec = property;
                }
            }
            NavigatorCodec codec = scalar && propertyCodec == null && prefix.length == names.size()
                    ? NavigatorCodec.resolve(context, content) : null;
            String externalScalar = scalar && prefix.length == names.size()
                    ? context.metadata.externalNodeReference(content) : null;
            return FilterPlan.path(rooted, names.toArray(new String[0]),
                    indexed ? selectors.toArray(new Object[0]) : null, prefix,
                    codec, missingSuffix, externalScalar, leaf, exactOwners(prefix), owner, scalar, propertyCodec);
        }
        if (expression instanceof FilterExpr.UnaryExpr) {
            FilterExpr.UnaryExpr unary = (FilterExpr.UnaryExpr) expression;
            FilterPlan value = compile(unary.operand(), rootType, currentType);
            return unary.positive() ? value : FilterPlan.not(value);
        }
        if (expression instanceof FilterExpr.BinaryExpr) {
            FilterExpr.BinaryExpr binary = (FilterExpr.BinaryExpr) expression;
            FilterExpr.Op op = binary.operator();
            FilterPlan.Kind kind;
            switch (op) {
                case AND: kind = FilterPlan.Kind.AND; break;
                case OR: kind = FilterPlan.Kind.OR; break;
                case EQ: case NE: case GT: case GE: case LT: case LE:
                case MATCH: case IN: case NIN:
                    kind = FilterPlan.Kind.COMPARE;
                    break;
                default: throw unsupported("operator " + op);
            }
            if (kind != FilterPlan.Kind.COMPARE) {
                return FilterPlan.binary(kind, op, compile(binary.left(), rootType, currentType),
                        compile(binary.right(), rootType, currentType));
            }
            FilterPlan left = compile(binary.left(), rootType, currentType, true);
            FilterPlan right = compile(binary.right(), rootType, currentType, true);
            FilterPlan.RegexMode mode = op == FilterExpr.Op.MATCH
                    && right.kind == FilterPlan.Kind.LITERAL && right.literal instanceof FilterExpr.RegexExpr
                    ? regexMode(left, right, true) : FilterPlan.RegexMode.NONE;
            return FilterPlan.binary(kind, op, left, right, mode);
        }
        throw unsupported("expression " + expression.getClass().getName());
    }

    /**
     * Resolve the longest readable POJO/JOJO and local ExternalNode prefix. A dynamic suffix
     * is still traversed with OBNT; no runtime reflection is introduced for
     * the statically known properties.
     */
    private NodeAccess[] accessPrefix(TypeMirror owner, List<String> members) {
        List<NodeAccess> resolved = new ArrayList<>();
        for (int i = 0; i < members.size(); i++) {
            owner = context.access.readOwnerType(owner);
            if (context.types.nodeKind(owner).isValueCodec()) break;
            String member = members.get(i);
            NodeAccess access = member == null ? context.access.resolveIndex(owner)
                    : context.access.resolveName(owner, member);
            if (access == null || !access.readable()) break;
            if (access.kind() == NodeAccess.Kind.EXTERNAL) {
                resolved.add(access);
                owner = access.readType();
                continue;
            }
            if (access.kind() != NodeAccess.Kind.PROPERTY) break;

            // Navigation's general resolver does not apply every runtime
            // POJO rule (@NodeIgnore, transient, field/bean precedence,
            // renamed members). Only specialize the exact accessor that
            // runtime structural access would select.
            Property runtime = context.properties.resolveForBinding(owner).get(member);
            if (runtime == null || runtime.read() == null ||
                    !runtime.read().member().equals(access.property().read().member())) {
                break;
            }

            resolved.add(access);
            owner = access.readType();
        }
        return resolved.toArray(new NodeAccess[0]);
    }

    private String[] exactOwners(NodeAccess[] prefix) {
        String[] owners = new String[prefix.length];
        for (int i = 0; i < prefix.length; i++) {
            NodeAccess member = prefix[i];
            if (member.kind() == NodeAccess.Kind.EXTERNAL) continue;
            TypeElement owner = context.types.typeElement(context.types.concrete(member.ownerType()));
            if (owner != null && !owner.getModifiers().contains(Modifier.FINAL)) {
                owners[i] = owner.getQualifiedName().toString();
            }
        }
        return owners;
    }

    // Only exact, fully resolved String paths can collapse Nothing to null here.
    // All other paths retain the existing OBNT and subclass fallback semantics.
    private boolean stringOperand(FilterPlan plan) {
        if (plan.kind == FilterPlan.Kind.LITERAL) return plan.literal instanceof String;
        if (plan.kind != FilterPlan.Kind.PATH || plan.members.length == 0
                || plan.codec != null || plan.propertyCodec != null || plan.externalScalar != null
                || plan.selectors != null || plan.accessPrefix.length != plan.members.length) return false;
        NodeAccess[] prefix = plan.accessPrefix;
        if (!"java.lang.String".equals(prefix[prefix.length - 1].readType().toString())) return false;
        for (NodeAccess member : prefix) {
            TypeElement owner = context.types.typeElement(context.types.concrete(member.ownerType()));
            if (owner == null || !owner.getModifiers().contains(Modifier.FINAL)) return false;
        }
        return true;
    }

    private FilterPlan.RegexMode regexMode(FilterPlan left, FilterPlan right, boolean constant) {
        if (!stringOperand(left) || (!constant && !stringOperand(right))) return FilterPlan.RegexMode.GENERIC;
        return constant ? FilterPlan.RegexMode.STRING_CONSTANT : FilterPlan.RegexMode.STRING_DYNAMIC;
    }

    private static UnsupportedOperationException unsupported(String message) {
        return new UnsupportedOperationException("cannot compile filter " + message);
    }
}
