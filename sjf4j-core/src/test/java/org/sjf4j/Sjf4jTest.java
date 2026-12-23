package org.sjf4j;

import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.binding.simple.SimpleJsonBinderProvider;
import org.sjf4j.binding.simple.SimpleYamlBinder;
import org.sjf4j.binding.simple.SimpleYamlBinderProvider;
import org.sjf4j.exception.BindingException;
import org.sjf4j.exception.NodeException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Slf4j
public class Sjf4jTest {

    @Test
    void exactNumbersIsCopiedAndDoesNotChangeGlobalRuntime() {
        Sjf4j exact = Sjf4j.builder().jsonProvider(new SimpleJsonBinderProvider()).exactNumbers(true).build();
        Sjf4j copy = Sjf4j.builder(exact).build();
        Sjf4j ordinary = Sjf4j.builder(exact).exactNumbers(false).build();
        assertTrue(exact.nodeConfig().exactNumbers);
        assertTrue(copy.nodeConfig().exactNumbers);
        assertFalse(ordinary.nodeConfig().exactNumbers);
        assertFalse(Sjf4j.global().nodeConfig().exactNumbers);
        assertEquals(new java.math.BigDecimal("0.123456789123456789"),
                copy.fromJson("0.123456789123456789", Number.class));
        assertEquals(0.1d, ordinary.fromJson("0.1", Number.class));
    }

    @Test
    void testExplicitJsonBinderCreatesIsolatedRuntime() {
        Sjf4j first = Sjf4j.builder().jsonProvider(new SimpleJsonBinderProvider()).build();
        Sjf4j second = Sjf4j.builder().build();

        assertNotSame(first.jsonBinder(), second.jsonBinder());
        assertNotSame(first.jsonBinder(), Sjf4j.global().jsonBinder());
    }

    @Test
    void testJsonProviderSelectsSimpleBinderAndReceivesNodeConfig() {
        Sjf4j runtime = Sjf4j.builder()
                .exactNumbers(true)
                .jsonProvider(new SimpleJsonBinderProvider())
                .build();

        assertInstanceOf(SimpleJsonBinder.class, runtime.jsonBinder());
        assertTrue(runtime.nodeConfig().exactNumbers);
        assertEquals(new java.math.BigDecimal("0.123456789123456789"),
                runtime.fromJson("0.123456789123456789", Number.class));

        Sjf4j copy = Sjf4j.builder(runtime).build();
        assertInstanceOf(SimpleJsonBinder.class, copy.jsonBinder());
        assertEquals(new java.math.BigDecimal("0.123456789123456789"),
                copy.fromJson("0.123456789123456789", Number.class));
    }

    @Test
    void testYamlProviderCanSelectSimpleBinder() {
        Sjf4j runtime = Sjf4j.builder()
                .yamlProvider(new SimpleYamlBinderProvider())
                .build();

        assertInstanceOf(SimpleYamlBinder.class, runtime.yamlBinder());
        assertThrows(BindingException.class, () -> runtime.fromYaml("name: Alice"));

        Sjf4j copy = Sjf4j.builder(runtime).build();
        assertInstanceOf(SimpleYamlBinder.class, copy.yamlBinder());
    }



    // --------- Sample POJO ------------
    @ToString
    public static class Person {
        public String name;
        public int age;
        public Info info;
        public List<Baby> babies;
    }

    @ToString
    @EqualsAndHashCode
    public static class Info {
        public String email;
        public String city;
    }

    @ToString
    public static class Baby {
        public String name;
        public int age;
    }

    private static final String JSON_DATA = "{\"name\":\"Alice\",\"age\":30,\"info\":{\"email\":\"alice@example.com\",\"city\":\"Singapore\"}}";

    @Test
    public void testJson2Pojo1() {
        Person p1 = Sjf4j.global().fromJson(JSON_DATA, Person.class);
        log.info("p1={}", p1);

        JsonObject jo1 = JsonObject.fromNode(p1);
        log.info("jo1={}", jo1);

        JsonObject jo2 = JsonObject.fromNode(p1);
        log.info("jo2={}", jo2);
        assertEquals(jo1, jo2);

        JsonObject jo3 = Sjf4j.global().fromJson(JSON_DATA, JsonObject.class);
        log.info("jo3={}", jo3);

        Person p2 = Sjf4j.global().deepConvert(jo3, Person.class);
        log.info("p2={}", p2);
        assertNotEquals(p1, p2);

        assertEquals(Sjf4j.global().convertToRaw(p1), Sjf4j.global().convertToRaw(p2));
    }

