package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sjf4j.InternalAccess;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonArray;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.lang.reflect.InvocationTargetException;

import static org.junit.jupiter.api.Assertions.*;

class CompiledNativeObntReadTest {
    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON2,PORTABLE", "JACKSON3,NATIVE_FIRST",
            "JACKSON3,PORTABLE", "FASTJSON2,NATIVE_FIRST", "FASTJSON2,PORTABLE"})
    void readsOwnedContainersAndDynamicMembers(String backend, String implementation) throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of("fixture/Binder.java", """
                package fixture;
                import org.sjf4j.*;
                import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;
                import org.sjf4j.annotation.node.*;
                @CompiledBinder(backend=Backend.%s, implementation=Implementation.%s)
                public interface Binder {
                    @Read JsonObject object(String json);
                    @Read JsonArray array(String json);
                    @Read Envelope read(String json);
                    @Read Envelope bytes(byte[] json);
                    @Read Envelope reader(java.io.Reader json);
                    @Read Envelope stream(java.io.InputStream json);
                    class Envelope {
                        public JsonObject obj;
                        public JsonArray arr;
                        public Dynamic jojo;
                        public Empty empty;
                        public Closed closed;
                        public int after;
                    }
                    class Dynamic extends JsonObject {
                        @NodeProperty(aliases={"old"}) public int count;
                        public int getIgnored() { return 0; }
                    }
                    class Empty extends JsonObject {}
                    @NodeObject(readDynamic=false) class Closed extends JsonObject {
                        public int count;
                    }
                }
                """.formatted(backend, implementation)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Binder_Impl.java");
        if ("NATIVE_FIRST".equals(implementation)) {
            assertTrue(source.contains(".nativeParser()"), source);
            assertTrue(source.contains("EnvelopeNative"), source);
        } else {
            assertFalse(source.contains(".nativeParser()"), source);
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> type = loader.loadClass("fixture.Binder_Impl");
            Object binder = type.getConstructor().newInstance();
            String json = "{\"obj\":{\"a\":[1,null]},\"arr\":[{\"b\":true},null],"
                    + "\"jojo\":{\"x\":null,\"old\":7,\"ignored\":9,\"extra\":{\"z\":2},\"x\":3},"
                    + "\"empty\":{\"n\":[1,2]},\"closed\":{\"count\":4,\"drop\":true},\"after\":8}";
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            for (Object envelope : List.of(type.getMethod("read", String.class).invoke(binder, json),
                    type.getMethod("bytes", byte[].class).invoke(binder, (Object) bytes),
                    type.getMethod("reader", java.io.Reader.class).invoke(binder, new StringReader(json)),
                    type.getMethod("stream", java.io.InputStream.class).invoke(binder, new ByteArrayInputStream(bytes)))) {
                assertEquals(Map.of("a", Arrays.asList(1, null)), InternalAccess.dynamicMembers((JsonObject) field(envelope, "obj")));
                assertEquals(Arrays.asList(Map.of("b", true), null), InternalAccess.dynamicElements((JsonArray) field(envelope, "arr")));
                JsonObject jojo = (JsonObject) field(envelope, "jojo");
                assertEquals(7, field(jojo, "count"));
                assertEquals(Map.of("x", 3, "extra", Map.of("z", 2)), InternalAccess.dynamicMembers(jojo));
                assertEquals(Map.of("n", List.of(1, 2)), InternalAccess.dynamicMembers((JsonObject) field(envelope, "empty")));
                JsonObject closed = (JsonObject) field(envelope, "closed");
                assertEquals(4, field(closed, "count"));
                assertTrue(InternalAccess.dynamicMembers(closed) == null || InternalAccess.dynamicMembers(closed).isEmpty());
                assertEquals(8, field(envelope, "after"));
            }
            assertNull(type.getMethod("object", String.class).invoke(binder, "null"));
            assertNull(type.getMethod("array", String.class).invoke(binder, "null"));
            assertEquals(Map.of(), InternalAccess.dynamicMembers((JsonObject) type.getMethod("object", String.class).invoke(binder, "{}")));
            assertEquals(List.of(), InternalAccess.dynamicElements((JsonArray) type.getMethod("array", String.class).invoke(binder, "[]")));
            assertThrows(InvocationTargetException.class, () -> type.getMethod("object", String.class).invoke(binder, "[]"));
            assertThrows(InvocationTargetException.class, () -> type.getMethod("array", String.class).invoke(binder, "{}"));
        }
    }

    private static Object field(Object bean, String name) throws Exception {
        return bean.getClass().getField(name).get(bean);
    }
}
