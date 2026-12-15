package org.sjf4j.testbench.processor.path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.GetByPath;
import org.sjf4j.exception.NodeException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class StreamingGetByPathTest {

    private static final UUID ID = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    private static final User ALICE = new User("Alice", ID, OptionalInt.empty());
    private static final User BOB = new User("Bob", ID, OptionalInt.of(0));

    private static final String JSON = """
            {
              "ignored": {"users": [{"name": "wrong"}]},
              "users": [
                {"name": "Alice", "id": "123e4567-e89b-12d3-a456-426614174000", "age": null},
                {"name": "Bob", "id": "123e4567-e89b-12d3-a456-426614174000", "age": 0}
              ],
              "byName": {"bob": {"name": "Bob", "id": "123e4567-e89b-12d3-a456-426614174000", "age": 0}},
              "tail": [1, {"name": "ignored"}]
            }
            """;

    private static final String YAML = """
            ignored:
              users:
                - name: wrong
            users:
              - name: Alice
                id: "123e4567-e89b-12d3-a456-426614174000"
                age: null
              - name: Bob
                id: "123e4567-e89b-12d3-a456-426614174000"
                age: 0
            byName:
              bob:
                name: Bob
                id: "123e4567-e89b-12d3-a456-426614174000"
                age: 0
            tail: [1, {name: ignored}]
            """;

    static Stream<Class<? extends Paths>> backends() {
        return Stream.of(Jackson2Paths.class, Jackson3Paths.class, GsonPaths.class,
                Fastjson2Paths.class, JsonpPaths.class, SimplePaths.class, SnakePaths.class,
                AutoPaths.class, AutoYamlPaths.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void readsSelectedValuesFromAllInputForms(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        String input = type == SnakePaths.class || type == AutoYamlPaths.class ? YAML : JSON;
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);

        assertEquals(BOB, paths.user(input));
        assertEquals(BOB, paths.user(bytes));
        assertEquals(BOB, paths.user(new StringReader(input)));
        assertEquals(BOB, paths.user(new ByteArrayInputStream(bytes)));
        assertEquals("Bob", paths.name(input));
        assertEquals(0, paths.age(input));
        assertEquals(ID, paths.id(input));

        assertEquals(List.of(ALICE, BOB), paths.users(input));
        assertArrayEquals(new User[]{ALICE, BOB}, paths.array(input));
        assertEquals(Map.of("bob", BOB), paths.byName(input));
        assertEquals(Optional.of(BOB), paths.optional(input));
        assertEquals(OptionalInt.of(0), paths.optionalAge(input));
        assertEquals("Bob", ((Map<?, ?>) paths.raw(input)).get("name"));

        // The same generated interface also retains ordinary node navigation.
        assertEquals("Bob", paths.name(new Envelope(List.of(ALICE, BOB))));
        assertEquals((byte) 1, paths.first(new byte[]{1, 2}));
        assertEquals(7, paths.matrix("[[],[7,8],[]]"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void handlesAbsentAndNullTargets(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        for (String input : List.of("null", "{}", "{\"users\":null}",
                "{\"users\":[]}", "{\"users\":[{}]}", "{\"users\":{}}")) {
            assertNull(paths.user(input), input);
            assertNull(paths.optional(input), input);
            assertNull(paths.name(input), input);
            assertThrows(NodeException.class, () -> paths.age(input), input);
        }
        String nullUser = "{\"users\":[{},null]}";
        assertNull(paths.user(nullUser));
        assertEquals(Optional.empty(), paths.optional(nullUser));
        String nullAge = "{\"users\":[{},{\"age\":null}]}";
        assertEquals(OptionalInt.empty(), paths.optionalAge(nullAge));
        assertNull(paths.optionalAge("{\"users\":[{},{}]}"));
        assertThrows(NodeException.class, () -> paths.age(nullAge));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void leavesCallerOwnedInputsOpen(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        boolean[] closed = new boolean[2];
        try (StringReader reader = new StringReader(JSON) {
            @Override public void close() {
                closed[0] = true;
                super.close();
            }
        }; ByteArrayInputStream stream = new ByteArrayInputStream(JSON.getBytes(StandardCharsets.UTF_8)) {
            @Override public void close() {
                closed[1] = true;
            }
        }) {
            assertEquals(BOB, paths.user(reader));
            assertEquals(BOB, paths.user(stream));
            assertFalse(closed[0]);
            assertFalse(closed[1]);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    record User(String name, UUID id, OptionalInt age) {}

    record Envelope(List<User> users) {}

    interface Paths {
        @GetByPath("$.users[1]") User user(@Input String input);
        @GetByPath("$.users[1]") User user(@Input byte[] input);
        @GetByPath("$.users[1]") User user(Reader input);
        @GetByPath("$.users[1]") User user(InputStream input);
        @GetByPath("$.users[1].name") String name(@Input String input);
        @GetByPath("$.users[1].name") String name(Envelope root);
        @GetByPath("$.users[1].age") int age(@Input String input);
        @GetByPath("$.users[1].id") UUID id(@Input String input);
        @GetByPath("$.users") List<User> users(@Input String input);
        @GetByPath("$.users") User[] array(@Input String input);
        @GetByPath("$.byName") Map<String, User> byName(@Input String input);
        @GetByPath("$.users[1]") Optional<User> optional(@Input String input);
        @GetByPath("$.users[1].age") OptionalInt optionalAge(@Input String input);
        @GetByPath("$.users[1]") Object raw(@Input String input);
        @GetByPath("$[1][0]") int matrix(@Input String input);
        @GetByPath("$[0]") byte first(byte[] root);
    }

    @CompiledNavigator(backend = Backend.JACKSON2)
    interface Jackson2Paths extends Paths {}

    @CompiledNavigator(backend = Backend.JACKSON3)
    interface Jackson3Paths extends Paths {}

    @CompiledNavigator(backend = Backend.GSON)
    interface GsonPaths extends Paths {}

    @CompiledNavigator(backend = Backend.FASTJSON2)
    interface Fastjson2Paths extends Paths {}

    @CompiledNavigator(backend = Backend.JSONP)
    interface JsonpPaths extends Paths {}

    @CompiledNavigator(backend = Backend.SIMPLE)
    interface SimplePaths extends Paths {}

    @CompiledNavigator(format = Format.YAML, backend = Backend.SNAKE)
    interface SnakePaths extends Paths {}

    @CompiledNavigator
    interface AutoPaths extends Paths {}

    @CompiledNavigator(format = Format.YAML)
    interface AutoYamlPaths extends Paths {}
}