    @Test
    public void testJson2Pojo2() {
        Person p1 = Sjf4j.global().fromJson(JSON_DATA, Person.class);
        log.info("p1={}", p1);

        JsonObject jo2 = JsonObject.fromNode(p1);
        log.info("jo2={}", jo2);

        Object n3 = Sjf4j.global().convertToRaw(p1);
        log.info("n3={}", n3);

        assertTrue(Nodes.equals(p1, n3));
        assertTrue(Nodes.equals(jo2, n3));
    }


    @OneOf(cases = {
            @OneOfCase(type = RuntimeCat.class, when = "cat"),
            @OneOfCase(type = RuntimeDog.class, when = "dog")
    }, discriminatorKey = "kind")
    interface RuntimePet {}

    static class RuntimeCat implements RuntimePet {
        public String kind;
        public String name;
        public int lives;
    }

    static class RuntimeDog implements RuntimePet {
        public String kind;
        public String name;
        public int bark;
    }

    static class RuntimeOuter {
        public RuntimeInner inner;
    }

    static class RuntimeInner {
        public Integer count;
    }

    static class RuntimeMapperSource {
        public String name;
    }

    static class RuntimeMapperTarget {
        public String name;
    }

    static class RuntimeNullableHolder {
        public String name;
        public String alias;
    }

    @Test
    void testBuilderCreatesUsableRuntime() {
        Sjf4j runtime = Sjf4j.builder()
                .jsonProvider(new SimpleJsonBinderProvider())
                .build();

        JsonObject user = runtime.fromJson("{\"name\":\"han\",\"age\":18}", JsonObject.class);
        assertEquals("han", user.getString("name"));
        assertEquals(18, user.getInt("age"));
        assertEquals("{\"name\":\"han\",\"age\":18}", runtime.toJsonString(user));

        Map<String, Object> map = runtime.deepConvert(
                user, new TypeReference<Map<String, Object>>() {});
        assertEquals("han", map.get("name"));

        Properties properties = runtime.toProperties(JsonObject.of("appName", "sjf4j"));
        assertEquals("sjf4j", properties.getProperty("appName"));
        JsonObject propertiesNode = runtime.fromProperties(properties, JsonObject.class);
        assertEquals("sjf4j", propertiesNode.getString("appName"));
    }

    @Test
    void testGlobalIsStableSingleton() {
        Sjf4j global = Sjf4j.global();

        assertSame(global, Sjf4j.global());
        assertSame(global.jsonBinder(), Sjf4j.global().jsonBinder());
    }

//    @Test
//    void testRuntimeFromJsonDoesNotUseRuntimeNodeFacadeInsideStreaming() {
//        AtomicInteger nodeFacadeReads = new AtomicInteger();
//        NodeFacade trackingNodeFacade = new NodeFacade() {
//            private final NodeFacade delegate = new SimpleNodeFacade();
//
//            @Override
//            public Object readNode(Object node, Type type, boolean deepCopy) {
//                nodeFacadeReads.incrementAndGet();
//                return delegate.readNode(node, type, deepCopy);
//            }
//
//            @Override
//            public Object writeNode(Object node) {
//                return delegate.writeNode(node);
//            }
//        };
//        Sjf4j runtime = Sjf4j.builder()
//                .jsonFacadeProvider(SimpleJsonFacade.provider())
//                .build();
//
//        RuntimePet pet = runtime.fromJson("{\"kind\":\"cat\",\"name\":\"Mimi\",\"lives\":9}", RuntimePet.class);
//
//        assertInstanceOf(RuntimeCat.class, pet);
//        assertEquals(0, nodeFacadeReads.get());
//    }

    @Test
    void testRuntimeFromNodeAlwaysIncludesBindingPath() {
        JsonObject invalidNode = JsonObject.of("inner", JsonObject.of("count", JsonObject.of("bad", true)));
        Sjf4j runtime = Sjf4j.builder().build();

        BindingException error = findBindingException(assertThrows(NodeException.class,
                () -> runtime.deepConvert(invalidNode, RuntimeOuter.class)));

        assertNotNull(error);
        assertTrue(error.hasPathSegment());
        assertTrue(error.getMessage().contains("at path"));
    }

