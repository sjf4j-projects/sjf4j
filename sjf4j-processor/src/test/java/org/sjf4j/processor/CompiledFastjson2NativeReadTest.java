package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.BindingException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CompiledFastjson2NativeReadTest {

    @Test
    void nativeOwnedInputsMatchPortable() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import java.util.*;
                import java.io.*;
                import java.math.*;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.NodeProperty;
                @CompiledBinder(backend=Backend.FASTJSON2) public interface Binder {
                    @Read Bean string(String json);
                    @Read Bean bytes(byte[] json);
                    @Read Bean stream(InputStream json);
                    @Read Bean reader(Reader json);
                    @Read Optional<Bean> optional(byte[] json);
                    @Read Mixed mixed(byte[] json);
                    @Read Hybrid hybrid(byte[] json);
                    @Read List<String> strings(String json);
                    class Bean {
                        public int id;
                        @NodeProperty(aliases={"oldName"}) public String name;
                        public List<Optional<Child>> children;
                        public Set<String> tags;
                        public OptionalInt count = OptionalInt.empty();
                        public Boolean active;
                        public Integer boxed;
                        public Byte tiny;
                        public Short small;
                        public Long total;
                        public Float ratio;
                        public Double score;
                        public BigInteger big;
                        public BigDecimal decimal;
                        public Number number;
                        public Choice choice;
                    }
                    enum Choice { FIRST, SECOND }
                    class Child { public long id; }
                    class Mixed {
                        public Bean bean;
                        public Map<String,Object> extra;
                        public Map<String,Bean> typed;
                        public List<Object> raw;
                        public String[] names;
                        public long[] ids;
                        public java.util.UUID uuid;
                        public java.time.LocalDate date;
                        public java.time.OffsetDateTime time;
                    }
                    class Hybrid { public Mixed mixed; public Character unsupported; }
                }
                """,
                "fixture/Portable.java", """
                package fixture;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                @CompiledBinder(backend=Backend.FASTJSON2, implementation=Implementation.PORTABLE)
                public interface Portable {
                    @Read Binder.Bean string(String json);
                    @Read Binder.Bean bytes(byte[] json);
                    @Read Binder.Mixed mixed(byte[] json);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(source.contains("import com.alibaba.fastjson2.JSONReader;"), source);
        assertTrue(source.contains("_readBeanNative(JSONReader parser)"), source);
        assertTrue(source.contains("_readBeanNative(parser.nativeParser())"), source);
        assertTrue(source.contains("nativeParser.nextIfName4Match"), source);
        assertTrue(source.contains("Fastjson2NameMatcher BEAN_NAME_MATCHER"), source);
        assertTrue(source.contains("BEAN_NAME_MATCHER.matchName(parser)"), source);
        assertFalse(source.contains("(Fastjson2NameMatcher)"), source);
        assertTrue(source.contains("_readBeanNativeFallback(JSONReader parser,"), source);
        assertTrue(source.contains("Fastjson2NativeReadSupport.requireArrayElement(parser)"), source);
        assertTrue(source.contains("parser.current() != '\"'"), source);
        assertTrue(source.contains("Fastjson2NativeReadSupport.readIfNull(parser)"), source);
        assertTrue(source.contains("parser.readInt32Value()"), source);
        assertTrue(source.contains("_readMixedNative(parser.nativeParser())"), source);
        assertTrue(source.contains("Fastjson2NativeReadSupport.readRawObject(parser)"), source);
        assertTrue(source.contains("Fastjson2NativeReadSupport.readRawArray(parser)"), source);
        assertTrue(source.contains("parser.readUUID()"), source);
        assertTrue(source.contains("parser.readLocalDate()"), source);
        assertTrue(source.contains("parser.readOffsetDateTime()"), source);
        assertTrue(source.contains("ValueCodec.UUID_CODEC"), source);
        assertTrue(source.contains(".multiples"), source);
        String portableSource = result.generatedSource("fixture/Portable_Impl.java");
        assertFalse(portableSource.contains(".nativeParser()"), portableSource);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            Class<?> portableType = loader.loadClass("fixture.Portable_Impl");
            Object portable = portableType.getConstructor().newInstance();
            String ordered = "{\"id\":1,\"name\":\"雪\",\"children\":[null,{\"id\":7}],\"tags\":[\"a\",\"a\"],\"count\":0,\"active\":true,"
                    + "\"boxed\":0,\"tiny\":2,\"small\":3,\"total\":4,\"ratio\":0.5,\"score\":1.5,"
                    + "\"big\":123456789012345678901,\"decimal\":1.234567890123456789,\"number\":1.25,\"choice\":\"SECOND\"}";
            String reverse = "{\"choice\":1,\"number\":1.25,\"decimal\":1.234567890123456789,\"big\":123456789012345678901,"
                    + "\"score\":1.5,\"ratio\":0.5,\"total\":4,\"small\":3,\"tiny\":2,\"boxed\":0,\"active\":true,"
                    + "\"count\":0,\"tags\":[\"a\",\"a\"],\"children\":[null,{\"id\":7}],\"oldName\":\"雪\",\"id\":1}";
            String extras = ordered.substring(0, ordered.length() - 1) + ",\"unknown\":{\"nested\":[1,null,{}]},\"id\":1}";
            String collision = ordered.substring(0, ordered.length() - 1)
                    + ",\"id\\u0000\":99,\"oldName\\u0000\":\"wrong\"}";
            for (String json : List.of(ordered, reverse, extras, collision)) {
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                Object expected = portableType.getMethod("string", String.class).invoke(portable, json);
                Object expectedBytes = portableType.getMethod("bytes", byte[].class).invoke(portable, bytes);
                for (Object bean : List.of(
                        type.getMethod("string", String.class).invoke(binder, json),
                        type.getMethod("bytes", byte[].class).invoke(binder, bytes),
                        type.getMethod("stream", InputStream.class).invoke(binder, new ByteArrayInputStream(bytes)),
                        type.getMethod("reader", Reader.class).invoke(binder, new StringReader(json)),
                        ((Optional<?>) type.getMethod("optional", byte[].class).invoke(binder, bytes)).orElseThrow())) {
                    assertBean(expected, bean);
                    assertBean(expectedBytes, bean);
                }
            }
            assertEquals(java.util.Arrays.asList("a", null, "雪"),
                    type.getMethod("strings", String.class).invoke(binder, "[\"a\",null,\"雪\"]"));
            assertEquals(List.of(), type.getMethod("strings", String.class).invoke(binder, "[]"));
            for (String invalid : List.of("[}", "[\"a\",}", "[\"a\"")) {
                InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                        () -> type.getMethod("strings", String.class).invoke(binder, invalid), invalid);
                assertInstanceOf(BindingException.class, failure.getCause(), invalid);
            }
            assertNull(type.getMethod("string", String.class).invoke(binder, "null"));
            assertEquals(Optional.empty(), type.getMethod("optional", byte[].class)
                    .invoke(binder, "null".getBytes(StandardCharsets.UTF_8)));
            Object empty = type.getMethod("string", String.class).invoke(binder,
                    "{\"name\":null,\"count\":null,\"boxed\":null,\"choice\":null,\"tags\":null}");
            assertNull(empty.getClass().getField("name").get(empty));
            assertNull(empty.getClass().getField("boxed").get(empty));
            assertNull(empty.getClass().getField("choice").get(empty));
            assertNull(empty.getClass().getField("tags").get(empty));
            assertEquals(OptionalInt.empty(), empty.getClass().getField("count").get(empty));
            Object mixed = type.getMethod("mixed", byte[].class).invoke(binder,
                    ("{\"bean\":" + ordered + ",\"extra\":{\"id\":2}}").getBytes(StandardCharsets.UTF_8));
            assertEquals(Map.of("id", 2), mixed.getClass().getField("extra").get(mixed));
            assertBean(portableType.getMethod("string", String.class).invoke(portable, ordered),
                    mixed.getClass().getField("bean").get(mixed));
            Object mixedCollision = type.getMethod("mixed", byte[].class).invoke(binder,
                    ("{\"bean\":" + collision + ",\"extra\":{}}").getBytes(StandardCharsets.UTF_8));
            assertBean(portableType.getMethod("string", String.class).invoke(portable, ordered),
                    mixedCollision.getClass().getField("bean").get(mixedCollision));
            String extended = "{\"names\":[\"a\",null],\"ids\":[1,2],\"typed\":{\"a\":{\"id\":3}},"
                    + "\"raw\":[1,{\"x\":true}],\"extra\":{\"k\":[null,2]},"
                    + "\"uuid\":\"123e4567-e89b-12d3-a456-426614174000\","
                    + "\"date\":\"2024-02-29\",\"time\":\"2024-02-29T12:00:00+08:00\"}";
            Object full = type.getMethod("mixed", byte[].class).invoke(binder, extended.getBytes(StandardCharsets.UTF_8));
            Object portableFull = portableType.getMethod("mixed", byte[].class)
                    .invoke(portable, extended.getBytes(StandardCharsets.UTF_8));
            for (String field : List.of("uuid", "date", "time", "extra", "raw")) {
                assertEquals(full.getClass().getField(field).get(portableFull),
                        full.getClass().getField(field).get(full), field);
            }
            assertArrayEquals(new String[]{"a", null}, (String[]) full.getClass().getField("names").get(full));
            assertArrayEquals(new long[]{1, 2}, (long[]) full.getClass().getField("ids").get(full));
            Object typed = ((Map<?, ?>) full.getClass().getField("typed").get(full)).get("a");
            assertEquals(3, typed.getClass().getField("id").get(typed));
            for (String invalid : List.of("{\"bean\":{\"tags\":[}", "{\"bean\":{\"tags\":[\"a\",}")) {
                InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                        () -> type.getMethod("hybrid", byte[].class)
                                .invoke(binder, ("{\"mixed\":" + invalid + "}").getBytes(StandardCharsets.UTF_8)), invalid);
                assertInstanceOf(BindingException.class, failure.getCause(), invalid);
            }
            for (String invalid : List.of("", "[]", "{\"children\":[{}", "{\"children\":[}",
                    "{\"unknown\":", "{\"count\":}", "{\"boxed\":}", "{\"tags\":[}", "{\"tags\":[\"a\"", "{} {}")) {
                for (String method : List.of("string", "bytes")) {
                    boolean utf8 = method.equals("bytes");
                    InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                            () -> type.getMethod(method, utf8 ? byte[].class : String.class)
                                    .invoke(binder, utf8 ? invalid.getBytes(StandardCharsets.UTF_8) : invalid),
                            method + ": " + invalid);
                    assertInstanceOf(BindingException.class, failure.getCause(), method + ": " + invalid);
                }
            }
        }
    }

    @Test
    void alternateCodecShapeSelectsStreamingFallbackBeforeNativeRead() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Alternative.java", """
                package fixture;
                import java.util.UUID;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.NodeValue;
                import org.sjf4j.value.ValueCodec;
                @CompiledBinder(backend=Backend.FASTJSON2)
                public interface Alternative {
                    @NodeValue(format="number")
                    ValueCodec<UUID, Long> NUMBER = new ValueCodec.SimpleValueCodec<>(
                            UUID.class, Long.class, UUID::getLeastSignificantBits,
                            raw -> new UUID(0, raw));
                    @Read Bean read(String json);
                    class Bean { public UUID id; }
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Alternative_Impl.java");
        assertTrue(source.contains(".multiples"), source);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Alternative_Impl");
            Object binder = type.getConstructor().newInstance();
            Object bean = type.getMethod("read", String.class).invoke(binder, "{\"id\":7}");
            assertEquals(new java.util.UUID(0, 7), bean.getClass().getField("id").get(bean));
        }
    }

    private static void assertBean(Object expected, Object actual) throws Exception {
        Class<?> beanType = actual.getClass();
        assertEquals(1, beanType.getField("id").get(actual));
        assertEquals("雪", beanType.getField("name").get(actual));
        assertEquals(OptionalInt.of(0), beanType.getField("count").get(actual));
        assertEquals(Set.of("a"), beanType.getField("tags").get(actual));
        assertEquals(new BigInteger("123456789012345678901"), beanType.getField("big").get(actual));
        assertEquals(new BigDecimal("1.234567890123456789"), beanType.getField("decimal").get(actual));
        for (String field : List.of("id", "name", "tags", "count", "active", "boxed", "tiny",
                "small", "total", "ratio", "score", "big", "decimal", "number", "choice")) {
            assertEquals(beanType.getField(field).get(expected), beanType.getField(field).get(actual), field);
        }
        List<?> children = (List<?>) beanType.getField("children").get(actual);
        assertEquals(Optional.empty(), children.get(0));
        Object child = ((Optional<?>) children.get(1)).orElseThrow();
        assertEquals(7L, child.getClass().getField("id").get(child));
    }
}
