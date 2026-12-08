package org.sjf4j.testbench.path;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.path.*;
import org.sjf4j.path.JsonPath;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Dynamic Ensure creation with an absent root member or an absent array element.
 * Each invocation resets the same mutable fixture inside the timed operation;
 * all implementations include the identical allocation-free reset.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class CompiledEnsureMissingBenchmark {
    @CompiledNavigator
    public interface Paths {
        @EnsurePutByPath("$.items[0].name") Object ensure(Object root, Object value);
        @EnsurePutIfAbsentByPath("$.items[0].name") Object absent(Object root, Object value);
    }

    @Param({"map", "jsonnode"}) public String representation;
    @Param({"plain", "nested"}) public String wrapper;
    @Param({"root", "item"}) public String missing;

    private Object plain;
    private Object root;
    private Object items;
    private Object value;
    private boolean map;
    private boolean missingRoot;
    private Paths compiled;
    private JsonPath path;

    @SuppressWarnings("unchecked")
    @Setup(Level.Trial)
    public void setup() {
        map = "map".equals(representation);
        missingRoot = "root".equals(missing);
        if (map) {
            Map<String, Object> object = new LinkedHashMap<>();
            List<Object> array = new ArrayList<>();
            if (!missingRoot) object.put("items", array);
            plain = object;
            items = array;
            value = "value";
        } else {
            ObjectNode object = JsonNodeFactory.instance.objectNode();
            ArrayNode array = JsonNodeFactory.instance.arrayNode();
            if (!missingRoot) object.set("items", array);
            plain = object;
            items = array;
            value = TextNode.valueOf("value");
        }
        root = "nested".equals(wrapper) ? Optional.of(Optional.of(plain)) : plain;
        compiled = CompiledInstances.create(Paths.class);
        path = JsonPath.parse("$.items[0].name");
        verify(ensure_native());
        verify(ensure_runtime());
        verify(ensure_compiled());
        verify(absent_native());
        verify(absent_runtime());
        verify(absent_compiled());
    }

    private void verify(Object old) {
        if (old != null || !Objects.equals(value, path.getNode(root))) {
            throw new IllegalStateException("non-equivalent missing-container fixture");
        }
    }

    private void reset() {
        if (map) {
            if (missingRoot) ((Map<?, ?>) plain).remove("items");
            else ((List<?>) items).clear();
        } else {
            if (missingRoot) ((ObjectNode) plain).remove("items");
            else ((ArrayNode) items).removeAll();
        }
    }

    @SuppressWarnings("unchecked")
    private Object nativeEnsure() {
        Object current = root;
        while (current instanceof Optional<?>) current = ((Optional<?>) current).orElse(null);
        if (map) {
            Map<String, Object> object = (Map<String, Object>) current;
            List<Object> array = (List<Object>) object.get("items");
            if (array == null) {
                array = new ArrayList<>();
                object.put("items", array);
            }
            Map<String, Object> child = new LinkedHashMap<>();
            array.add(child);
            return child.put("name", value);
        }
        ObjectNode object = (ObjectNode) current;
        ArrayNode array = (ArrayNode) object.get("items");
        if (array == null) {
            array = JsonNodeFactory.instance.arrayNode();
            object.set("items", array);
        }
        ObjectNode child = JsonNodeFactory.instance.objectNode();
        array.add(child);
        return child.replace("name", (JsonNode) value);
    }

    @Benchmark public Object ensure_native() { reset(); return nativeEnsure(); }
    @Benchmark public Object ensure_runtime() { reset(); return path.ensurePut(root, value); }
    @Benchmark public Object ensure_compiled() { reset(); return compiled.ensure(root, value); }
    @Benchmark public Object absent_native() { reset(); return nativeEnsure(); }
    @Benchmark public Object absent_runtime() { reset(); return path.ensurePutIfAbsent(root, value); }
    @Benchmark public Object absent_compiled() { reset(); return compiled.absent(root, value); }
}
