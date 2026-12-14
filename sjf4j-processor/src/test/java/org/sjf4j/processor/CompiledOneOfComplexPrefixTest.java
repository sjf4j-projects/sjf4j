package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOneOfComplexPrefixTest {

    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON2,PORTABLE", "JACKSON3,NATIVE_FIRST", "JACKSON3,PORTABLE",
            "FASTJSON2,NATIVE_FIRST", "FASTJSON2,PORTABLE", "GSON,PORTABLE", "JSONP,PORTABLE",
            "SIMPLE,PORTABLE", "SNAKE,PORTABLE"})
    void readsComplexAndRecursiveSubtypesRegardlessOfDiscriminatorPosition(String backend, String implementation) throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Variant.java",
                "package fixture; import org.sjf4j.annotation.node.*; import java.util.*; "
                        + "@OneOf(discriminatorKey=\"kind\",cases={"
                        + "@OneOfCase(type=Variant.Branch.class,when=\"branch\"),"
                        + "@OneOfCase(type=Variant.Leaf.class,when=\"leaf\"),"
                        + "@OneOfCase(type=Variant.Ctor.class,when=\"ctor\")}) "
                        + "public interface Variant { "
                        + "class Bean { public int n; } "
                        + "class Leaf implements Variant { public int n; } "
                        + "enum Flag { ON, OFF } "
                        + "class Branch implements Variant { "
                        + "public List<Variant> children; public Map<String,Bean> beans; "
                        + "public int[] numbers; public Flag flag; public Object raw; "
                        + "@OneOf(cases={@OneOfCase(type=String.class),@OneOfCase(type=Bean.class)}) "
                        + "public Object shape; "
                        + "@OneOf(discriminatorKey=\"tag\",cases=@OneOfCase(type=Bean.class,when=\"bean\")) "
                        + "public Object keyed; } "
                        + "class Ctor implements Variant { public final List<Bean> values; public final Object shape; public int after; "
                        + "@NodeCreator public Ctor(@NodeProperty(\"values\") List<Bean> values, "
                        + "@NodeProperty(\"shape\") @OneOf(cases=@OneOfCase(type=Bean.class)) Object shape) "
                        + "{ this.values=values; this.shape=shape; } } }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                        + "@CompiledBinder(backend=Backend." + backend + ",implementation=Implementation." + implementation
                        + ("SNAKE".equals(backend) ? ",format=Format.YAML" : "") + ") public interface Binder { "
                        + "@Read Variant read(String json); @Read Variant readBytes(byte[] json); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        if ("NATIVE_FIRST".equals(implementation)) {
            assertTrue(generated.contains("BranchContentNative"), generated);
            assertTrue(generated.contains(".nativeParser()"), generated);
            if ("JACKSON2".equals(backend)) assertTrue(generated.contains(".serializedName(0)"), generated);
        } else {
            assertFalse(generated.contains("BranchContentNative"), generated);
        }
        assertTrue(generated.contains("BranchContent"), generated);
        assertTrue(generated.contains("CtorContent"), generated);
        assertTrue(generated.contains("NodeMapper.convert"), generated);
        assertTrue(generated.contains("OneOfIO.convertRawOneOf"), generated);
        assertFalse(generated.contains("OneOfIO.readOneOf"), generated);
        assertFalse(generated.contains("OneOfInfo "), generated);
        if ("PORTABLE".equals(implementation)) {
            assertTrue(generated.contains("prefixNames[prefixSize] = parser.currentName();"), generated);
            assertTrue(generated.contains("parser.nextNameMatch(nameMatcher, 0)"), generated);
        }

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = Class.forName("fixture.Binder_Impl", true, loader);
            Object binder = impl.getConstructor().newInstance();
            Method read = impl.getMethod("read", String.class);
            Method readBytes = impl.getMethod("readBytes", byte[].class);
            String fields = "\"children\":[{\"kind\":\"leaf\",\"n\":1}],"
                    + "\"beans\":{\"a\":{\"n\":2}},\"numbers\":[3,4],\"flag\":\"ON\","
                    + "\"raw\":{\"x\":5},\"shape\":{\"n\":6},\"keyed\":{\"tag\":\"bean\",\"n\":7}";
            for (String json : new String[]{"{\"kind\":\"branch\"," + fields + "}",
                    "{" + fields + ",\"kind\":\"branch\"}",
                    "{\"" + "\\u006b" + "ind\":\"branch\"," + fields + "}",
                    "{\"children\":[{\"n\":1,\"kind\":\"leaf\"}],\"kind\":\"branch\","
                            + fields.substring(fields.indexOf("\"beans\"")) + "}"}) {
                for (Object root : new Object[]{read.invoke(binder, json),
                        readBytes.invoke(binder, (Object) json.getBytes(java.nio.charset.StandardCharsets.UTF_8))}) {
                    assertEquals(1, number(((List<?>) field(root, "children")).get(0)));
                    assertEquals(2, number(((Map<?, ?>) field(root, "beans")).get("a")));
                    assertArrayEquals(new int[]{3,4}, (int[]) field(root, "numbers"));
                    assertEquals("ON", field(root, "flag").toString());
                    assertEquals(5, ((Map<?, ?>) field(root, "raw")).get("x"));
                    assertEquals(6, number(field(root, "shape")));
                    assertEquals(7, number(field(root, "keyed")));
                }
            }
            for (String invalid : List.of("{\"kind\":\"leaf\",\"n\":1,\"kind\":\"leaf\"}",
                    "{\"n\":1,\"kind\":\"leaf\",\"kind\":\"leaf\"}",
                    "{\"kind\":\"unknown\"}", "{}")) {
                assertThrows(InvocationTargetException.class, () -> read.invoke(binder, invalid), invalid);
                assertThrows(InvocationTargetException.class, () -> readBytes.invoke(binder,
                        (Object) invalid.getBytes(java.nio.charset.StandardCharsets.UTF_8)), invalid);
            }
            for (String json : new String[]{"{\"kind\":\"ctor\",\"values\":[{\"n\":8}],\"shape\":{\"n\":9},\"after\":10}",
                    "{\"values\":[{\"n\":8}],\"shape\":{\"n\":9},\"after\":10,\"kind\":\"ctor\"}"}) {
                Object root = read.invoke(binder, json);
                assertEquals(8, number(((List<?>) field(root, "values")).get(0)));
                assertEquals(9, number(field(root, "shape")));
                assertEquals(10, field(root, "after"));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"JACKSON2", "JACKSON3", "FASTJSON2"})
    void alternateCodecShapeInOneOfSubtypeSelectsWrapperBeforeNativeRead(String backend) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Alternative.java", """
                package fixture;
                import java.util.UUID;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.*;
                import org.sjf4j.value.ValueCodec;
                @CompiledBinder(backend=Backend.%s)
                public interface Alternative {
                    @NodeValue(format="number")
                    ValueCodec<UUID, Long> NUMBER = new ValueCodec.SimpleValueCodec<>(
                            UUID.class, Long.class, UUID::getLeastSignificantBits,
                            raw -> new UUID(0, raw));
                    @Read Variant read(String json);
                    @Read Variant bytes(byte[] json);
                    @OneOf(discriminatorKey="kind", cases={
                        @OneOfCase(type=Bean.class, when="bean"),
                        @OneOfCase(type=Empty.class, when="empty")
                    }, onNoMatch=OneOf.OnNoMatch.RETURN_NULL)
                    interface Variant {}
                    class Bean implements Variant { public UUID id; }
                    class Empty implements Variant {}
                }
                """.formatted(backend)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Alternative_Impl.java");
        assertTrue(source.contains(".multiples"), source);
        assertTrue(source.contains("BeanContentNative"), source);
        assertTrue(source.contains(".nativeParser()"), source);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Alternative_Impl");
            Object binder = type.getConstructor().newInstance();
            Method read = type.getMethod("read", String.class);
            Method bytes = type.getMethod("bytes", byte[].class);
            for (String json : List.of("{\"kind\":\"bean\",\"id\":7}", "{\"id\":7,\"kind\":\"bean\"}")) {
                for (Object value : List.of(read.invoke(binder, json),
                        bytes.invoke(binder, (Object) json.getBytes(java.nio.charset.StandardCharsets.UTF_8)))) {
                    assertEquals(new java.util.UUID(0, 7), field(value, "id"), backend);
                }
            }
            for (String json : List.of("null", "[1,2]", "{\"kind\":\"missing\",\"id\":7}", "{}")) {
                assertNull(read.invoke(binder, json), backend);
                assertNull(bytes.invoke(binder, (Object) json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), backend);
            }
            assertEquals("Empty", read.invoke(binder, "{\"kind\":\"empty\"}").getClass().getSimpleName());
        }
    }


    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON2,PORTABLE", "JACKSON3,NATIVE_FIRST",
            "JACKSON3,PORTABLE", "FASTJSON2,NATIVE_FIRST", "FASTJSON2,PORTABLE",
            "GSON,PORTABLE", "JSONP,PORTABLE", "SIMPLE,PORTABLE", "SNAKE,PORTABLE"})
    void streamingCodecUsesRawPrefixAndStreamingSuffix(String backend, String implementation) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of("fixture/CodecOrder.java", """
                package fixture;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.*;
                import org.sjf4j.value.ValueCodec;
                @CompiledBinder(backend=Backend.%s, implementation=Implementation.%s%s)
                public interface CodecOrder {
                    ValueCodec<Token,String> TOKEN = new ValueCodec.StreamingValueCodec<>(
                            Token.class, String.class, t -> t.raw,
                            raw -> new Token(raw, false),
                            parser -> new Token(parser.readString(), true), null);
                    @Read Variant read(String json);
                    @Read Variant bytes(byte[] json);
                    @OneOf(discriminatorKey="kind", cases={
                            @OneOfCase(type=Bean.class, when="bean"),
                            @OneOfCase(type=Ctor.class, when="ctor")})
                    interface Variant {}
                    class Token {
                        public final String raw;
                        public final boolean streamed;
                        public Token(String raw, boolean streamed) { this.raw=raw; this.streamed=streamed; }
                    }
                    class Bean implements Variant { public Token token; public int after; }
                    class Ctor implements Variant {
                        public final Token token;
                        public int after;
                        @NodeCreator public Ctor(@NodeProperty("token") Token token) { this.token=token; }
                    }
                }
                """.formatted(backend, implementation, "SNAKE".equals(backend) ? ",format=Format.YAML" : "")),
                CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/CodecOrder_Impl.java");
        assertTrue(source.contains(".rawToValue("), source);
        assertTrue(source.contains(".streamParser"), source);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.CodecOrder_Impl");
            Object binder = type.getConstructor().newInstance();
            Method read = type.getMethod("read", String.class);
            Method bytes = type.getMethod("bytes", byte[].class);
            for (String kind : List.of("bean", "ctor")) {
                for (boolean prefix : new boolean[]{false, true}) {
                    String discriminator = "\"kind\":\"" + kind + "\"";
                    String token = "\"token\":\"ok\"";
                    String json = "{" + (prefix ? token + "," + discriminator : discriminator + "," + token)
                            + ",\"after\":9}";
                    for (Object bean : List.of(read.invoke(binder, json),
                            bytes.invoke(binder, (Object) json.getBytes(java.nio.charset.StandardCharsets.UTF_8)))) {
                        Object value = field(bean, "token");
                        assertEquals("ok", field(value, "raw"));
                        // The flag exposes the existing raw/stream execution boundary.
                        assertEquals(!prefix, field(value, "streamed"));
                        assertEquals(9, field(bean, "after"));
                    }
                    String nullToken = "\"token\":null";
                    String nullJson = "{" + (prefix ? nullToken + "," + discriminator : discriminator + "," + nullToken) + "}";
                    assertNull(field(read.invoke(binder, nullJson), "token"));
                }
            }
        }
    }

    private static Object field(Object owner, String name) throws Exception {
        return owner.getClass().getField(name).get(owner);
    }

    private static int number(Object owner) throws Exception {
        return owner.getClass().getField("n").getInt(owner);
    }
}
