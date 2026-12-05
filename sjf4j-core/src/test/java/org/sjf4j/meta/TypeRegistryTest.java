package org.sjf4j.meta;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.sjf4j.Sjf4j;
import org.sjf4j.NodeKind;
import org.sjf4j.TypeReference;
import org.sjf4j.exception.BindingException;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.node.ValueCopy;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.fixture.JsonObjectPersonFixture;
import org.sjf4j.util.Asserts;
import org.sjf4j.value.ValueCodec;
import org.sjf4j.value.ValueInfo;
import org.sjf4j.value.ValueRegistry;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;


@Slf4j
public class TypeRegistryTest {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Role {
        private String name;
        private float percentage;
    }

    @Getter
    @Setter
    public static class Person extends JsonObject {
        private String name;
        private int age;
        private JsonObject info;
        private List<JsonObjectPersonFixture.Person> friends;
    }

    public static class ParentSameKey {
        public String key;
    }

    public static class ChildSameKey extends ParentSameKey {
        public int key;
    }

    @Test
    public void testRegisterPojo1() {
        PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(Person.class);
        log.info("pi={}", pi);
        assertNotNull(pi);
        assertEquals(4, pi.gettableProperties.length);
        assertNotNull(pi.propertyLookup.get("name").getterHandle);
        assertNotNull(pi.propertyLookup.get("name").setterHandle);
        assertEquals(int.class, pi.propertyLookup.get("age").type);
        assertEquals(JsonObject.class, pi.propertyLookup.get("info").type);
        assertEquals(new TypeReference<List<JsonObjectPersonFixture.Person>>(){}.getType(),
                pi.propertyLookup.get("friends").type);
    }

    @Test
    public void testInheritedFieldSameKeyChildWins() {
        PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(ChildSameKey.class);
        assertNotNull(pi.propertyLookup.get("key"));
        assertEquals(int.class, pi.propertyLookup.get("key").type);

        ChildSameKey pojo = Sjf4j.global().fromJson("{\"key\":123}", ChildSameKey.class);
        assertEquals(123, pojo.key);
    }

