package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sjf4j.exception.BindingException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class CompiledJacksonNativeReadTest {

    @Test
    void jackson3PortableParentDoesNotRetainUnusedNativeChildMatcher() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.*;
                @CompiledBinder(backend=Backend.JACKSON3) public interface Binder {
                    @Read Parent read(byte[] json);
                    class Parent { public Child child; public Extra extra; }
                    class Child { public int id; }
                    @OneOf(discriminatorKey="kind", cases={@OneOfCase(type=ExtraImpl.class, when="extra")})
                    interface Extra {}
                    // A writable discriminator retains Runtime OneOf fallback.
                    class ExtraImpl implements Extra { public String kind; }
                }
                """,
                "fixture/NativeBinder.java", """
                package fixture;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                @CompiledBinder(backend=Backend.JACKSON3) public interface NativeBinder extends Binder {
                    @Read Child readChild(byte[] json);
                }
                """), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(source.contains("Jackson3NameMatcher CHILD_NAME_MATCHER"), source);
        assertFalse(source.contains("CHILD_NATIVE_NAME_MATCHER"), source);
        assertFalse(source.contains("_readChildNative("), source);
        assertFalse(source.contains("_readChildNativeChars("), source);
        String nativeSource = result.generatedSource("fixture/NativeBinder_Impl.java");
        assertTrue(nativeSource.contains("PropertyNameMatcher CHILD_NATIVE_NAME_MATCHER"), nativeSource);
        assertTrue(nativeSource.contains("_readChildNative("), nativeSource);
        assertFalse(nativeSource.contains("_readChildNativeChars("), nativeSource);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            Object parent = type.getMethod("read", byte[].class).invoke(binder,
                    "{\"child\":{\"id\":7},\"extra\":{\"kind\":\"extra\"}}".getBytes(StandardCharsets.UTF_8));
            Object child = parent.getClass().getField("child").get(parent);
            assertEquals(7, child.getClass().getField("id").get(child));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"JACKSON2", "JACKSON3"})
    void nativeOwnedInputsPreservePortableSemantics(String backend) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Binder.java", """
                package fixture;
                import java.util.*;
                import java.io.*;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.NodeProperty;
                @CompiledBinder(backend=Backend.%s) public interface Binder {
                    @Read Bean string(String json);
                    @Read Bean bytes(byte[] json);
                    @Read Bean stream(InputStream json);
                    @Read Bean reader(Reader json);
                    @Read Optional<Bean> optional(byte[] json);
                    @Read Map<String,Object> dynamic(byte[] json);
                    @Read Mixed mixed(byte[] json);
                    class Bean {
                        public int id;
                        @NodeProperty(aliases={"oldName"}) public String name;
                        public List<Optional<Child>> children;
                        public OptionalInt count = OptionalInt.empty();
                        public Boolean active;
                        public Integer boxed;
                        public Double score;
                        public long total;
                        public boolean enabled;
                    }
                    class Child { public long id; }
                    class Mixed { public Bean bean; public Map<String,Object> extra; }
                }
                """.formatted(backend)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        if ("JACKSON2".equals(backend)) {
            assertTrue(source.contains("Jackson2NameMatcher BEAN_NAME_MATCHER"), source);
            assertFalse(source.contains("_NATIVE_NAME_MATCHER"), source);
            assertTrue(source.contains("parser.nextFieldName("), source);
            assertTrue(source.contains(".serializedName(expectedNameIndex)"), source);
            assertFalse(source.contains("Jackson2NativeReadSupport.matchName(parser,"), source);
        } else {
            assertTrue(source.contains("Jackson3NameMatcher BEAN_NAME_MATCHER"), source);
            assertTrue(source.contains("PropertyNameMatcher BEAN_NATIVE_NAME_MATCHER"), source);
            assertFalse(source.contains("(Jackson3NameMatcher)"), source);
            assertTrue(source.contains("parser.nextNameMatch("), source);
            assertTrue(source.contains("if (nameIndex < 0)"), source);
            assertTrue(source.contains("parser.nextName("), source);
            assertTrue(source.contains("parser.currentNameMatch("), source);
            assertTrue(source.contains("nameIndex = expectedNameIndex++;"), source);
            assertTrue(source.contains("NativeChars("), source);
            assertFalse(source.contains("if (nameIndex >= 0)"), source);
        }
        assertTrue(source.contains("parser.getIntValue()"), source);
        assertEquals(7, source.split("\\.nativeParser\\(\\)", -1).length - 1, source);
        if ("JACKSON2".equals(backend)) assertFalse(source.contains("parser.nextNameMatch("), source);
        assertTrue(source.contains(("JACKSON2".equals(backend) ? "Jackson2" : "Jackson3")
                + "NativeReadSupport.readString(parser)"), source);
        assertFalse(source.contains("Jackson2NativeReadSupport.nextIntValue("), source);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            String ordered = "{\"id\":1,\"name\":\"x\",\"children\":[null,{\"id\":7}],\"count\":0,\"active\":true}";
            String reversed = "{\"active\":true,\"count\":0,\"children\":[null,{\"id\":7}],\"oldName\":\"x\",\"id\":1}";
            String extras = "{\"id\":0,\"name\":\"x\",\"children\":[null,{\"id\":7}],\"count\":0,\"active\":true,"
                    + "\"ignored\":{\"nested\":[1,null,{}]},\"id\":1}";
            for (String json : List.of(ordered, reversed, extras)) {
                byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
                for (Object bean : List.of(
                        type.getMethod("string", String.class).invoke(binder, json),
                        type.getMethod("bytes", byte[].class).invoke(binder, bytes),
                        type.getMethod("stream", InputStream.class).invoke(binder, new ByteArrayInputStream(bytes)),
                        type.getMethod("reader", Reader.class).invoke(binder, new StringReader(json)),
                        ((Optional<?>) type.getMethod("optional", byte[].class).invoke(binder, bytes)).orElseThrow())) {
                    Class<?> beanType = bean.getClass();
                    assertEquals(1, beanType.getField("id").get(bean));
                    assertEquals("x", beanType.getField("name").get(bean));
                    assertEquals(OptionalInt.of(0), beanType.getField("count").get(bean));
                    assertEquals(true, beanType.getField("active").get(bean));
                    List<?> children = (List<?>) beanType.getField("children").get(bean);
                    assertEquals(Optional.empty(), children.get(0));
                    Object child = ((Optional<?>) children.get(1)).orElseThrow();
                    assertEquals(7L, child.getClass().getField("id").get(child));
                }
            }
            for (String json : List.of("{}", "{\"ignored\":0}", "{\"ignored\":{\"a\":[1,null]}}",
                    "{\"id\":1,\"name\":\"x\",\"children\":[],\"count\":0,\"active\":true,"
                            + "\"boxed\":0,\"score\":1.5,\"total\":0,\"enabled\":false,\"ignored\":true,\"id\":2}")) {
                Object bean = type.getMethod("string", String.class).invoke(binder, json);
                Object fromBytes = type.getMethod("bytes", byte[].class)
                        .invoke(binder, json.getBytes(StandardCharsets.UTF_8));
                int expectedId = json.contains("\"id\":2") ? 2 : 0;
                assertEquals(expectedId, bean.getClass().getField("id").get(bean));
                assertEquals(expectedId, fromBytes.getClass().getField("id").get(fromBytes));
            }
            assertNull(type.getMethod("string", String.class).invoke(binder, "null"));
            assertEquals(Optional.empty(), type.getMethod("optional", byte[].class)
                    .invoke(binder, "null".getBytes(StandardCharsets.UTF_8)));
            Object empty = type.getMethod("string", String.class).invoke(binder, "{\"name\":null,\"count\":null}");
            assertNull(empty.getClass().getField("name").get(empty));
            assertEquals(OptionalInt.empty(), empty.getClass().getField("count").get(empty));
            Object scalars = type.getMethod("string", String.class).invoke(binder,
                    "{\"boxed\":0,\"score\":1.5,\"total\":0,\"enabled\":false}");
            assertEquals(0, scalars.getClass().getField("boxed").get(scalars));
            assertEquals(1.5, scalars.getClass().getField("score").get(scalars));
            assertEquals(0L, scalars.getClass().getField("total").get(scalars));
            assertEquals(false, scalars.getClass().getField("enabled").get(scalars));
            assertEquals(Map.of("id", 1), type.getMethod("dynamic", byte[].class)
                    .invoke(binder, "{\"id\":1}".getBytes(StandardCharsets.UTF_8)));
            Object mixed = type.getMethod("mixed", byte[].class).invoke(binder,
                    ("{\"bean\":" + ordered + ",\"extra\":{\"id\":2}}").getBytes(StandardCharsets.UTF_8));
            Object logicalBean = mixed.getClass().getField("bean").get(mixed);
            assertEquals(1, logicalBean.getClass().getField("id").get(logicalBean));
            assertEquals(Map.of("id", 2), mixed.getClass().getField("extra").get(mixed));
            for (String invalid : List.of("", "[]", "{\"name\":1}", "{\"id\":null}",
                    "{\"children\":[{}","{\"unknown\":", "{\"boxed\":true}", "{\"enabled\":null}", "{} {}")) {
                byte[] bytes = invalid.getBytes(StandardCharsets.UTF_8);
                String[] methods = {"string", "bytes", "stream", "reader"};
                Class<?>[] inputs = {String.class, byte[].class, InputStream.class, Reader.class};
                Object[] arguments = {invalid, bytes, new ByteArrayInputStream(bytes), new StringReader(invalid)};
                for (int i = 0; i < methods.length; i++) {
                    String method = methods[i];
                    Class<?> input = inputs[i];
                    Object argument = arguments[i];
                    InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                            () -> type.getMethod(method, input).invoke(binder, argument));
                    assertInstanceOf(BindingException.class, failure.getCause(), method + ": " + invalid);
                }
            }
        }
    }
}
