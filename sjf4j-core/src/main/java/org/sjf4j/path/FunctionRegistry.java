package org.sjf4j.path;

import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.JsonType;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.util.Asserts;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;


/**
 * Registry for JSONPath functions used by {@link JsonPath#eval}.
 *
 * <p>Built-in functions are registered in the static initializer and cover
 * common JSONPath operations (length, sum, match, etc.). Custom functions
 * can be added at runtime via {@link #register(FunctionDescriptor)}.
 * Function names are unique; registered functions cannot be replaced or removed.
 */
public class FunctionRegistry {

    /**
     * Function signature for JSONPath functions.
     * Target is the function input value and args are additional literal or expression values.
     * Implementations must treat args as read-only because parsed paths may reuse the array.
     */
    @FunctionalInterface
    public interface PathFunction {
        Object apply(Object target, Object[] args);
    }

    public static class FunctionDescriptor {
        private final String name;
        private final PathFunction func;

        /**
         * Creates a function descriptor with name and implementation.
         */
        public FunctionDescriptor(String name, PathFunction func) {
            Asserts.notNull(name, "name");
            if (name.isEmpty()) throw new NodeException("function name must not be empty");
            Asserts.notNull(func, "func");
            this.name = name;
            this.func = func;
        }

        /**
         * Invokes the function with target and additional raw argument values.
         * Implementations must not mutate args.
         */
        public Object invoke(Object target, Object[] args) {
            return func.apply(target, args);
        }

        /**
         * Returns the function name.
         */
        public String getName() {
            return name;
        }
    }

    /*
     * --------------------------------------------------------------
     * Register
     * --------------------------------------------------------------
     */

    private static final Map<String, FunctionDescriptor> FUNCTION_CACHE = new ConcurrentHashMap<>();

    /**
     * Registers a function descriptor by its unique name.
     * <p>
     * Registration is global to the current JVM and is thread-safe.
     * @throws NodeException if the name is already registered
     */
    public static void register(FunctionDescriptor descriptor) {
        String name = descriptor.getName();
        if (FUNCTION_CACHE.putIfAbsent(name, descriptor) != null)
            throw new NodeException("function '" + name + "' is already registered");
    }

    /**
     * Returns true if a function is registered.
     */
    public static boolean exists(String name) {
        return FUNCTION_CACHE.containsKey(name);
    }

    /**
     * Returns a function descriptor or null if absent.
     */
    public static FunctionDescriptor get(String name) {
        return FUNCTION_CACHE.get(name);
    }

    /**
     * Invokes a registered function by name. A non-null kind identifies an
     * already converted ValueRaw target; null denotes an ordinary stored node.
     *
     * @throws NodeException when function is missing or invocation fails
     */
    public static Object invoke(String name, Object target, NodeKind kind, Object[] args) {
        FunctionDescriptor fd = get(name);
        if (fd == null) throw new NodeException("function '" + name + "' does not exist");
        try {
            if (kind != null) {
                JsonType type = kind.jsonType();
                switch (name) {
                    case "length": return length(target, type, args);
                    case "count": return count(target, type, args);
                    case "match":
                    case "search":
                        if (args.length != 1)
                            throw new NodeException(name + "(): expected exactly 1 argument, but got " + args.length);
                        JsonType argumentType = JsonType.of(args[0]);
                        return "match".equals(name)
                                ? match(target, type, args[0], argumentType, RegexEngine.DEFAULT)
                                : search(target, type, args[0], argumentType, RegexEngine.DEFAULT);
                }
            }
            return fd.invoke(target, args);
        } catch (BindingException | RegexRejectedException e) {
            throw e;
        } catch (Exception e) {
            throw new NodeException("function '" + name + "' invocation failed", e);
        }
    }

    /**
     * Returns an unmodifiable view of all registered function names.
     */
    public static Set<String> getFunctionNames() {
        return Collections.unmodifiableSet(FUNCTION_CACHE.keySet());
    }