    @Test
    void testDefaultJsonBindersAreIsolated() {
        Sjf4j first = Sjf4j.builder().build();
        Sjf4j second = Sjf4j.builder().build();

        assertNotSame(first.jsonBinder(), second.jsonBinder());
        assertNotSame(first.jsonBinder(), Sjf4j.global().jsonBinder());
    }

//    @Test
//    void testRuntimeMapperBuilderUsesDefaultNodeFacade() {
//        AtomicInteger nodeFacadeReads = new AtomicInteger();
//        NodeFacade trackingNodeFacade = new NodeFacade() {
//            private final NodeFacade delegate = new SimpleNodeFacade();
//
//            @Override
//            public Object readNode(Object node, Type type, boolean deepCopy) {
//                nodeFacadeReads.incrementAndGet();
//                return delegate.readNode(node, type, deepCopy);
//            }
//
//            @Override
//            public Object writeNode(Object node) {
//                return delegate.writeNode(node);
//            }
//        };
//        Sjf4j runtime = Sjf4j.builder()
//                .nodeFacade(trackingNodeFacade)
//                .build();
//        RuntimeMapperSource source = new RuntimeMapperSource();
//        source.name = "han";
//
//        NodeMapper<RuntimeMapperSource, RuntimeMapperTarget> mapper =
//                NodeMapper.builder(RuntimeMapperSource.class, RuntimeMapperTarget.class).build();
//        RuntimeMapperTarget target = mapper.map(source);
//
//        assertEquals("han", target.name);
//        assertEquals(0, nodeFacadeReads.get());
//    }

    @Test
    void testBuilderValueFormatAppliesAcrossJsonAndNodeMapping() {
        Instant instant = Instant.parse("2024-01-01T10:00:00Z");
        long epochMillis = instant.toEpochMilli();

        Sjf4j runtime = Sjf4j.builder()
                .jsonProvider(new SimpleJsonBinderProvider())
                .valueFormat(Instant.class, "epochMillis")
                .build();

        assertEquals(String.valueOf(epochMillis), runtime.toJsonString(instant));
        assertEquals(epochMillis, runtime.convertToRaw(instant));
        assertEquals(instant, runtime.fromJson(String.valueOf(epochMillis), Instant.class));
        assertEquals(instant, runtime.deepConvert(epochMillis, Instant.class));
    }

    @Test
    void testJsonBinderProviderReceivesBuilderValueFormatMapping() {
        Instant instant = Instant.parse("2024-01-01T10:00:00Z");
        long epochMillis = instant.toEpochMilli();

        Sjf4j runtime = Sjf4j.builder()
                .valueFormat(Instant.class, "epochMillis")
                .jsonProvider(new SimpleJsonBinderProvider())
                .build();

        assertEquals(String.valueOf(epochMillis), runtime.toJsonString(instant));
        assertEquals(instant, runtime.fromJson(String.valueOf(epochMillis), Instant.class));
    }

    @Test
    void testJsonBinderProviderCanUseBuilderValueFormatMapping() {
        Instant instant = Instant.parse("2024-01-01T10:00:00Z");
        long epochMillis = instant.toEpochMilli();

        Sjf4j runtime = Sjf4j.builder()
                .jsonProvider(new SimpleJsonBinderProvider())
                .valueFormat(Instant.class, "epochMillis")
                .build();

        assertEquals(String.valueOf(epochMillis), runtime.toJsonString(instant));
        assertEquals(instant, runtime.fromJson(String.valueOf(epochMillis), Instant.class));
    }

    @Test
    void testJsonBinderProviderReceivesBuilderIncludeNulls() {
        RuntimeNullableHolder holder = new RuntimeNullableHolder();
        holder.name = "han";

        Sjf4j runtime = Sjf4j.builder()
                .includeNulls(false)
                .jsonProvider(new SimpleJsonBinderProvider())
                .build();

        JsonObject json = runtime.fromJson(runtime.toJsonString(holder), JsonObject.class);
        assertEquals("han", json.getString("name"));
        assertFalse(json.containsKey("alias"));
    }

    @Test
    void testBuilderCopiesIncludeNullsSetting() {
        RuntimeNullableHolder holder = new RuntimeNullableHolder();
        holder.name = "han";

        Sjf4j base = Sjf4j.builder()
                .includeNulls(false)
                .jsonProvider(new SimpleJsonBinderProvider())
                .build();
        Sjf4j derived = Sjf4j.builder(base).build();

        JsonObject json = derived.fromJson(derived.toJsonString(holder), JsonObject.class);
        assertEquals("han", json.getString("name"));
        assertFalse(json.containsKey("alias"));
    }

    @Test
    void testBuilderValueFormatRejectsPrimitiveValueType() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> Sjf4j.builder().valueFormat(int.class, "number"));

        assertTrue(ex.getMessage().contains("primitive type 'int'"));
        assertTrue(ex.getMessage().contains("boxed type 'java.lang.Integer'"));
    }

    private static BindingException findBindingException(Throwable throwable) {
        while (throwable != null) {
            if (throwable instanceof BindingException) {
                return (BindingException) throwable;
            }
            throwable = throwable.getCause();
        }
        return null;
    }
    
}
