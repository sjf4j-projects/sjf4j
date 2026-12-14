package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CompiledNativeValueCodecReadTest {
    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON2,PORTABLE", "JACKSON3,NATIVE_FIRST",
            "JACKSON3,PORTABLE", "FASTJSON2,NATIVE_FIRST", "FASTJSON2,PORTABLE"})
    void ordinaryCodecsKeepRawTypesAndCursorBoundaries(String backend, String implementation) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of("fixture/Binder.java", """
                package fixture;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.*;
                import org.sjf4j.value.ValueCodec;
                import java.util.*;
                @CompiledBinder(backend=Backend.%s, implementation=Implementation.%s)
                public interface Binder {
                    ValueCodec<Count,Long> COUNT = new ValueCodec.SimpleValueCodec<>(
                            Count.class, Long.class, v -> v.raw, Count::new);
                    ValueCodec<Streamed,String> STREAMED = new ValueCodec.StreamingValueCodec<>(
                            Streamed.class, String.class, v -> v.raw, Streamed::new,
                            parser -> new Streamed("stream:" + parser.readString()), null);
                    @Read Streamed streamed(String json);
                    @Read Text text(String json);
                    @Read Envelope read(String json);
                    @Read Envelope bytes(byte[] json);
                    @Read Envelope reader(java.io.Reader json);
                    @Read Envelope stream(java.io.InputStream json);
                    @NodeValue class Text {
                        public final String raw;
                        public Text(String raw) { this.raw = raw; }
                        @ValueToRaw public String encode() { return raw; }
                        @RawToValue public static Text decode(String raw) {
                            return new Text(Objects.requireNonNull(raw));
                        }
                    }
                    class Streamed {
                        public final String raw;
                        public Streamed(String raw) { this.raw = raw; }
                    }
                    class Count {
                        public final Long raw;
                        public Count(Long raw) { this.raw = Objects.requireNonNull(raw); }
                    }
                    @NodeValue class Flag {
                        public final Boolean raw;
                        public Flag(Boolean raw) { this.raw = raw; }
                        @ValueToRaw public Boolean encode() { return raw; }
                        @RawToValue public static Flag decode(Boolean raw) {
                            return new Flag(Objects.requireNonNull(raw));
                        }
                    }
                    @NodeValue class ObjectValue {
                        public final Map<String,Object> raw;
                        public ObjectValue(Map<String,Object> raw) { this.raw = raw; }
                        @ValueToRaw public Map<String,Object> encode() { return raw; }
                        @RawToValue public static ObjectValue decode(Map<String,Object> raw) {
                            return new ObjectValue(Objects.requireNonNull(raw));
                        }
                    }
                    @NodeValue class ArrayValue {
                        public final List<Object> raw;
                        public ArrayValue(List<Object> raw) { this.raw = raw; }
                        @ValueToRaw public List<Object> encode() { return raw; }
                        @RawToValue public static ArrayValue decode(List<Object> raw) {
                            return new ArrayValue(Objects.requireNonNull(raw));
                        }
                    }
                    class Envelope {
                        public Text text;
                        public Count count;
                        public Flag flag;
                        public ObjectValue obj;
                        public ArrayValue arr;
                        public List<Text> items;
                        public Optional<Count> optional;
                        public int after;
                    }
                }
                """.formatted(backend, implementation)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        if ("NATIVE_FIRST".equals(implementation)) {
            assertTrue(source.contains(".nativeParser()"), source);
            assertTrue(source.contains("EnvelopeNative"), source);
            assertTrue(source.contains(".streamParser == null"), source);
            assertTrue(source.contains(".rawToValue("), source);
        } else {
            assertFalse(source.contains(".nativeParser()"), source);
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            String json = "{\"text\":\"雪\",\"count\":1234567890123,\"flag\":true,"
                    + "\"obj\":{\"x\":[1,2]},\"arr\":[true,{\"a\":3}],"
                    + "\"items\":[null,\"end\"],\"optional\":42,\"after\":7}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            for (Object bean : List.of(type.getMethod("read", String.class).invoke(binder, json),
                    type.getMethod("bytes", byte[].class).invoke(binder, (Object) bytes),
                    type.getMethod("reader", java.io.Reader.class).invoke(binder, new StringReader(json)),
                    type.getMethod("stream", java.io.InputStream.class).invoke(binder, new ByteArrayInputStream(bytes)))) {
                assertEquals("雪", field(field(bean, "text"), "raw"));
                assertEquals(1234567890123L, field(field(bean, "count"), "raw"));
                assertEquals(true, field(field(bean, "flag"), "raw"));
                assertEquals(Map.of("x", List.of(1, 2)), field(field(bean, "obj"), "raw"));
                assertEquals(List.of(true, Map.of("a", 3)), field(field(bean, "arr"), "raw"));
                List<?> items = (List<?>) field(bean, "items");
                assertNull(items.get(0));
                assertEquals("end", field(items.get(1), "raw"));
                assertEquals(42L, field(((Optional<?>) field(bean, "optional")).orElseThrow(), "raw"));
                assertEquals(7, field(bean, "after"));
            }
            assertNull(type.getMethod("text", String.class).invoke(binder, "null"));
            assertEquals("stream:token", field(type.getMethod("streamed", String.class)
                    .invoke(binder, "\"token\""), "raw"));
            assertNull(type.getMethod("streamed", String.class).invoke(binder, "null"));
            Object empty = type.getMethod("read", String.class).invoke(binder,
                    "{\"text\":null,\"count\":null,\"flag\":null,\"obj\":null,\"arr\":null,\"after\":8}");
            for (String name : List.of("text", "count", "flag", "obj", "arr")) assertNull(field(empty, name));
            assertEquals(8, field(empty, "after"));
        }
    }

    private static Object field(Object bean, String name) throws Exception {
        return bean.getClass().getField(name).get(bean);
    }
}