    /**
     * Prepares built-in regex functions, or returns null for ordinary functions.
     * Constant calls retain only the compiled regex; dynamic calls retain only
     * the engine. Registered functions cannot be replaced, so no lookup is needed.
     */
    static BiFunction<Object, Object, Object> createRegexCall(String name, RegexEngine engine, Object literal) {
        boolean fullMatch = "match".equals(name);
        if (!fullMatch && !"search".equals(name)) return null;

        if (literal instanceof String) {
            Regex compiled = compileRegex(engine, (String) literal);
            return fullMatch ? (target, argument) -> match(target, JsonType.STRING, compiled)
                    : (target, argument) -> search(target, JsonType.STRING, compiled);
        }
        return fullMatch ? (target, argument) -> match(target, JsonType.STRING, argument, JsonType.STRING, engine)
                : (target, argument) -> search(target, JsonType.STRING, argument, JsonType.STRING, engine);
    }

    /** Built-ins whose target consumes ValueRaw rather than a stored node. */
    static boolean usesValueRaw(String name) {
        return "length".equals(name) || "count".equals(name)
                || "match".equals(name) || "search".equals(name);
    }

    private static Object length(Object node, JsonType type, Object[] args) {
        if (args.length != 0)
            throw new NodeException("length(): expected exactly 0 arguments, but got " + args.length);
        switch (type) {
            case STRING:
                String text = NodeMapper.toString(node, NodeConfig.DEFAULT);
                return text == null ? null : text.length();
            case OBJECT: return NodeWalker.sizeInObject(node);
            case ARRAY: return NodeWalker.sizeInArray(node);
            default: return null;
        }
    }

    private static Object count(Object node, JsonType type, Object[] args) {
        if (args.length != 0)
            throw new NodeException("count(): expected exactly 0 arguments, but got " + args.length);
        return type.isArray() ? NodeWalker.sizeInArray(node) : null;
    }

    // RFC 9535 sections 2.4.6 and 2.4.7: invalid I-Regexp patterns yield LogicalFalse.
    // Cache that result for invalid literals without a null check on the matching path.
    // RegexRejectedException is not a syntax error and must propagate.
    private static final Regex NEVER_MATCH = new Regex() {
        // A failed compilation has no compiled expression; keep the shared sentinel.
        @Override public String expression() { return null; }
        @Override public boolean matches(String input) { return false; }
        @Override public boolean find(String input) { return false; }
    };

    /** Compiles an RFC 9535 function pattern; invalid patterns return a shared
     * never-matching sentinel whose expression() is null. */
    public static Regex compileRegex(RegexEngine engine, String expression) {
        try {
            return engine.create(expression);
        } catch (RegexCompileException invalidPattern) {
            // Invalid or unsupported expressions do not match; security rejections propagate.
            return NEVER_MATCH;
        }
    }

    // RFC 9535: either non-string argument yields LogicalFalse.
    public static boolean match(Object target, JsonType targetType, Object argument, JsonType argumentType, RegexEngine engine) {
        if (targetType != JsonType.STRING || argumentType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).matches(text);
    }

