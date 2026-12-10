package org.sjf4j.path;

import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.PathSupport.EncodedValue;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Asserts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

    /** Evaluates an operand in a value-consuming context rather than a query context. */
    default Object evalValue(Object rootNode, Object currentNode, NodeWalker.Access access) {
        return eval(rootNode, currentNode, access);
    }

    /**
     * Evaluates this expression and converts the result to boolean.
     */
    default boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
        Object v = eval(rootNode, currentNode, access);
        return truth(v);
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

        /**
         * Creates a literal expression.
         */
        public LiteralExpr(Object value) {
            this.value = value;
        }

        public Object value() {
            return value;
        }

        @Override
        public Object eval(Object rootNode, Object currentNode, NodeWalker.Access access) {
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
        public Object evalValue(Object rootNode, Object currentNode, NodeWalker.Access access) {
            Object container = path.rooted() ? rootNode : currentNode;
            if (!path.singleGet) return path.eval(container);
            return path._findValueRaw(container, path.length(), access);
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
                return truth(path._eval(container));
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
            return truth == unary.evalTruth(rootNode, currentNode, access);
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
            if (op == Op.AND) {
                return left.evalTruth(rootNode, currentNode, access)
                        && right.evalTruth(rootNode, currentNode, access);
            }
            if (op == Op.OR) {
                return left.evalTruth(rootNode, currentNode, access)
                        || right.evalTruth(rootNode, currentNode, access);
            }

            Object a = left.evalValue(rootNode, currentNode, access);
            Object b = right.evalValue(rootNode, currentNode, access);
            _requireScalarFunctionResult(left, a);
            _requireScalarFunctionResult(right, b);
            return FilterExpr.compare(op, a, b);
        }

        private static void _requireScalarFunctionResult(FilterExpr expr, Object value) {
            if (expr instanceof PathExpr) {
                PathExpr pathExpr = (PathExpr) expr;
                if (!pathExpr.path.singleGet && pathExpr.path.tail() instanceof PathSegment.Function) {
                    JsonType type = PathSupport.jsonType(value);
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
        public Object evalValue(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return _eval(rootNode, currentNode, access, true);
        }

        @Override
        public boolean evalTruth(Object rootNode, Object currentNode, NodeWalker.Access access) {
            return truth(evalValue(rootNode, currentNode, access));
        }

        private Object _eval(Object rootNode, Object currentNode, NodeWalker.Access access, boolean scalar) {
            int size = args.size();
            if (size == 0) throw new NodeException("function '" + name + "' requires a target argument");
            boolean valueRaw = FunctionRegistry.usesValueRaw(name) || (scalar && "value".equals(name));
            Object target = valueRaw ? args.get(0).evalValue(rootNode, currentNode, access)
                    : args.get(0).eval(rootNode, currentNode, access);
            if (regexCall != null) {
                return regexCall.apply(target, args.get(1).evalValue(rootNode, currentNode, access));
            }
            Object[] values = size <= 1 ? NO_ARGS : new Object[size - 1];
            for (int i = 1; i < size; i++) {
                values[i - 1] = args.get(i).eval(rootNode, currentNode, access);
            }
            return FunctionRegistry.invoke(name, target, values);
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
        public Object evalValue(Object rootNode, Object currentNode, NodeWalker.Access access) {
            if (literalValues != null) return literalValues;
            List<Object> values = new ArrayList<>(exprs.size());
            for (FilterExpr expr : exprs) values.add(expr.evalValue(rootNode, currentNode, access));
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
     * Shared by interpreted and generated filter implementations.
     */
    static boolean compare(Op op, Object a, Object b) {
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
        switch (op) {
            case EQ: return eq(a, b);
            case NE: return !eq(a, b);
            case GT: return gt(a, b);
            case GE: return ge(a, b);
            case LT: return lt(a, b);
            case LE: return le(a, b);
            case MATCH: return match(a, b);
            case IN: return in(a, b);
            case NIN: return !in(a, b);
            default: throw new IllegalArgumentException("not a comparison operator: " + op);
        }
    }

    /**
     * Returns true when two values are node-equivalent.
     */
    static boolean eq(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        if (a instanceof EncodedValue) return a.equals(b);
        if (b instanceof EncodedValue) return false;
        return NodeWalker.equals(a, b, NodeConfig.DEFAULT);
    }

    /**
     * Returns true when a is greater than b.
     */
    static boolean gt(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        JsonType ajt = PathSupport.jsonType(a);
        JsonType bjt = PathSupport.jsonType(b);
        if (ajt.isNumber() && bjt.isNumber()) {
            Number left = NodeMapper.toNumber(a, NodeConfig.DEFAULT);
            Number right = NodeMapper.toNumber(b, NodeConfig.DEFAULT);
            return left != null && right != null && Numbers.compare(left, right) > 0;
        }
        if (ajt.isString() && bjt.isString()) {
            String left = NodeMapper.toString(a, NodeConfig.DEFAULT);
            String right = NodeMapper.toString(b, NodeConfig.DEFAULT);
            return left != null && right != null && left.compareTo(right) > 0;
        }
        return false;
    }

    /**
     * Returns true when a is greater than or equal to b.
     */
    static boolean ge(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        JsonType ajt = PathSupport.jsonType(a);
        JsonType bjt = PathSupport.jsonType(b);
        if (ajt.isNumber() && bjt.isNumber()) {
            Number left = NodeMapper.toNumber(a, NodeConfig.DEFAULT);
            Number right = NodeMapper.toNumber(b, NodeConfig.DEFAULT);
            return left != null && right != null && Numbers.compare(left, right) >= 0;
        }
        if (ajt.isString() && bjt.isString()) {
            String left = NodeMapper.toString(a, NodeConfig.DEFAULT);
            String right = NodeMapper.toString(b, NodeConfig.DEFAULT);
            return left != null && right != null && left.compareTo(right) >= 0;
        }
        return false;
    }

    /**
     * Returns true when a is less than b.
     */
    static boolean lt(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        JsonType ajt = PathSupport.jsonType(a);
        JsonType bjt = PathSupport.jsonType(b);
        if (ajt.isNumber() && bjt.isNumber()) {
            Number left = NodeMapper.toNumber(a, NodeConfig.DEFAULT);
            Number right = NodeMapper.toNumber(b, NodeConfig.DEFAULT);
            return left != null && right != null && Numbers.compare(left, right) < 0;
        }
        if (ajt.isString() && bjt.isString()) {
            String left = NodeMapper.toString(a, NodeConfig.DEFAULT);
            String right = NodeMapper.toString(b, NodeConfig.DEFAULT);
            return left != null && right != null && left.compareTo(right) < 0;
        }
        return false;
    }

    /**
     * Returns true when a is less than or equal to b.
     */
    static boolean le(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        JsonType ajt = PathSupport.jsonType(a);
        JsonType bjt = PathSupport.jsonType(b);
        if (ajt.isNumber() && bjt.isNumber()) {
            Number left = NodeMapper.toNumber(a, NodeConfig.DEFAULT);
            Number right = NodeMapper.toNumber(b, NodeConfig.DEFAULT);
            return left != null && right != null && Numbers.compare(left, right) <= 0;
        }
        if (ajt.isString() && bjt.isString()) {
            String left = NodeMapper.toString(a, NodeConfig.DEFAULT);
            String right = NodeMapper.toString(b, NodeConfig.DEFAULT);
            return left != null && right != null && left.compareTo(right) <= 0;
        }
        return false;
    }

    /**
     * Returns true when value a matches regex b.
     */
    static boolean match(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        if (!(b instanceof Pattern)) return b instanceof Regex && matchRegex(a, (Regex) b);
        if (a == null) return false;
        Pattern p = (Pattern) b;

        JsonType ajt = PathSupport.jsonType(a);
        if (ajt.isString()) {
            String text = NodeMapper.toString(a, NodeConfig.DEFAULT);
            return text != null && p.matcher(text).find();
        }

        // Matches if at least one element in the array matches
        if (ajt.isArray()) {
            return NodeWalker.anyMatchInArray(a, (i, v) -> {
                if (!JsonType.of(v).isString()) return false;
                String text = NodeMapper.toString(v, NodeConfig.DEFAULT);
                return text != null && p.matcher(text).find();
            });
        }

        return false;
    }

    /**
     * Matches using a custom compiled regex. Keep the JDK Pattern path direct.
     */
    static boolean matchRegex(Object a, Regex regex) {
        if (a == null) return false;
        JsonType ajt = PathSupport.jsonType(a);
        if (ajt.isString()) {
            String text = NodeMapper.toString(a, NodeConfig.DEFAULT);
            return text != null && regex.find(text);
        }
        if (ajt.isArray()) {
            return NodeWalker.anyMatchInArray(a, (i, v) -> {
                if (!JsonType.of(v).isString()) return false;
                String text = NodeMapper.toString(v, NodeConfig.DEFAULT);
                return text != null && regex.find(text);
            });
        }
        return false;
    }

    /**
     * Returns true when array-like b contains a.
     */
    static boolean in(Object a, Object b) {
        if (a == NodeWalker.MISSING || b == NodeWalker.MISSING) return false;
        if (!PathSupport.jsonType(b).isArray()) return false;
        return NodeWalker.anyMatchInArray(b, (i, v) -> eq(a, v));
    }

    /**
     * Converts a value to boolean using JSONPath truthiness rules.
     *
     * <p>Falsy values are: null, false, numeric zero, empty string,
     * and empty array. Objects are treated as truthy.</p>
     */
    static boolean truth(Object x) {
        if (x == null || x == NodeWalker.MISSING) return false;
        if (x instanceof EncodedValue) return ((EncodedValue) x).raw != null;
        JsonType xjt = PathSupport.jsonType(x);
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