    @Test
    public void testOptionalTypesHaveFixedMetadata() {
        Class<?>[] types = {Optional.class, OptionalInt.class, OptionalLong.class, OptionalDouble.class};
        NodeKind[] kinds = {NodeKind.OPTIONAL, NodeKind.OPTIONAL_INT, NodeKind.OPTIONAL_LONG, NodeKind.OPTIONAL_DOUBLE};
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i];
            assertFalse(ReflectUtil.isFastNoneType(type));
            assertFalse(ReflectUtil.isPojoCandidate(type));
            TypeInfo ti = TypeRegistry.registerTypeInfo(type);
            assertFalse(ti.isNone());
            assertSame(type, ti.clazz);
            assertSame(kinds[i], ti.optionalKind);
            assertSame(ti, TypeRegistry.registerTypeInfo(type));
            assertSame(ti, LazyTypeInfo.of(type).get());
            assertNull(ti.pojoInfo);
            assertNull(ti.valueSet);
            assertNull(ti.externalNode);
            assertNull(ti.containerInfo);
            assertNull(ti.oneOfInfo);
            assertThrows(BindingException.class, () -> TypeRegistry.requireRegisteredPojoInfo(type));
        }
        assertNull(TypeInfo.NONE.optionalKind);
        assertNull(TypeRegistry.registerTypeInfo(ParentSameKey.class).optionalKind);
    }

    enum ScalarEnum {
        A { @Override public String toString() { return "a"; } }
    }

    static class ScalarNumber extends Number {
        @Override public int intValue() { return 0; }
        @Override public long longValue() { return 0; }
        @Override public float floatValue() { return 0; }
        @Override public double doubleValue() { return 0; }
    }

    @Test
    public void testUncommonScalarTypesRemainMetadataFree() {
        for (Class<?> type : new Class<?>[]{Character.class, Void.class, Number.class,
                ScalarNumber.class, Enum.class, ScalarEnum.A.getClass()}) {
            assertFalse(ReflectUtil.isPojoCandidate(type));
            assertSame(TypeInfo.NONE, TypeRegistry.registerTypeInfo(type));
            assertThrows(BindingException.class, () -> TypeRegistry.requireRegisteredPojoInfo(type));
        }
    }

    @Test
    public void testContainerClassificationIndependentOfConstructors() {
        // Standard interfaces are handled by the binding fast paths and
        // should not trigger TypeInfo cache registration.
        assertTrue(TypeRegistry.registerTypeInfo(Map.class) == TypeInfo.NONE);
        assertTrue(TypeRegistry.registerTypeInfo(List.class) == TypeInfo.NONE);
        assertTrue(TypeRegistry.registerTypeInfo(Set.class) == TypeInfo.NONE);

        Class<?>[] mapTypes = {java.util.LinkedHashMap.class,
                Collections.unmodifiableMap(Collections.singletonMap("a", 1)).getClass()};
        Class<?>[] listTypes = {ArrayList.class, Arrays.asList("x").getClass()};
        Class<?>[] setTypes = {java.util.LinkedHashSet.class,
                Collections.singleton("z").getClass()};

        for (Class<?> type : mapTypes) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(type);
            assertEquals(org.sjf4j.NodeKind.OBJECT_MAP, ti.containerInfo.kind);
            assertTrue(ti.externalNode == null);
        }
        for (Class<?> type : listTypes) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(type);
            assertEquals(org.sjf4j.NodeKind.ARRAY_LIST, ti.containerInfo.kind);
            assertTrue(ti.externalNode == null);
        }
        for (Class<?> type : setTypes) {
            TypeInfo ti = TypeRegistry.registerTypeInfo(type);
            assertEquals(org.sjf4j.NodeKind.ARRAY_SET, ti.containerInfo.kind);
            assertTrue(ti.externalNode == null);
        }

        assertTrue(TypeRegistry.registerTypeInfo(Arrays.asList("x").getClass())
                .containerInfo.noArgsCtorHandle == null);
        assertNotNull(TypeRegistry.registerTypeInfo(ArrayList.class).containerInfo.noArgsCtorHandle);
        assertThrows(BindingException.class,
                () -> TypeRegistry.requireRegisteredPojoInfo(Map.class));
    }

    @Test
    public void testContainerFactoryFallback() {
        assertThrows(BindingException.class, () -> TypeRegistry.newMapContainer(Collections.singletonMap("a", 1).getClass(), 0, false));
        Map<String, Object> map = TypeRegistry.newMapContainer(Collections.singletonMap("a", 1).getClass(), 0, true);
        assertTrue(map.isEmpty());

        assertThrows(BindingException.class, () -> TypeRegistry.newListContainer(Arrays.asList("x").getClass(), 3, false));
        List<Object> list = TypeRegistry.newListContainer(Arrays.asList("x").getClass(), 3, true);
        assertTrue(list.isEmpty());

        assertThrows(BindingException.class, () -> TypeRegistry.newSetContainer(Collections.singleton("z").getClass(), 0, false));
        Set<Object> set = TypeRegistry.newSetContainer(Collections.singleton("z").getClass(), 0, true);
        assertTrue(set.isEmpty());
    }

    @Test
    public void testSizedDefaultContainers() {
        Map<String, Integer> map = TypeRegistry.newMapContainer(Map.class, 13, false);
        List<Integer> list = TypeRegistry.newListContainer(List.class, 13, false);
        List<Integer> arrayList = TypeRegistry.newListContainer(ArrayList.class, 13, false);
        Set<Integer> set = TypeRegistry.newSetContainer(Set.class, 13, false);
        for (int i = 0; i < 13; i++) {
            map.put(Integer.toString(i), i);
            list.add(i);
            arrayList.add(i);
            set.add(i);
        }
        assertEquals(13, map.size());
        assertEquals(13, list.size());
        assertEquals(13, arrayList.size());
        assertEquals(13, set.size());

        assertTrue(TypeRegistry.newListContainer(List.class, 0, false).isEmpty());
    }

    @Test
    public void testInvoke1() {
        Person p1 = new Person();
        PojoInfo pi = TypeRegistry.requireRegisteredPojoInfo(Person.class);
        PropertyInfo fi = pi.propertyLookup.get("name");

        fi.invokeSetter(p1, "hahaha");
        String name1 = (String) fi.invokeGetter(p1);
    }



    @NodeValue
    public static class Day {
        protected final LocalDate localDate;
        public Day(LocalDate localDate) {
            this.localDate = localDate;
        }

        @ValueToRaw
        public String encode() {
            return localDate.toString();
        }

        @RawToValue
        public static Day decode(String raw) {
            return new Day(LocalDate.parse(raw));
        }

        @ValueCopy
        public Day copy() {
            return new Day(localDate);
        }
    }

    public static class BigDay extends Day {
        public BigDay(LocalDate localDate) {
                super(localDate);
            }

        public static BigDay decode(String raw) {
                return new BigDay(LocalDate.parse(raw));
            }

        public BigDay copy() {
            return new BigDay(localDate);
        }
    }

    public static class CodecDay {
        protected final LocalDate localDate;

        public CodecDay(LocalDate localDate) {
            this.localDate = localDate;
        }
    }

    public static class CreatorPojo {
        private final String name;
        private final int age;

//        @NodeCreator
        public CreatorPojo(@NodeProperty("name") String name,
                           @NodeProperty("age") int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public int getAge() {
            return age;
        }
    }

    public static class CreatorPojoNoMatch {
        private final String name;

        @NodeCreator
        public CreatorPojoNoMatch(String name) {
            this.name = name;
        }
    }

    public static class JacksonCreatorPojo {
        private final String name;
        private final int age;

        @JsonCreator
        public JacksonCreatorPojo(@JsonProperty("name") String name,
                                  @JsonProperty("age") int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public int getAge() {
            return age;
        }
    }

    public static class JacksonAliasPojo {
        private final String name;

        @JsonCreator
        public JacksonAliasPojo(@JsonProperty("name")
                                @JsonAlias({"n", "nick"}) String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }

    public static class NodeAliasPojo {
        private final String name;

        @NodeCreator
        public NodeAliasPojo(@NodeProperty(value = "name", aliases = {"n", "nick"}) String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }
    }


    @Test
    public void testNodeValue1() {
        ValueInfo vci = TypeRegistry.registerTypeInfo(BigDay.class).valueSet.defaultInfo;
        log.info("vci={}", vci);
        assertNotNull(vci);

        LocalDate now = LocalDate.now();
        BigDay day = new BigDay(now);
        Object raw = vci.valueToRaw(day);
        log.info("raw={}", raw);
        assertEquals(now.toString(), raw);

        BigDay day2 = (BigDay) vci.rawToValue(raw);
        log.info("day2={}", day2);
        assertEquals(day.localDate, day2.localDate);

        BigDay big = Sjf4j.global().fromJson("\"2026-01-01\"", BigDay.class);
        log.info("big={}", big);
        assertEquals("\"2026-01-01\"", Sjf4j.global().toJsonString(big));
    }


    @Test
    public void testNodeValue2() {
        ValueRegistry.register(new ValueCodec<CodecDay, String>() {
            @Override
            public String valueToRaw(CodecDay node) {
                return node.localDate.toString();
            }

            @Override
            public CodecDay rawToValue(String raw) {
                return new CodecDay(LocalDate.parse(raw));
            }

            @Override
            public Class<CodecDay> valueClazz() {
                return CodecDay.class;
            }

            @Override
            public Class<String> rawClazz() {
                return String.class;
            }
        }, null, false);

        ValueInfo vci = Asserts.notNull(ValueRegistry.resolve(CodecDay.class), "test").defaultInfo;
        log.info("vci={}", vci);
        assertNotNull(vci);

        CodecDay now = new CodecDay(LocalDate.now());
        String raw = (String) vci.valueToRaw(now);
        log.info("raw={} type={}", raw, raw.getClass());
        assertEquals(now.localDate.toString(), raw);

        CodecDay now2 = (CodecDay) vci.rawToValue(raw);
        log.info("now2={}", now2);
        assertEquals(now.localDate, now2.localDate);
    }

    @Test
    public void testRegisterValueCodecDuplicateFails() {
        assertThrows(BindingException.class, () -> ValueRegistry.register(new ValueCodec<LocalDate, String>() {
            @Override
            public String valueToRaw(LocalDate node) {
                return node.toString();
            }

            @Override
            public LocalDate rawToValue(String raw) {
                return LocalDate.parse(raw);
            }

            @Override
            public Class<LocalDate> valueClazz() {
                return LocalDate.class;
            }

            @Override
            public Class<String> rawClazz() {
                return String.class;
            }
        }, "iso", false));
    }

    /// Creator

    @Test
    public void testCreatorPojo() {
        Sjf4j sjf4j = Sjf4j.builder().build();
        String json = "{\"name\":\"Alice\",\"age\":18}";
        CreatorPojo pojo = sjf4j.fromJson(json, CreatorPojo.class);
        assertEquals("Alice", pojo.getName());
        assertEquals(18, pojo.getAge());
    }

    @Test
    public void testJackson2CreatorPojo() {
        String json = "{\"name\":\"Bob\",\"age\":20}";
        JacksonCreatorPojo pojo = Sjf4j.global().fromJson(json, JacksonCreatorPojo.class);
        assertEquals("Bob", pojo.getName());
        assertEquals(20, pojo.getAge());
    }

    @Test
    public void testJackson2AliasPojo() {
        String json = "{\"n\":\"Alice\"}";
        JacksonAliasPojo pojo = Sjf4j.global().fromJson(json, JacksonAliasPojo.class);
        assertEquals("Alice", pojo.getName());
    }

    @Test
    public void testNodeAliasPojo() {
        String json = "{\"nick\":\"Alice\"}";
        NodeAliasPojo pojo = Sjf4j.global().fromJson(json, NodeAliasPojo.class);
        assertEquals("Alice", pojo.getName());
    }

}
