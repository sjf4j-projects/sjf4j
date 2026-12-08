package org.sjf4j.testbench.path;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.path.*;
import org.sjf4j.path.JsonPath;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Existing dynamic paths, with equivalent runtime controls and stable mutable fixtures. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class CompiledPathAccessBenchmark {
    @CompiledNavigator
    public interface Paths {
        @GetByPath("$.items[0].name") Object get(Object root);
        @PutByPath("$.items[0].name") Object put(Object root, Object value);
        @PutIfParentPresentByPath("$.items[0].name") Object conditional(Object root, Object value);
        @EnsurePutByPath("$.items[0].name") Object ensure(Object root, Object value);
        @EnsurePutIfAbsentByPath("$.items[0].name") Object absent(Object root, Object value);
    }

    @Param({"map", "jsonnode"}) public String representation;
    @Param({"plain", "nested"}) public String wrapper;
    private Object root;
    private Object value;
    private Paths compiled;
    private JsonPath path;

    @Setup(Level.Trial)
    public void setup() throws Exception {
        String json = "{\"items\":[{\"name\":\"value\"}]}";
        ObjectMapper mapper = new ObjectMapper();
        Object plain = "map".equals(representation) ? mapper.readValue(json, Map.class) : mapper.readTree(json);
        root = "nested".equals(wrapper) ? Optional.of(Optional.of(plain)) : plain;
        compiled = CompiledInstances.create(Paths.class);
        path = JsonPath.parse("$.items[0].name");
        value = path.getNode(root);
        if (value == null || !Objects.equals(value, compiled.get(root))
                || !Objects.equals(value, compiled.put(root, value))
                || !Objects.equals(value, compiled.conditional(root, value))
                || !Objects.equals(value, compiled.ensure(root, value))
                || !Objects.equals(value, compiled.absent(root, value))) {
            throw new IllegalStateException("non-equivalent existing path fixture");
        }
    }

    private Object nativeParent() {
        Object current = root;
        while (current instanceof Optional<?>) current = ((Optional<?>) current).orElse(null);
        if (current instanceof Map) {
            return ((List<?>) ((Map<?, ?>) current).get("items")).get(0);
        }
        return ((JsonNode) current).get("items").get(0);
    }

    @SuppressWarnings("unchecked")
    private Object nativePut() {
        Object parent = nativeParent();
        if (parent instanceof Map) return ((Map<String, Object>) parent).put("name", value);
        return ((ObjectNode) parent).replace("name", (JsonNode) value);
    }

    @Benchmark public Object get_native() {
        Object parent = nativeParent();
        return parent instanceof Map ? ((Map<?, ?>) parent).get("name") : ((JsonNode) parent).get("name");
    }

    // All benchmark fixtures have existing parents and a non-null leaf.
    @Benchmark public Object put_native() { return nativePut(); }
    @Benchmark public Object conditional_native() { return nativePut(); }
    @Benchmark public Object ensure_native() { return nativePut(); }
    @Benchmark public Object absent_native() { return get_native(); }

    @Benchmark public Object get_runtime() { return path.getNode(root); }
    @Benchmark public Object get_compiled() { return compiled.get(root); }
    @Benchmark public Object put_runtime() { return path.put(root, value); }
    @Benchmark public Object put_compiled() { return compiled.put(root, value); }
    @Benchmark public Object conditional_runtime() { return path.putIfParentPresent(root, value); }
    @Benchmark public Object conditional_compiled() { return compiled.conditional(root, value); }
    @Benchmark public Object ensure_runtime() { return path.ensurePut(root, value); }
    @Benchmark public Object ensure_compiled() { return compiled.ensure(root, value); }
    @Benchmark public Object absent_runtime() { return path.ensurePutIfAbsent(root, value); }
    @Benchmark public Object absent_compiled() { return compiled.absent(root, value); }
}
