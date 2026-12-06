package org.sjf4j.testbench.binding.runtime;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.TypeReference;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OptionalBackendTest {

    private static Binder<?, ?>[] backends(NodeConfig config) {
        return new Binder<?, ?>[]{
                new Jackson2Binder(config), new Jackson3Binder(config), new SimpleJsonBinder(config),
                new GsonBinder(config), new JsonpBinder(config), new SnakeBinder(config), new Fastjson2Binder(config)
        };
    }

    @Test
    void readsAndWritesAllWrapperKinds() {
        Type nested = new TypeReference<Optional<Optional<Integer>>>() {}.getType();
        for (Binder<?, ?> binder : backends(NodeConfig.DEFAULT)) {
            assertEquals(Optional.of("hello"), binder.readNode("\"hello\"", Optional.class));
            assertEquals(OptionalInt.of(7), binder.readNode("7", OptionalInt.class));
            assertEquals(OptionalLong.of(2147483648L), binder.readNode("2147483648", OptionalLong.class));
            assertEquals(OptionalDouble.of(1.25), binder.readNode("1.25", OptionalDouble.class));
            assertEquals(Optional.empty(), binder.readNode("null", nested));
            assertEquals(OptionalInt.empty(), binder.readNode("null", OptionalInt.class));
            assertEquals(OptionalLong.empty(), binder.readNode("null", OptionalLong.class));
            assertEquals(OptionalDouble.empty(), binder.readNode("null", OptionalDouble.class));
            assertEquals(Optional.of(Optional.of(7)), binder.readNode("7", nested));
            for (Object value : List.of(Optional.of("hello"), OptionalInt.of(7),
                    OptionalLong.of(2147483648L), OptionalDouble.of(1.25),
                    Optional.empty(), OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty())) {
                byte[] bytes = binder.writeNodeAsBytes(value);
                assertEquals(value, binder.readNode(bytes, value.getClass()));
                assertEquals(value, binder.readNode(new ByteArrayInputStream(bytes), value.getClass()));
                assertEquals(value, binder.readNode(new StringReader(binder.writeNodeAsString(value)), value.getClass()));
            }
            assertNull(binder.readNode(binder.writeNodeAsString(Optional.of(Optional.empty())), Object.class));
        }
    }

    public static class Child {
        public int count;
    }

    public static class Bean<T> {
        public Optional<T> value = Optional.empty();
        public OptionalInt number = OptionalInt.of(9);
        public OptionalLong missing = OptionalLong.of(5);
        public List<Optional<Child>> items;
        public Map<String, Optional<UUID>> ids;
        public Object dynamic;
    }

    public record Creator(Optional<Child> child, OptionalDouble number) {}

    @Test
    void typedContainersGenericPropertiesCreatorsAndCodecs() {
        Type beanType = new TypeReference<Bean<Child>>() {}.getType();
        Type arrayType = new TypeReference<Optional<Child>[]>() {}.getType();
        UUID id = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        String json = "{\"value\":{\"count\":3},\"number\":null,\"items\":[{\"count\":4},null],"
                + "\"ids\":{\"a\":\"" + id + "\",\"b\":null}}";
        for (Binder<?, ?> binder : backends(NodeConfig.DEFAULT)) {
            Bean<?> bean = (Bean<?>) binder.readNode(json, beanType);
            assertEquals(3, ((Child) bean.value.get()).count);
            assertEquals(OptionalInt.empty(), bean.number);
            assertEquals(OptionalLong.of(5), bean.missing);
            assertEquals(4, bean.items.get(0).get().count);
            assertEquals(Optional.empty(), bean.items.get(1));
            assertEquals(Optional.of(id), bean.ids.get("a"));
            assertEquals(Optional.empty(), bean.ids.get("b"));
            Bean<?> roundTrip = (Bean<?>) binder.readNode(binder.writeNodeAsString(bean), beanType);
            assertEquals(3, ((Child) roundTrip.value.get()).count);
            assertEquals(bean.ids, roundTrip.ids);
            Optional<?>[] array = (Optional<?>[]) binder.readNode("[{\"count\":6},null]", arrayType);
            assertEquals(6, ((Child) array[0].get()).count);
            assertEquals(Optional.empty(), array[1]);
            Creator creator = (Creator) binder.readNode("{\"child\":{\"count\":2},\"number\":null}", Creator.class);
            assertEquals(2, creator.child().get().count);
            assertEquals(OptionalDouble.empty(), creator.number());
        }
    }

    @Test
    void emptyMembersFollowNullPolicyAndArrayPositionsRemain() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("empty", Optional.of(OptionalInt.empty()));
        map.put("present", OptionalLong.of(8));
        map.put("array", Arrays.asList(Optional.empty(), OptionalInt.of(3)));
        Bean<Object> bean = new Bean<>();
        bean.dynamic = OptionalDouble.empty();
        for (boolean include : new boolean[]{true, false}) {
            for (Binder<?, ?> binder : backends(new NodeConfig(include))) {
                Map<?, ?> raw = (Map<?, ?>) binder.readNode(binder.writeNodeAsString(map), Map.class);
                assertEquals(include, raw.containsKey("empty"));
                assertNull(raw.get("empty"));
                assertEquals(8L, ((Number) raw.get("present")).longValue());
                List<?> array = (List<?>) raw.get("array");
                assertEquals(2, array.size());
                assertNull(array.get(0));
                assertEquals(3, ((Number) array.get(1)).intValue());
                Map<?, ?> rawBean = (Map<?, ?>) binder.readNode(binder.writeNodeAsString(bean), Map.class);
                assertEquals(include, rawBean.containsKey("value"));
                assertEquals(include, rawBean.containsKey("dynamic"));
                JsonObject object = JsonObject.of("empty", OptionalLong.empty(), "present", Optional.of("x"));
                Map<?, ?> rawObject = (Map<?, ?>) binder.readNode(binder.writeNodeAsString(object), Map.class);
                assertEquals(include, rawObject.containsKey("empty"));
                assertEquals("x", rawObject.get("present"));
            }
        }
    }

    @Test
    void optionalContentRetainsExactNumbers() {
        Type type = new TypeReference<Optional<Number>>() {}.getType();
        for (Binder<?, ?> binder : backends(NodeConfig.EXACT_NUMBERS)) {
            assertEquals(Optional.of(new BigDecimal("0.123456789123456789")),
                    binder.readNode("0.123456789123456789", type));
        }
    }
}