    public static boolean search(Object target, JsonType targetType, Object argument, JsonType argumentType, RegexEngine engine) {
        if (targetType != JsonType.STRING || argumentType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        String pattern = NodeMapper.toString(argument, NodeConfig.DEFAULT);
        return text != null && pattern != null && compileRegex(engine, pattern).find(text);
    }

    public static boolean match(Object target, JsonType targetType, Regex compiled) {
        if (targetType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.matches(text);
    }

    public static boolean search(Object target, JsonType targetType, Regex compiled) {
        if (targetType != JsonType.STRING) return false;
        String text = NodeMapper.toString(target, NodeConfig.DEFAULT);
        return text != null && compiled.find(text);
    }

    // Pre-register built-in functions
    static {
        register(new FunctionDescriptor("length", (target, args) -> length(target, JsonType.of(target), args)));
        register(new FunctionDescriptor("count", (target, args) -> count(target, JsonType.of(target), args)));
        register(new FunctionDescriptor("match", (target, args) -> {
            if (args.length != 1)
                throw new NodeException("match(): expected exactly 1 argument, but got " + args.length);
            return match(target, JsonType.of(target), args[0], JsonType.of(args[0]), RegexEngine.DEFAULT);
        }));
        register(new FunctionDescriptor("search", (target, args) -> {
            if (args.length != 1)
                throw new NodeException("search(): expected exactly 1 argument, but got " + args.length);
            return search(target, JsonType.of(target), args[0], JsonType.of(args[0]), RegexEngine.DEFAULT);
        }));

        // value
        FunctionRegistry.register(new FunctionDescriptor("value", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("value(): expected exactly 0 arguments, but got " + args.length);
            return target;
        }));

        // sum
        FunctionRegistry.register(new FunctionDescriptor("sum", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("sum(): expected exactly 0 arguments, but got " + args.length);
            Object node = target;
            double[] sum = new double[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, v) -> {
                        Double d = NodeMapper.toDouble(v, NodeConfig.DEFAULT);
                        if (d != null) sum[0] += d;
                    });
            }
            return sum[0];
        }));

        // min
        FunctionRegistry.register(new FunctionDescriptor("min", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("min(): expected exactly 0 arguments, but got " + args.length);
            Object node = target;
            Double[] min = new Double[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, n) -> {
                        Double d = NodeMapper.toDouble(n, NodeConfig.DEFAULT);
                        if (d != null) {
                            if (min[0] == null || min[0] > d) min[0] = d;
                        }
                    });
            }
            return min[0];
        }));

        // max
        FunctionRegistry.register(new FunctionDescriptor("max", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("max(): expected exactly 0 arguments, but got " + args.length);
            Object node = target;
            Double[] max = new Double[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, n) -> {
                        Double d = NodeMapper.toDouble(n, NodeConfig.DEFAULT);
                        if (d != null) {
                            if (max[0] == null || max[0] < d) max[0] = d;
                        }
                    });
            }
            return max[0];
        }));

        // avg
        FunctionRegistry.register(new FunctionDescriptor("avg", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("avg(): expected exactly 0 arguments, but got " + args.length);
            Object node = target;
            double[] sum = new double[1];
            int[] cnt = new int[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, n) -> {
                        Double d = NodeMapper.toDouble(n, NodeConfig.DEFAULT);
                        if (d != null) {
                            sum[0] += d;
                            cnt[0]++;
                        }
                    });
            }

            return cnt[0] == 0 ? null : (sum[0] / cnt[0]);
        }));

        // stddev
        FunctionRegistry.register(new FunctionDescriptor("stddev", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("stddev(): expected exactly 0 arguments, but got " + args.length);
            Object node = target;
            double[] sum = new double[1];
            int[] cnt = new int[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, n) -> {
                        Double d = NodeMapper.toDouble(n, NodeConfig.DEFAULT);
                        if (d != null) {
                            sum[0] += d;
                            cnt[0]++;
                        }
                    });
            }

            if (cnt[0] == 0) return null;
            double avg = sum[0] / cnt[0];
            double[] qe = new double[1];
            switch (JsonType.of(node)) {
                case ARRAY:
                    NodeWalker.forEachArray(node, (i, n) -> {
                        Double d = NodeMapper.toDouble(n, NodeConfig.DEFAULT);
                        if (d != null) {
                            qe[0] += (d - avg) * (d - avg);
                        }
                    });
            }
            return Math.sqrt(qe[0] / cnt[0]);
        }));

        // first
        FunctionRegistry.register(new FunctionDescriptor("first", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("first(): expected exactly 0 arguments, but got " + args.length);
            return _arrayEnd(target, 0);
        }));

        // last
        FunctionRegistry.register(new FunctionDescriptor("last", (target, args) -> {
            if (args.length != 0)
                throw new NodeException("last(): expected exactly 0 arguments, but got " + args.length);
            return _arrayEnd(target, -1);
        }));

    }

    /** Reads an indexed endpoint without allocating presence metadata. */
    private static Object _arrayEnd(Object node, int index) {
        while (node instanceof Optional<?>) {
            node = ((Optional<?>) node).orElse(null);
        }
        if (node instanceof Set || !JsonType.of(node).isArray()) return null;
        return NodeWalker.getInArray(node, index);
    }

}
