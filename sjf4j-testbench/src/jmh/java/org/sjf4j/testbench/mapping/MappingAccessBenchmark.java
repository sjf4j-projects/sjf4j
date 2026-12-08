package org.sjf4j.testbench.mapping;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.mapping.CompiledMapper;
import org.sjf4j.annotation.mapping.Mapping;
import org.sjf4j.annotation.mapping.MappingOptions;
import org.sjf4j.annotation.mapping.ObjectPolicy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Focused diagnostics for compiled source access and target entry policies. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class MappingAccessBenchmark {

    public record Typed(Object name, Object city) {}
    public record OptionalTarget(Optional<String> name, Optional<String> city) {}

    public static class Target {
        public Object name = "initial";
        public Object city = "initial";
    }

    public static class TextTarget {
        public String name = "initial";
        public String city = "initial";
    }

    @CompiledMapper
    public interface Mapper {
        Target pojo(Typed source);
        Target map(Map<String, Object> source);
        Target dynamic(Object source);
        TextTarget external(JsonNode source);
        OptionalTarget creator(Map<String, Object> source);

        @Mapping(target = "name", source = "$.child.name")
        @Mapping(target = "city", source = "$.items[-1]")
        Target path(Map<String, Object> source);

        @MappingOptions(objects = ObjectPolicy.PUT_IF_ABSENT)
        void putAbsent(Map<String, String> target, Map<String, String> source);

        @MappingOptions(objects = ObjectPolicy.PUT_IF_PRESENT)
        void putPresent(Map<String, String> target, Map<String, String> source);
    }

    @State(Scope.Thread)
    public static class Inputs {
        @Param({"present", "null", "missing"})
        public String shape;

        Mapper mapper;
        Typed typed;
        Map<String, Object> map;
        Object dynamic;
        JsonNode external;
        Map<String, Object> path;
        Map<String, Object> wrappedPath;
        Map<String, String> updateSource;
        Map<String, String> updateTarget;

        @Setup(Level.Trial)
        public void setup() {
            mapper = CompiledInstances.create(Mapper.class);
            map = new LinkedHashMap<>();
            ObjectNode json = JsonNodeFactory.instance.objectNode();
            List<Object> items = new ArrayList<>();
            if ("present".equals(shape)) {
                map.put("name", "Ada");
                map.put("city", "London");
                json.put("name", "Ada").put("city", "London");
                items.add("London");
            } else if ("null".equals(shape)) {
                map.put("name", null);
                map.put("city", null);
                json.putNull("name").putNull("city");
                items.add(null);
            }
            typed = new Typed(map.get("name"), map.get("city"));
            dynamic = map;
            external = json;
            path = Map.of("child", map, "items", items);
            wrappedPath = Map.of("child", Optional.of(Optional.of(map)),
                    "items", Optional.of(items));
            updateSource = Map.of("name", "Ada", "city", "London");
            updateTarget = new LinkedHashMap<>();
            if (!"missing".equals(shape)) {
                updateTarget.put("name", (String) map.get("name"));
                updateTarget.put("city", (String) map.get("city"));
            }

            // Fail before timing if the native control and generated operation differ.
            MappingAccessBenchmark b = new MappingAccessBenchmark();
            check(b.pojo_native(this), b.pojo_compiled(this));
            check(b.map_native(this), b.map_compiled(this));
            check(b.dynamic_native(this), b.dynamic_compiled(this));
            check(b.path_native(this), b.path_compiled(this));
            check(b.wrapped_path_native(this), b.wrapped_path_compiled(this));
            TextTarget expected = b.external_native(this);
            TextTarget actual = b.external_compiled(this);
            equal(expected.name, actual.name);
            equal(expected.city, actual.city);
            equal(b.creator_native(this), b.creator_compiled(this));
            equal(b.put_absent_native(this), b.put_absent_compiled(this));
            equal(b.put_present_native(this), b.put_present_compiled(this));
        }

        private static void check(Target expected, Target actual) {
            equal(expected.name, actual.name);
            equal(expected.city, actual.city);
        }

        private static void equal(Object expected, Object actual) {
            if (!Objects.equals(expected, actual)) {
                throw new IllegalStateException("Native/Compiled mismatch: " + expected + " != " + actual);
            }
        }
    }

    @Benchmark public Target pojo_compiled(Inputs s) { return s.mapper.pojo(s.typed); }

    @Benchmark public Target pojo_native(Inputs s) {
        Target target = new Target();
        target.name = s.typed.name();
        target.city = s.typed.city();
        return target;
    }

    @Benchmark public Target map_compiled(Inputs s) { return s.mapper.map(s.map); }

    @Benchmark public Target map_native(Inputs s) { return mapNative(s.map); }

    @Benchmark public Target dynamic_compiled(Inputs s) { return s.mapper.dynamic(s.dynamic); }

    // Native knows the concrete fixture representation; compiled sees Object.
    @Benchmark public Target dynamic_native(Inputs s) { return mapNative((Map<?, ?>) s.dynamic); }

    private static Target mapNative(Map<?, ?> source) {
        Target target = new Target();
        Object name = source.get("name");
        if (name != null || source.containsKey("name")) target.name = name;
        Object city = source.get("city");
        if (city != null || source.containsKey("city")) target.city = city;
        return target;
    }

    @Benchmark public TextTarget external_compiled(Inputs s) { return s.mapper.external(s.external); }

    @Benchmark public TextTarget external_native(Inputs s) {
        TextTarget target = new TextTarget();
        JsonNode name = s.external.get("name");
        if (name != null) target.name = name.textValue();
        JsonNode city = s.external.get("city");
        if (city != null) target.city = city.textValue();
        return target;
    }

    @Benchmark public Target path_compiled(Inputs s) { return s.mapper.path(s.path); }

    @Benchmark public Target path_native(Inputs s) {
        return pathNative((Map<?, ?>) s.path.get("child"), (List<?>) s.path.get("items"));
    }

    @Benchmark public Target wrapped_path_compiled(Inputs s) { return s.mapper.path(s.wrappedPath); }

    @Benchmark public Target wrapped_path_native(Inputs s) {
        Map<?, ?> child = (Map<?, ?>) ((Optional<?>) ((Optional<?>) s.wrappedPath.get("child")).orElse(null)).orElse(null);
        List<?> items = (List<?>) ((Optional<?>) s.wrappedPath.get("items")).orElse(null);
        return pathNative(child, items);
    }

    private static Target pathNative(Map<?, ?> child, List<?> items) {
        Target target = new Target();
        Object name = child.get("name");
        if (name != null || child.containsKey("name")) target.name = name;
        int size = items.size();
        if (size > 0) target.city = items.get(size - 1);
        return target;
    }

    @Benchmark public OptionalTarget creator_compiled(Inputs s) { return s.mapper.creator(s.map); }

    @Benchmark public OptionalTarget creator_native(Inputs s) {
        return new OptionalTarget(optional(s.map, "name"), optional(s.map, "city"));
    }

    private static Optional<String> optional(Map<String, Object> source, String key) {
        String value = (String) source.get(key);
        return value != null || source.containsKey(key) ? Optional.ofNullable(value) : null;
    }

    // Both implementations copy the initial target inside the measured operation.
    // This prevents mutations from changing the next invocation's presence state.
    @Benchmark public Map<String, String> put_absent_compiled(Inputs s) {
        Map<String, String> target = new LinkedHashMap<>(s.updateTarget);
        s.mapper.putAbsent(target, s.updateSource);
        return target;
    }

    @Benchmark public Map<String, String> put_absent_native(Inputs s) {
        Map<String, String> target = new LinkedHashMap<>(s.updateTarget);
        for (Map.Entry<String, String> entry : s.updateSource.entrySet()) {
            String key = entry.getKey();
            if (target.get(key) == null) target.put(key, entry.getValue());
        }
        return target;
    }

    @Benchmark public Map<String, String> put_present_compiled(Inputs s) {
        Map<String, String> target = new LinkedHashMap<>(s.updateTarget);
        s.mapper.putPresent(target, s.updateSource);
        return target;
    }

    @Benchmark public Map<String, String> put_present_native(Inputs s) {
        Map<String, String> target = new LinkedHashMap<>(s.updateTarget);
        for (Map.Entry<String, String> entry : s.updateSource.entrySet()) {
            String key = entry.getKey();
            if (target.get(key) != null) target.put(key, entry.getValue());
        }
        return target;
    }
}
