package org.sjf4j.path;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.NodeKind;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Asserts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Iterator;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * Filter expression AST used by JSONPath parsing.
 *
 * <p>Expressions are evaluated against a root node and a current node. The
 * result can be any value, and {@link #evalTruth} converts it to a boolean
 * using JSONPath truthiness rules.
 */
public interface FilterExpr {

    /**
     * Evaluates this expression against root and current nodes.
     */
    Object eval(Object rootNode, Object currentNode, NodeWalker.Access access);

    /**
     * Evaluates this expression as ValueRaw and records its resolved kind in access.kind.
     * Missing is returned as NodeWalker.MISSING, never as logical null.
     * Callers must save the kind before evaluating another expression.
     * The default implementation supports custom expressions; built-in expressions
     * can supply a known kind or preserve the kind from a ValueRaw access directly.
     */
    default Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
        Object value = eval(rootNode, currentNode, access);
        return value == NodeWalker.MISSING ? access.missingValueRaw()
                : NodeMapper.toValueRaw(value, null, access, NodeConfig.DEFAULT);
    }

    /**
     * Evaluates this expression and converts the result to boolean.
     */
    default boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
        Object v = eval(rootNode, currentNode, access);
        return truth(v, null);
    }

    /*
     * --------------------------------------------------------------
     * Implementations: LiteralExpr, PathExpr, UnaryExpr, FunctionExpr
     * --------------------------------------------------------------
     */

    /**
     * Filter expression for a constant literal value.
     */
    class LiteralExpr implements FilterExpr {
        private final Object value;
        private final NodeKind kind;

        /**
         * Creates a literal expression.
         */
        public LiteralExpr(Object value) {
            this.value = value;
            // Only cache representations that require no codec or Optional conversion.
            // Dynamic values, including external nodes, are resolved at evaluation time.
            if (value == null) {
                kind = NodeKind.VALUE_NULL;
            } else if (value == NodeWalker.MISSING) {
                kind = NodeKind.UNKNOWN;
            } else if (value instanceof Character) {
                kind = NodeKind.VALUE_STRING_CHARACTER;
            } else if (value instanceof Enum) {
                kind = NodeKind.VALUE_STRING_ENUM;
            } else {
                NodeKind plain = NodeKind.plainOf(value.getClass());
                kind = plain == NodeKind.UNKNOWN ? null : plain;
            }
        }

        public Object value() {
            return value;
        }

        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return value;
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            if (value == NodeWalker.MISSING) return access.missingValueRaw();
            if (kind == null) return NodeMapper.toValueRaw(value, null, access, NodeConfig.DEFAULT);
            access.node = value;
            access.kind = kind;
            return value;
        }

        /**
         * Returns source-like literal rendering.
         */
        @Override
        public String toString() {
            if (value == null) return "null";
            else if (value instanceof String) return "\"" + value + "\"";
            else if (value instanceof Number) return "" + value;
            else if (value instanceof Boolean) return "" + value;
            else return value.toString();
        }
    }

    /**
     * Filter expression that evaluates a JSONPath.
     */
    class PathExpr implements FilterExpr {
        private final JsonPath path;

        /** Creates an expression from an already parsed path. */
        public PathExpr(JsonPath path) {
            this.path = Asserts.notNull(path, "path");
        }

        public JsonPath path() {
            return path;
        }

        /**
         * Evaluates this path against root or current context.
         */
        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            Object container = path.rooted() ? rootNode : currentNode;
            if (!path.singleGet) return path.eval(container);
            return path._findOne(container, 1, path.length(), access);
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            Object container = path.rooted() ? rootNode : currentNode;
            if (path.singleGet) return path._findValueRaw(container, path.length(), access);
            if (path.singleEval) {
                PathSegment.Function function = (PathSegment.Function) path.tail();
                if ("value".equals(function.name)) {
                    Object target = path._findValueRaw(container, path.length() - 1, access);
                    if (target == NodeWalker.MISSING) return NodeMapper.toValueRaw(null, null, access, NodeConfig.DEFAULT);
                    return function.invoke(target, access.kind);
                }
            }
            return NodeMapper.toValueRaw(path.eval(container), null, access, NodeConfig.DEFAULT);
        }

        /**
         * A query in a logical context tests whether it selects any node,
         * regardless of that node's JSON value (including false, zero, and null).
         */
        @Override
        public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
            Object container = path.rooted() ? rootNode : currentNode;
            if (path.singleGet) {
                return path._findOne(container, 1, path.length(), access) != NodeWalker.MISSING;
            }
            if (container == null) return false;
            // Function paths are SJF4J extensions: they evaluate a value,
            // unlike ordinary JSONPath queries, which yield node lists.
            if (path.tail() instanceof PathSegment.Function) {
                return truth(evalValueRaw(rootNode, currentNode, access), access.kind);
            }
            return !((List<?>) path._eval(container)).isEmpty();
        }

        /**
         * Returns source-like path rendering.
         */
        @Override
        public String toString() {
            return path.toString();
        }
    }

    /**
     * Filter expression for unary boolean operations.
     */
    class UnaryExpr implements FilterExpr {
        private final boolean truth;
        private final FilterExpr unary;

        /**
         * Creates a unary expression.
         */
        public UnaryExpr(boolean truth, FilterExpr unary) {
            this.truth = truth;
            this.unary = unary;
        }

        public boolean positive() {
            return truth;
        }

        public FilterExpr operand() {
            return unary;
        }

        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return evalTruth(rootNode, currentNode, access);
        }

        @Override
        public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return truth == unary.evalTruth(rootNode, currentNode, access);
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            boolean result = evalTruth(rootNode, currentNode, access);
            access.kind = NodeKind.VALUE_BOOLEAN;
            return access.node = result;
        }

        /**
         * Returns source-like unary rendering.
         */
        @Override
        public String toString() {
            if (truth) return unary.toString();
            else return "!" + unary.toString();
        }
    }

    /**
     * Filter expression for binary comparison and logical operations.
     */
    class BinaryExpr implements FilterExpr {
        private final FilterExpr left;
        private final FilterExpr right;
        private final Op op;

        /**
         * Creates a binary expression.
         */
        public BinaryExpr(FilterExpr l, FilterExpr r, Op o) {
            this.left = l;
            this.right = r;
            this.op = o;
            PathExpr nonSingular = l instanceof PathExpr && !((PathExpr) l).path.singleGet ? (PathExpr) l :
                    r instanceof PathExpr && !((PathExpr) r).path.singleGet ? (PathExpr) r : null;
            if (o != Op.AND && o != Op.OR && nonSingular != null && !(nonSingular.path.tail() instanceof PathSegment.Function)) {
                throw new NodeException("filter comparison requires a singular path, but path '" + nonSingular.path + "' is non-singular");
            }
        }

        public FilterExpr left() {
            return left;
        }

        public FilterExpr right() {
            return right;
        }

        public Op operator() {
            return op;
        }

        /**
         * Evaluates binary operator over both operands.
         */
        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return evalTruth(rootNode, currentNode, access);
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            boolean result = evalTruth(rootNode, currentNode, access);
            access.kind = NodeKind.VALUE_BOOLEAN;
            return access.node = result;
        }

        @Override
        public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
            if (op == Op.AND) {
                return left.evalTruth(rootNode, currentNode, access)
                        && right.evalTruth(rootNode, currentNode, access);
            }
            if (op == Op.OR) {
                return left.evalTruth(rootNode, currentNode, access)
                        || right.evalTruth(rootNode, currentNode, access);
            }

            Object a = left.evalValueRaw(rootNode, currentNode, access);
            NodeKind ak = access.kind;
            Object b = right.evalValueRaw(rootNode, currentNode, access);
            NodeKind bk = access.kind;
            _requireScalarFunctionResult(left, ak);
            _requireScalarFunctionResult(right, bk);
            return FilterExpr.compare(op, a, ak, b, bk);
        }

        private static void _requireScalarFunctionResult(FilterExpr expr, NodeKind kind) {
            if (expr instanceof PathExpr) {
                PathExpr pathExpr = (PathExpr) expr;
                if (!pathExpr.path.singleGet && pathExpr.path.tail() instanceof PathSegment.Function) {
                    JsonType type = kind.jsonType();
                    if (type.isArray() || type.isObject()) {
                        throw new NodeException("filter comparison path '" + pathExpr.path + "' function returned " + type + "; comparison requires scalar output");
                    }
                }
            }
        }

        /**
         * Returns source-like binary rendering.
         */
        @Override
        public String toString() {
            return "(" + left + " " + op + " " + right + ")";
        }

    }

    /**
     * Filter expression for a function call.
     */
    class FunctionExpr implements FilterExpr {
        private static final Object[] NO_ARGS = new Object[0];

        final String name;
        final List<FilterExpr> args;
        private final BiFunction<Object, Object, Object> regexCall;

        /**
         * Creates a function expression with the specified regex engine.
         */
        public FunctionExpr(String name, List<FilterExpr> args, RegexEngine engine) {
            this.name = name;
            this.args = args;
            if (args.size() == 2) {
                FilterExpr pattern = args.get(1);
                Object literal = pattern instanceof LiteralExpr ? ((LiteralExpr) pattern).value() : null;
                this.regexCall = FunctionRegistry.createRegexCall(name, engine, literal);
            } else {
                this.regexCall = null;
            }
        }

        public String name() {
            return name;
        }

        public List<FilterExpr> arguments() {
            return args;
        }

        /**
         * Evaluates function with the first evaluated argument as target and remaining values as args.
         */
        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return _eval(rootNode, currentNode, access, false);
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return _eval(rootNode, currentNode, access, true);
        }

        @Override
        public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return truth(evalValueRaw(rootNode, currentNode, access), access.kind);
        }

        private Object _eval(Object rootNode, Object currentNode, NodeWalker.Access access, boolean scalar) {
            int size = args.size();
            if (size == 0) throw new NodeException("function '" + name + "' requires a target argument");
            boolean valueRaw = FunctionRegistry.usesValueRaw(name) || (scalar && "value".equals(name));
            Object target = valueRaw ? args.get(0).evalValueRaw(rootNode, currentNode, access)
                    : args.get(0).eval(rootNode, currentNode, access);
            NodeKind kind = valueRaw ? access.kind : null;
            Object result;
            if (regexCall != null) {
                Object argument = args.get(1).evalValueRaw(rootNode, currentNode, access);
                result = target != NodeWalker.MISSING && argument != NodeWalker.MISSING
                        && kind.jsonType().isString() && access.kind.jsonType().isString()
                        && (Boolean) regexCall.apply(target, argument);
            } else {
                Object[] values = size <= 1 ? NO_ARGS : new Object[size - 1];
                for (int i = 1; i < size; i++) {
                    values[i - 1] = args.get(i).eval(rootNode, currentNode, access);
                }
                result = FunctionRegistry.invoke(name, target, kind, values);
                if (scalar && "value".equals(name)) {
                    if (result == NodeWalker.MISSING) return access.missingValueRaw();
                    access.kind = kind;
                    return result;
                }
            }
            if (!scalar) return result;
            return result == NodeWalker.MISSING ? access.missingValueRaw()
                    : NodeMapper.toValueRaw(result, null, access, NodeConfig.DEFAULT);
        }
    }

    /**
     * Filter expression for an array literal.
     */
    class ArrayExpr implements FilterExpr {
        final List<FilterExpr> exprs;
        private final List<Object> literalValues;

        public ArrayExpr(List<FilterExpr> exprs) {
            this.exprs = exprs;
            int size = exprs.size();
            List<Object> values = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                FilterExpr expr = exprs.get(i);
                if (!(expr instanceof LiteralExpr)) {
                    values = null;
                    break;
                }
                values.add(expr.eval(null, null, new NodeWalker.Access()));
            }
            this.literalValues = values == null ? null : Collections.unmodifiableList(values);
        }

        /** Precomputed array values, or null when elements are dynamic. */
        public List<Object> literalValues() {
            return literalValues;
        }

        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            if (literalValues != null) return literalValues;
            int size = exprs.size();
            ArrayList<Object> values = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                values.add(exprs.get(i).eval(rootNode, currentNode, access));
            }
            return values;
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            if (literalValues != null) {
                access.kind = NodeKind.ARRAY_LIST;
                return literalValues;
            }
            // The logical result is a list literal. Use the existing Access carrier
            // for dynamic elements, rather than losing their kinds or boxing codecs.
            // The ARRAY_LIST kind distinguishes this transport from an actual Access[] node.
            NodeWalker.Access[] values = new NodeWalker.Access[exprs.size()];
            for (int i = 0; i < values.length; i++) {
                NodeWalker.Access element = new NodeWalker.Access();
                element.node = exprs.get(i).evalValueRaw(rootNode, currentNode, element);
                values[i] = element;
            }
            access.kind = NodeKind.ARRAY_LIST;
            return values;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append('[');
            for (int i = 0, size = exprs.size(); i < size; i++) {
                if (i > 0) sb.append(',').append(' ');
                sb.append(exprs.get(i));
            }
            sb.append(']');
            return sb.toString();
        }
    }

    class RegexExpr implements FilterExpr {
        private final String source;
        private final String expression;
        private final int flags;
        private final Regex regex;

        /**
         * Creates and compiles a regex literal expression.
         */
        public RegexExpr(String source, String expression, int flags, RegexEngine engine) {
            this.source = source;
            this.expression = expression;
            this.flags = flags;
            this.regex = engine.create(expression, flags);
        }

        public String expression() {
            return expression;
        }

        public int flags() {
            return flags;
        }

        /**
         * Returns the compiled regex.
         */
        public Regex regex() {
            return regex;
        }

        /**
         * Evaluates to the precompiled regex.
         */
        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return regex;
        }

        @Override
        public Object evalValueRaw(Object rootNode, Object currentNode, NodeWalker.Access access) {
            access.kind = NodeKind.UNKNOWN;
            return regex;
        }

        /**
         * Returns original regex literal source.
         */
        @Override
        public String toString() {
            return source;
        }

    }

    /*
     * --------------------------------------------------------------
     * Default
     * --------------------------------------------------------------
     */

    /**
     * Supported binary operators for filter expressions.
     */
    enum Op {
        EQ("=="), NE("!="), GT(">"), GE(">="),
        LT("<"), LE("<="), AND("&&"), OR("||"), MATCH("=~"), IN("in"), NIN("nin");

        private final String symbol;
        Op(String symbol) {
            this.symbol = symbol;
        }
        @Override
        public String toString() {
            return symbol;
        }
    }

    /**
     * Evaluates comparison operators with JSONPath Nothing semantics.
     * Non-null kinds identify already converted ValueRaw values. A null kind
     * requests conversion of an ordinary node, e.g. for direct API calls.
     */
    static boolean compare(Op op, Object a, NodeKind ak, Object b, NodeKind bk) {
        // Keep the common resolved numeric ordering path small enough to inline
        // into generated predicates. Other representations retain the shared
        // ValueRaw dispatch below; Numbers owns numeric comparison semantics.
        if (ak == NodeKind.VALUE_NUMBER && bk == NodeKind.VALUE_NUMBER
                && a instanceof Number && b instanceof Number) {
            switch (op) {
                case GT: case GE: case LT: case LE:
                    return _testOrder(op, Numbers.compare((Number) a, (Number) b));
                default:
                    break;
            }
        }
        return _compare(op, a, ak, b, bk);
    }

    private static boolean _compare(Op op, Object a, NodeKind ak, Object b, NodeKind bk) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) {
            boolean bothMissing = a == NodeWalker.MISSING && b == NodeWalker.MISSING;
            switch (op) {
                case EQ:
                case LE:
                case GE:
                    return bothMissing;
                case NE:
                    return !bothMissing;
                default:
                    return false;
            }
        }
        if (ak == null || bk == null) {
            NodeWalker.Access access = new NodeWalker.Access();
            if (ak == null) {
                a = NodeMapper.toValueRaw(a, null, access, NodeConfig.DEFAULT);
                ak = access.kind;
            }
            if (bk == null) {
                if (op == Op.MATCH && (b instanceof Pattern || b instanceof Regex)) {
                    bk = NodeKind.UNKNOWN;
                } else {
                    b = NodeMapper.toValueRaw(b, null, access, NodeConfig.DEFAULT);
                    bk = access.kind;
                }
            }
        }
        switch (op) {
            case EQ: return equalsValue(a, ak, b, bk);
            case NE: return !equalsValue(a, ak, b, bk);
            case MATCH: return match(a, ak, b);
            case IN: return in(a, ak, b, bk);
            case NIN: return !in(a, ak, b, bk);
            case GT: case GE: case LT: case LE:
                break;
            default: throw new IllegalArgumentException("not a comparison operator: " + op);
        }

        JsonType type = ak.jsonType();
        if (a == null || b == null || type != bk.jsonType()) return false;
        int order;
        if (type.isNumber()) {
            Number left = a instanceof Number ? (Number) a : NodeMapper.toNumber(a, NodeConfig.DEFAULT);
            Number right = b instanceof Number ? (Number) b : NodeMapper.toNumber(b, NodeConfig.DEFAULT);
            if (left == null || right == null) return false;
            order = Numbers.compare(left, right);
        } else if (type.isString()) {
            String left = a instanceof String ? (String) a : NodeMapper.toString(a, NodeConfig.DEFAULT);
            String right = b instanceof String ? (String) b : NodeMapper.toString(b, NodeConfig.DEFAULT);
            if (left == null || right == null) return false;
            order = left.compareTo(right);
        } else {
            return false;
        }
        return _testOrder(op, order);
    }

    private static boolean _testOrder(Op op, int order) {
        switch (op) {
            case GT: return order > 0;
            case GE: return order >= 0;
            case LT: return order < 0;
            case LE: return order <= 0;
            default: throw new AssertionError(op);
        }
    }

    /** Compares resolved values, including dynamic array literal elements. */
    static boolean equalsValue(Object a, NodeKind ak, Object b, NodeKind bk) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return a == b;
        boolean aLiteral = ak == NodeKind.ARRAY_LIST && a instanceof NodeWalker.Access[];
        boolean bLiteral = bk == NodeKind.ARRAY_LIST && b instanceof NodeWalker.Access[];
        if (!aLiteral && !bLiteral) return NodeWalker.equals(a, ak, b, bk, NodeConfig.DEFAULT);
        if (!ak.isArray() || !bk.isArray() || NodeWalker.sizeInArray(a) != NodeWalker.sizeInArray(b)) return false;
        Iterator<Object> left = NodeWalker.iteratorInArray(a);
        Iterator<Object> right = NodeWalker.iteratorInArray(b);
        NodeWalker.Access access = new NodeWalker.Access();
        while (left.hasNext() && right.hasNext()) {
            Object av = left.next();
            Object bv = right.next();
            NodeKind avk, bvk;
            if (aLiteral) {
                avk = ((NodeWalker.Access) av).kind;
                av = ((NodeWalker.Access) av).node;
            } else {
                av = NodeMapper.toValueRaw(av, null, access, NodeConfig.DEFAULT);
                avk = access.kind;
            }
            if (bLiteral) {
                bvk = ((NodeWalker.Access) bv).kind;
                bv = ((NodeWalker.Access) bv).node;
            } else {
                bv = NodeMapper.toValueRaw(bv, null, access, NodeConfig.DEFAULT);
                bvk = access.kind;
            }
            if (!equalsValue(av, avk, bv, bvk)) return false;
        }
        return true;
    }

    /** Matches a string or a string element of an array using the supplied regex. */
    static boolean match(Object a, NodeKind ak, Object b) {
        if (a == null || a == NodeWalker.MISSING || !(b instanceof Pattern || b instanceof Regex)) return false;
        if (ak.jsonType().isString()) {
            String text = NodeMapper.toString(a, NodeConfig.DEFAULT);
            return text != null && (b instanceof Pattern ? ((Pattern) b).matcher(text).find() : ((Regex) b).find(text));
        }
        if (!ak.isArray()) return false;
        boolean literal = ak == NodeKind.ARRAY_LIST && a instanceof NodeWalker.Access[];
        Iterator<Object> items = NodeWalker.iteratorInArray(a);
        while (items.hasNext()) {
            Object value = items.next();
            JsonType type;
            if (literal) {
                NodeWalker.Access element = (NodeWalker.Access) value;
                type = element.kind.jsonType();
                value = element.node;
            } else {
                type = JsonType.of(value);
            }
            if (!type.isString()) continue;
            String text = NodeMapper.toString(value, NodeConfig.DEFAULT);
            if (text != null && (b instanceof Pattern ? ((Pattern) b).matcher(text).find() : ((Regex) b).find(text))) return true;
        }
        return false;
    }

    /** Returns true when array-like b contains a under the ValueRaw contract. */
    static boolean in(Object a, NodeKind ak, Object b, NodeKind bk) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING || !bk.isArray()) return false;
        boolean literal = bk == NodeKind.ARRAY_LIST && b instanceof NodeWalker.Access[];
        // Keep the common literal-membership path allocation-free: ordinary
        // nodes and non-null scalar encodings can use the stored-node equality API.
        if (!literal && !(ak == NodeKind.ARRAY_LIST && a instanceof NodeWalker.Access[])
                && (!ak.isValueCodec() || (a != null && ak.jsonType().isValue()))) {
            return NodeWalker.anyMatchInArray(b, (i, v) ->
                    v != NodeWalker.MISSING && NodeWalker.equals(a, v, NodeConfig.DEFAULT));
        }
        Iterator<Object> items = NodeWalker.iteratorInArray(b);
        NodeWalker.Access access = new NodeWalker.Access();
        while (items.hasNext()) {
            Object value = items.next();
            NodeKind kind;
            if (literal) {
                NodeWalker.Access element = (NodeWalker.Access) value;
                kind = element.kind;
                value = element.node;
            } else {
                value = NodeMapper.toValueRaw(value, null, access, NodeConfig.DEFAULT);
                kind = access.kind;
            }
            if (value != NodeWalker.MISSING && equalsValue(a, ak, value, kind)) return true;
        }
        return false;
    }

    /**
     * Converts a value to boolean using JSONPath truthiness rules.
     * A null kind means an ordinary node, not an already converted value.
     */
    static boolean truth(Object x, NodeKind kind) {
        if (x == null || x == NodeWalker.MISSING) return false;
        JsonType xjt = kind == null ? JsonType.of(x) : kind.jsonType();
        if (xjt.isNull()) return false;
        if (xjt.isBoolean()) return Boolean.TRUE.equals(NodeMapper.toBoolean(x, NodeConfig.DEFAULT));
        if (xjt.isNumber()) {
            Double number = NodeMapper.toDouble(x, NodeConfig.DEFAULT);
            return number != null && number != 0;
        }
        if (xjt.isString()) {
            String text = NodeMapper.toString(x, NodeConfig.DEFAULT);
            return text != null && !text.isEmpty();
        }
        if (xjt.isArray()) return NodeWalker.sizeInArray(x) > 0;
        return true;
    }

}
