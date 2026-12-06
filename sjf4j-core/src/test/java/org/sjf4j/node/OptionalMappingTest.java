package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class OptionalMappingTest {
    private static final NodeConfig CONFIG = NodeConfig.DEFAULT;
    private static final Sjf4j SJF4J = Sjf4j.global();

    public static class Source {
        public String name;
        public Integer count;
    }

    public static class Target {
        public Optional<String> name = Optional.of("initial");
        public OptionalInt count = OptionalInt.of(9);
    }

    public static class CreatorTarget {
        public final Optional<String> name;
        public final OptionalInt count;

        @NodeCreator
        public CreatorTarget(@NodeProperty("name") Optional<String> name,
                             @NodeProperty("count") OptionalInt count) {
            this.name = name;
            this.count = count;
        }
    }

    @Test
    void mapsOptionalToAndFromScalars() {
        assertEquals("x", SJF4J.convert(Optional.of("x"), String.class));
        assertEquals(Long.valueOf(7), SJF4J.convert(OptionalInt.of(7), Long.class));
        assertEquals(Optional.of("x"), SJF4J.convert("x", new TypeReference<Optional<String>>() {}));
        assertEquals(OptionalInt.of(7), SJF4J.convert(7L, OptionalInt.class));
        assertEquals(OptionalLong.of(7), SJF4J.convert(OptionalInt.of(7), OptionalLong.class));
        assertEquals(OptionalDouble.of(7.0), SJF4J.convert(OptionalLong.of(7), OptionalDouble.class));
        assertEquals(Optional.of(URI.create("https://example.com")),
                SJF4J.convert("https://example.com", new TypeReference<Optional<URI>>() {}));
        assertEquals(URI.create("https://example.com"),
                SJF4J.convert(Optional.of("https://example.com"), URI.class));
        assertThrows(BindingException.class, () -> SJF4J.convert("x", OptionalInt.class));
    }

    @Test
    void emptyAndNullSources() {
        assertEquals(Optional.empty(), SJF4J.convert(null, Optional.class));
        assertEquals(OptionalInt.empty(), SJF4J.convert(null, OptionalInt.class));
        assertEquals(OptionalLong.empty(), SJF4J.convert(Optional.empty(), OptionalLong.class));
        assertEquals(OptionalDouble.empty(), SJF4J.convert(OptionalInt.empty(), OptionalDouble.class));
        assertNull(SJF4J.convert(Optional.empty(), String.class));
        assertNull(SJF4J.convert(OptionalDouble.empty(), Double.class));
        assertNull(SJF4J.convert(Optional.of(Optional.empty()), String.class));
        assertNull(SJF4J.convert(null, String.class));
        assertNull(SJF4J.convert(null, Object.class));
    }

    @Test
    void mapsPropertiesAndCreatorArgumentsWithoutChangingMissingFieldSemantics() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("name", null);
        source.put("count", 3);
        Target target = SJF4J.convert(source, Target.class);
        assertEquals(Optional.empty(), target.name);
        assertEquals(OptionalInt.of(3), target.count);
        CreatorTarget created = SJF4J.convert(source, CreatorTarget.class);
        assertEquals(Optional.empty(), created.name);
        assertEquals(OptionalInt.of(3), created.count);

        Target missing = SJF4J.convert(new LinkedHashMap<>(), Target.class);
        assertEquals(Optional.of("initial"), missing.name);
        assertEquals(OptionalInt.of(9), missing.count);

        Source unwrapped = SJF4J.convert(target, Source.class);
        assertNull(unwrapped.name);
        assertEquals(Integer.valueOf(3), unwrapped.count);
    }

    @Test
    void convertsGenericContainersAndNestedWrappers() {
        List<Optional<Long>> values = SJF4J.convert(Arrays.asList(1, null, OptionalInt.of(2)),
                new TypeReference<List<Optional<Long>>>() {});
        assertEquals(Arrays.asList(Optional.of(1L), Optional.empty(), Optional.of(2L)), values);

        Optional<List<Long>> converted = SJF4J.convert(Optional.of(new ArrayList<>(Arrays.asList(1, 2))),
                new TypeReference<Optional<List<Long>>>() {});
        assertEquals(Optional.of(Arrays.asList(1L, 2L)), converted);

        Optional<Optional<String>> nested = SJF4J.convert(Optional.of("x"),
                new TypeReference<Optional<Optional<String>>>() {});
        assertEquals(Optional.of(Optional.of("x")), nested);
        assertEquals("x", SJF4J.convert(nested, String.class));

        OptionalInt[] array = SJF4J.convert(Arrays.asList(1, null), OptionalInt[].class);
        assertArrayEquals(new OptionalInt[]{OptionalInt.of(1), OptionalInt.empty()}, array);
    }

    @Test
    void directAdaptationPreservesStrictAndLenientRules() {
        assertEquals("x", NodeMapper.toString(Optional.of("x"), CONFIG));
        assertEquals("7", NodeMapper.asString(OptionalInt.of(7), CONFIG));
        assertEquals(Integer.valueOf(7), NodeMapper.toNumber(OptionalInt.of(7), CONFIG));
        assertEquals(Boolean.TRUE, NodeMapper.asBoolean(Optional.of("yes"), CONFIG));
        assertNull(NodeMapper.toNumber(OptionalLong.empty(), CONFIG));
        assertThrows(NodeException.class, () -> NodeMapper.toNumber(Optional.of("7"), CONFIG));
        assertEquals(OptionalInt.of(7), NodeMapper.as("7", OptionalInt.class, CONFIG));
        assertEquals(OptionalInt.empty(), NodeMapper.to(null, OptionalInt.class, CONFIG));

        List<Integer> list = new ArrayList<>(Arrays.asList(1, 2));
        assertSame(list, NodeMapper.toList(Optional.of(list), CONFIG));
        assertEquals(Arrays.asList(1L, 2L), NodeMapper.toList(Optional.of(list), Long.class, CONFIG));
        assertArrayEquals(new int[]{1, 2}, NodeMapper.to(Optional.of(list), int[].class, CONFIG));
        assertNull(NodeMapper.toMap(Optional.empty(), CONFIG));
        assertNull(NodeMapper.toArray(Optional.empty(), String.class, CONFIG));
    }

    @Test
    void shallowCopyTreatsOptionalLayersAsTransparent() {
        Map<String, Object> child = new LinkedHashMap<>();
        child.put("x", 1);
        List<Object> content = new ArrayList<>(Arrays.asList(child, Optional.of("x")));
        Optional<Optional<List<Object>>> source = Optional.of(Optional.of(content));
        Optional<Optional<List<Object>>> copied = Nodes.copy(source);
        assertNotSame(source, copied);
        assertNotSame(source.get(), copied.get());
        assertNotSame(content, copied.get().get());
        assertSame(child, copied.get().get().get(0));
        assertSame(content.get(1), copied.get().get().get(1));
        copied.get().get().clear();
        assertEquals(2, content.size());

        Optional<String> scalar = Optional.of("x");
        Optional<?> empty = Optional.empty();
        OptionalInt intValue = OptionalInt.of(7);
        OptionalLong longValue = OptionalLong.empty();
        OptionalDouble doubleValue = OptionalDouble.of(3.5);
        Optional<OptionalInt> nestedScalar = Optional.of(intValue);
        assertSame(scalar, Nodes.copy(scalar));
        assertSame(empty, Nodes.copy(empty));
        assertSame(intValue, Nodes.copy(intValue));
        assertSame(longValue, Nodes.copy(longValue));
        assertSame(doubleValue, Nodes.copy(doubleValue));
        assertSame(nestedScalar, Nodes.copy(nestedScalar));

        Map<String, Object> owner = new LinkedHashMap<>();
        owner.put("child", source);
        assertSame(source, Nodes.copy(owner).get("child"));
    }

    @Test
    void copyRetainsWrappersAndRawConversionRemovesThem() {
        List<Object> content = new ArrayList<>();
        content.add(Optional.of("x"));
        content.add(OptionalInt.empty());
        Optional<List<Object>> source = Optional.of(content);

        assertSame(source, SJF4J.convert(source, Object.class));
        Optional<List<Object>> shallow = Nodes.copy(source);
        assertNotSame(source, shallow);
        assertNotSame(content, shallow.get());
        assertEquals(content, shallow.get());
        assertSame(content.get(0), shallow.get().get(0));
        assertSame(content.get(1), shallow.get().get(1));
        Optional<List<Object>> copy = SJF4J.deepCopy(source);
        assertNotSame(content, copy.get());
        assertEquals(content, copy.get());

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("value", source);
        map.put("empty", OptionalLong.empty());
        Map<?, ?> raw = (Map<?, ?>) SJF4J.convertToRaw(map);
        assertEquals(Arrays.asList("x", null), raw.get("value"));
        assertTrue(raw.containsKey("empty"));
        assertNull(raw.get("empty"));
        assertNull(SJF4J.convertToRaw(Optional.of(Optional.empty())));
        assertEquals(7.0, SJF4J.convertToRaw(OptionalDouble.of(7)));
        assertEquals("https://example.com", SJF4J.convertToRaw(Optional.of(URI.create("https://example.com"))));
    }
}
