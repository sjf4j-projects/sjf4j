package org.sjf4j.testbench.processor.path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.annotation.path.GetByPath;
import org.sjf4j.exception.NodeException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalInt;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

public class StreamingFindByPathTest {

    private static final String JSON = """
            {"ignore":{"users":[{"name":"wrong"}]},
             "users":[{"name":"A","age":1},{"name":"B","age":null},{"name":"C","age":3}],
             "byName":{"a":{"name":"A"},"b":{"name":"B"}},
             "tail":[1,{"ignored":true}]}
            """;

    private static final String YAML = """
            ignore:
              users: [{name: wrong}]
            users:
              - {name: A, age: 1}
              - {name: B, age: null}
              - {name: C, age: 3}
            byName:
              a: {name: A}
              b: {name: B}
            tail: [1, {ignored: true}]
            """;

    static Stream<Class<? extends Paths>> backends() {
        return Stream.of(Jackson2Paths.class, Jackson3Paths.class, GsonPaths.class,
                Fastjson2Paths.class, JsonpPaths.class, SimplePaths.class, SnakePaths.class,
                AutoPaths.class, AutoYamlPaths.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void collectsTypedMatchesFromAllInputs(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        String input = type == SnakePaths.class || type == AutoYamlPaths.class ? YAML : JSON;
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        List<String> names = List.of("A", "B", "C");
        assertEquals(names, paths.names(input));
        assertEquals(names, paths.names(bytes));
        assertEquals(names, paths.names(new StringReader(input)));
        assertEquals(names, paths.names(new ByteArrayInputStream(bytes)));
        assertEquals(List.of(new User("A", OptionalInt.of(1)), new User("B", OptionalInt.empty()),
                new User("C", OptionalInt.of(3))), paths.users(input));
        assertEquals(List.of(OptionalInt.of(1), OptionalInt.empty(), OptionalInt.of(3)), paths.ages(input));
        assertEquals(List.of("A", "B"), paths.objectNames(input));
        assertEquals(List.of("B"), paths.single(input));
        assertEquals("A", paths.first(input));
        assertEquals(names, paths.nodeNames(new Envelope(paths.users(input))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void composesSelectorsAndPreservesNullMatches(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        assertEquals(List.of("A", "C"), paths.slice(JSON));
        assertEquals(List.of("A", "B", "C"), paths.fullSlice(JSON));
        assertEquals(List.of(), paths.beyondSlice(JSON));
        assertEquals(List.of(List.of(1, 2), List.of(3)), paths.lists("[[1,2],[3]]"));
        assertEquals(List.of("B", "C"), paths.openSlice(JSON));
        assertEquals(List.of("A"), paths.prefixSlice(JSON));
        assertEquals(List.of(), paths.emptySlice(JSON));
        assertEquals(List.of("A"), paths.largeStep(JSON));
        assertEquals(List.of(1, 2, 3, 4), paths.nested("[[1,2],{\"a\":3,\"b\":4},null,5]"));
        assertEquals(List.of(2, 4), paths.nestedSlice("[[1,2,3],[0,4],null,5]"));
        assertEquals(Arrays.asList("A", null, "C"),
                paths.names("{\"users\":[{\"name\":\"A\"},{\"name\":null},{},{\"name\":\"C\"},null,0]}"));
        for (String input : List.of("null", "{}", "{\"users\":null}", "{\"users\":[]}", "{\"users\":5}")) {
            assertEquals(List.of(), paths.names(input), input);
        }
        assertEquals(List.of(), paths.slice("{\"users\":{\"name\":\"A\"}}"));
    }

    @Test
    void handlesDuplicateNamesAndConsumesTheWholeDocument() {
        Paths paths = CompiledInstances.create(Jackson2Paths.class);
        assertEquals(List.of("B"), paths.names("{\"users\":[{\"name\":\"A\"}],\"users\":[{\"name\":\"B\"}]}"));
        assertEquals(List.of(), paths.names("{\"users\":[{\"name\":\"A\"}],\"users\":[]}"));
        assertEquals(List.of("A", "B"), paths.objectNames("{\"byName\":{\"x\":{\"name\":\"A\"},\"x\":{\"name\":\"B\"}}}"));
        assertThrows(NodeException.class, () -> paths.names("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,]}"));
        assertThrows(NodeException.class, () -> paths.names("{\"users\":[]} {}"));
    }

    record User(String name, OptionalInt age) {}
    record Envelope(List<User> users) {}

    interface Paths {
        @FindByPath("$.users[*].name") List<String> names(@Input String input);
        @FindByPath("$.users[*].name") List<String> names(@Input byte[] input);
        @FindByPath("$.users[*].name") List<String> names(Reader input);
        @FindByPath("$.users[*].name") List<String> names(InputStream input);
        @FindByPath("$.users[*]") List<User> users(@Input String input);
        @FindByPath("$.users[*].age") List<OptionalInt> ages(@Input String input);
        @FindByPath("$.byName.*.name") List<String> objectNames(@Input String input);
        @FindByPath("$.users[1].name") List<String> single(@Input String input);
        @FindByPath("$.users[0:3:2].name") List<String> slice(@Input String input);
        @FindByPath("$.users[:].name") List<String> fullSlice(@Input String input);
        @FindByPath("$.users[9:].name") List<String> beyondSlice(@Input String input);
        @FindByPath("$[*]") List<List<Integer>> lists(@Input String input);
        @FindByPath("$.users[1:].name") List<String> openSlice(@Input String input);
        @FindByPath("$.users[:1].name") List<String> prefixSlice(@Input String input);
        @FindByPath("$.users[2:1].name") List<String> emptySlice(@Input String input);
        @FindByPath("$.users[::2147483648].name") List<String> largeStep(@Input String input);
        @FindByPath("$[*][*]") List<Integer> nested(@Input String input);
        @FindByPath("$[*][1:2]") List<Integer> nestedSlice(@Input String input);
        @GetByPath("$.users[0].name") String first(@Input String input);
        @FindByPath("$.users[*].name") List<String> nodeNames(Envelope root);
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
