package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class InputNavigatorTargetTest {

    private static final String SOURCE = """
            package fixture;
            import java.util.*;
            import java.io.*;
            import org.sjf4j.annotation.*;
            import org.sjf4j.annotation.path.*;
            @CompiledNavigator(%s)
            public interface Paths {
                @GetByPath("$.users[0]") User user(@Input String json);
                @GetByPath("$.users[0]") User user(@Input byte[] json);
                @GetByPath("$.users[0]") User user(Reader json);
                @GetByPath("$.users[0]") User user(InputStream json);
                @GetByPath("$.users") List<User> users(@Input String json);
                @GetByPath("$.users") User[] array(@Input String json);
                @GetByPath("$.byName") Map<String, User> map(@Input String json);
                @GetByPath("$.users[0]") Optional<User> optional(@Input String json);
                @GetByPath("$.n") OptionalInt number(@Input String json);
                @GetByPath("$.uuid") UUID uuid(@Input String json);
                @GetByPath("$.users[0].child") User child(@Input String json);
                @GetByPath("$.users[0].name") String name(@Input String json);
                @GetByPath("$.created") Created created(@Input String json);
                @GetByPath("$.users[0]") Object raw(@Input String json);
                class User {
                    public String name;
                    public OptionalInt age;
                    public User child;
                }
                record Created(String name, List<Integer> ids) {}
            }
            """;

    @ParameterizedTest
    @ValueSource(strings = {"SIMPLE", "JACKSON2", "SNAKE"})
    void readsSelectedSubtreesWithSharedPortableHelpers(String backend) throws Exception {
        boolean yaml = backend.equals("SNAKE");
        String options = "backend=Backend." + backend + (yaml ? ",format=Format.YAML" : "");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Paths.java", SOURCE.formatted(options)), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String source = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(source.contains("StreamingParser"), source);
        assertTrue(source.contains(".skip()"), source);
        assertTrue(source.contains(".nextNameMatch("), source);
        assertFalse(source.contains(".nativeParser("), source);
        assertFalse(source.contains("JsonPath.parse("), source);

        // Flow YAML is also a valid input for the event-based YAML parser.
        String json = """
                {"skip":[{"ignored":true}],
                 "users":[{"name":"A","age":3,"child":{"name":"B","age":null}}],
                 "byName":{"a":{"name":"C","age":4}},
                 "uuid":"123e4567-e89b-12d3-a456-426614174000",
                 "created":{"name":"D","ids":[1,2]},
                 "n":0,"tail":true}
                """;
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Paths_Impl");
            Object nav = impl.getConstructor().newInstance();
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            for (Object user : List.of(
                    call(nav, "user", String.class, json),
                    call(nav, "user", byte[].class, bytes),
                    call(nav, "user", Reader.class, new StringReader(json)),
                    call(nav, "user", InputStream.class, new ByteArrayInputStream(bytes)))) {
                assertUser(user, "A", OptionalInt.of(3));
                assertUser(user.getClass().getField("child").get(user), "B", OptionalInt.empty());
            }
            assertUser(((List<?>) call(nav, "users", String.class, json)).get(0), "A", OptionalInt.of(3));
            assertUser(((Object[]) call(nav, "array", String.class, json))[0], "A", OptionalInt.of(3));
            assertUser(((Map<?, ?>) call(nav, "map", String.class, json)).get("a"), "C", OptionalInt.of(4));
            assertUser(((Optional<?>) call(nav, "optional", String.class, json)).orElseThrow(), "A", OptionalInt.of(3));
            assertUser(call(nav, "child", String.class, json), "B", OptionalInt.empty());
            assertEquals("A", call(nav, "name", String.class, json));
            assertEquals(OptionalInt.of(0), call(nav, "number", String.class, json));
            assertEquals(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"), call(nav, "uuid", String.class, json));
            Object created = call(nav, "created", String.class, json);
            assertEquals("D", created.getClass().getMethod("name").invoke(created));
            assertEquals(List.of(1, 2), created.getClass().getMethod("ids").invoke(created));
            assertEquals("A", ((Map<?, ?>) call(nav, "raw", String.class, json)).get("name"));

            assertNull(call(nav, "user", String.class, "{}"));
            assertNull(call(nav, "optional", String.class, "{}"));
            assertEquals(Optional.empty(), call(nav, "optional", String.class, "{\"users\":[null]}"));
            assertNull(call(nav, "number", String.class, "{}"));
            assertEquals(OptionalInt.empty(), call(nav, "number", String.class, "{\"n\":null}"));

            if (yaml) {
                String block = "users:\n  - name: Z\n    age: 5\ntail: true\n";
                assertUser(call(nav, "user", String.class, block), "Z", OptionalInt.of(5));
            }
        }
    }

    @Test
    void resolvesYamlAutoAndRejectsMismatchedFormat() throws Exception {
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of("fixture/Paths.java",
                SOURCE.formatted("format=Format.YAML")), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Paths_Impl.java").contains("SnakeBinder"));
        NavigatorTestCompiler.Result mismatch = NavigatorTestCompiler.compile(Map.of("fixture/Paths.java",
                SOURCE.formatted("format=Format.YAML,backend=Backend.JACKSON2")), CodegenProcessor.class);
        assertFalse(mismatch.success);
        assertTrue(mismatch.diagnostics().contains("Backend JACKSON2 does not support format YAML"), mismatch.diagnostics());
    }

    private static void assertUser(Object user, String name, OptionalInt age) throws Exception {
        assertEquals(name, user.getClass().getField("name").get(user));
        assertEquals(age, user.getClass().getField("age").get(user));
    }

    private static Object call(Object nav, String method, Class<?> inputType, Object input) throws Exception {
        return nav.getClass().getMethod(method, inputType).invoke(nav, input);
    }
}
