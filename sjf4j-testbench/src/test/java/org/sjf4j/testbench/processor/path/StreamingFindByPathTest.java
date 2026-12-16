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
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.path.JsonPath;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void agreesWithRuntimeOnUniqueMemberDocuments(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        SimpleJsonBinder binder = new SimpleJsonBinder();
        Random random = new Random(7231);
        JsonPath names = JsonPath.parse("$.users[*].name");
        JsonPath slice = JsonPath.parse("$.users[0:3:2].name");
        JsonPath open = JsonPath.parse("$.users[1:].name");
        JsonPath single = JsonPath.parse("$.users[1].name");
        JsonPath objectNames = JsonPath.parse("$.byName.*.name");
        JsonPath first = JsonPath.parse("$.users[0].name");
        for (int sample = 0; sample < 40; sample++) {
            List<Object> users = new ArrayList<>();
            Map<String, Object> byName = new LinkedHashMap<>();
            int size = random.nextInt(10);
            for (int i = 0; i < size; i++) {
                Map<String, Object> user = new LinkedHashMap<>();
                switch (random.nextInt(4)) {
                    case 0: user.put("name", null); break;
                    case 1: user.put("name", "user-" + i + "-汉字"); break;
                    case 2: user.put("ignored", List.of(i, Map.of("name", "wrong"))); break;
                    default: user.put("name", "quote\"slash\\line\n" + i);
                }
                users.add(user);
                byName.put("user-" + i, user);
            }
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("ignored", Map.of("users", List.of(Map.of("name", "wrong"))));
            root.put("users", users);
            root.put("byName", byName);
            root.put("tail", List.of(1, Map.of("ignored", true)));
            String json = binder.writeNodeAsString(root);
            // The YAML event parser supports the JSON flow subset too.
            assertEquals(names.find(root, String.class), paths.names(json), json);
            assertEquals(slice.find(root, String.class), paths.slice(json), json);
            assertEquals(open.find(root, String.class), paths.openSlice(json), json);
            assertEquals(single.find(root, String.class), paths.single(json), json);
            assertEquals(objectNames.find(root, String.class), paths.objectNames(json), json);
            assertEquals(first.get(root, String.class), paths.first(json), json);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void rejectsIncompleteSkippedSubtreesAndTrailingDocuments(Class<? extends Paths> type) {
        // Complete scanning is the opt-in document-consuming contract.
        Paths paths = CompiledInstances.create(completeScanType(type));
        for (String input : List.of(
                "{\"ignored\":[1,",
                "{\"users\":[{\"name\":\"A\"}],\"tail\":[1,",
                "{\"users\":[{\"name\":\"A\"}],\"tail\":{\"a\":",
                "{\"users\":[{\"name\":\"A\"}]} {}")) {
            assertThrows(NodeException.class, () -> paths.names(input), input);
            assertThrows(NodeException.class, () -> paths.first(input), input);
        }
    }

    @Test
    void handlesDuplicateNamesAndConsumesTheWholeDocument() {
        Paths paths = CompiledInstances.create(Jackson2CompleteScanPaths.class);
        assertEquals(List.of("A"), paths.names("{\"users\":[{\"name\":\"A\"}],\"users\":[{\"name\":\"B\"}]}"));
        assertEquals(List.of("A"), paths.names("{\"users\":[{\"name\":\"A\"}],\"users\":[]}"));
        assertEquals(List.of("A", "B"), paths.objectNames("{\"byName\":{\"x\":{\"name\":\"A\"},\"x\":{\"name\":\"B\"}}}"));
        assertThrows(NodeException.class, () -> paths.names("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,]}"));
        assertThrows(NodeException.class, () -> paths.names("{\"users\":[]} {}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void firstMatchAndNestedContinuation(Class<? extends Paths> type) {
        for (Class<? extends Paths> policy : List.of(type, completeScanType(type))) {
            Paths paths = CompiledInstances.create(policy);
            assertEquals("A", paths.first("{\"users\":[{\"name\":\"A\"}],\"users\":[{\"name\":\"B\"}]}"));
            assertEquals(List.of("A"), paths.names("{\"users\":[{\"name\":\"A\"}],\"users\":[{\"name\":\"B\"}]}"));
            assertEquals(List.of("A", "C"), paths.names("{\"users\":[{\"name\":\"A\",\"name\":\"B\"},{\"name\":\"C\"}]}"));
            assertEquals(Arrays.asList(null, "C"), paths.names("{\"users\":[{\"name\":null,\"name\":\"B\"},{\"name\":\"C\"}]}"));
            assertEquals(List.of(), paths.names("{\"users\":[],\"users\":[{\"name\":\"B\"}]}"));
            assertEquals(List.of(2, 4), paths.nestedSlice("[[1,2,3],[0,4,5]]"));
            assertEquals(List.of("A"), paths.prefixSlice("{\"users\":[{\"name\":\"A\"},{\"name\":\"B\"}],\"tail\":0}"));
        }
    }

    @Test
    void earlyExitDoesNotValidateUnconsumedSuffix() {
        Paths paths = CompiledInstances.create(Jackson2Paths.class);
        assertEquals("A", paths.first("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,"));
        assertEquals(List.of("A"), paths.names("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,"));
        assertEquals(List.of("A"), paths.prefixSlice("{\"users\":[{\"name\":\"A\"},"));
        assertThrows(NodeException.class, () -> paths.first("{\"ignored\":[1,"));
        assertEquals("A", paths.dynamicName("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,", 0, "name"));
        assertEquals(List.of(7), paths.rootRaw("7 {}"));
        Paths complete = CompiledInstances.create(Jackson2CompleteScanPaths.class);
        assertThrows(NodeException.class, () -> complete.dynamicName("{\"users\":[{\"name\":\"A\"}],\"tail\":[1,", 0, "name"));
        assertThrows(NodeException.class, () -> complete.rootRaw("7 {}"));
    }

    private static Class<? extends Paths> completeScanType(Class<? extends Paths> type) {
        if (type == Jackson2Paths.class) return Jackson2CompleteScanPaths.class;
        if (type == Jackson3Paths.class) return Jackson3CompleteScanPaths.class;
        if (type == GsonPaths.class) return GsonCompleteScanPaths.class;
        if (type == Fastjson2Paths.class) return Fastjson2CompleteScanPaths.class;
        if (type == JsonpPaths.class) return JsonpCompleteScanPaths.class;
        if (type == SimplePaths.class) return SimpleCompleteScanPaths.class;
        if (type == SnakePaths.class) return SnakeCompleteScanPaths.class;
        if (type == AutoPaths.class) return AutoCompleteScanPaths.class;
        if (type == AutoYamlPaths.class) return AutoYamlCompleteScanPaths.class;
        throw new AssertionError(type);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void pointerTokensAcrossScanPolicies(Class<? extends Paths> type) {
        for (Class<? extends Paths> policy : List.of(type, completeScanType(type))) {
            Paths paths = CompiledInstances.create(policy);
            assertEquals("B", paths.pointer("{\"users\":[{}, {\"name\":\"B\"}]}"));
            assertEquals("B", paths.pointer("{\"users\":{\"1\":{\"name\":\"B\"}}}"));
            assertEquals("B", paths.pointer("{\"users\":{\"1\":{\"name\":\"B\"},\"1\":{\"name\":\"C\"}}}"));
            assertEquals(List.of("B"), paths.pointerFind("{\"users\":[{}, {\"name\":\"B\"}]}"));
            assertEquals(List.of(), paths.pointerFind("{\"users\":[]}"));
            assertEquals("escaped", paths.pointerEscaped("{\"a/b\":{\"~\":{\"-\":\"escaped\"}}}"));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void dynamicGetAndRootFindAcrossScanPolicies(Class<? extends Paths> type) {
        for (Class<? extends Paths> policy : List.of(type, completeScanType(type))) {
            Paths paths = CompiledInstances.create(policy);
            assertEquals("B", paths.dynamicName(JSON, 1, "name"));
            assertEquals("A", paths.dynamicName(JSON, 0, "name"));
            assertNull(paths.dynamicName(JSON, 9, "name"));
            assertNull(paths.dynamicName(JSON, 0, "missing"));
            assertNull(paths.dynamicName(JSON, 0, null));
            assertEquals("C", paths.dynamicName(JSON, -1, "name"));
            assertEquals("A", paths.dynamicName("{\"users\":[{\"name\":\"A\",\"name\":\"B\"}]}", 0, "name"));
            assertEquals("B", paths.dynamicReader(new StringReader(JSON), "b"));
            assertEquals("B", paths.dynamicBytes(JSON.getBytes(StandardCharsets.UTF_8), 1));
            assertEquals("B", paths.dynamicStream(new ByteArrayInputStream(JSON.getBytes(StandardCharsets.UTF_8)), "b"));
            assertEquals("x", paths.repeatedKey("{\"a\":{\"a\":\"x\"}}", "a"));
            assertEquals("numeric key", paths.repeatedKey("{\"0\":{\"0\":\"numeric key\"}}", "0"));
            assertNull(paths.repeatedKey("[[\"x\"]]", "0"));
            assertEquals(List.of(new User("A", OptionalInt.of(1))), paths.rootUser("{\"name\":\"A\",\"age\":1}"));
            assertEquals(List.of(List.of(1, 2)), paths.rootList("[1,2]"));
            assertEquals(Arrays.asList((Object) null), paths.rootRaw("null"));
            assertEquals(List.of(7), paths.rootRaw("7"));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void descendantsPreserveSelectorOrderAndOverlappingContinuations(Class<? extends Paths> type) {
        String nested = """
                {"early":{"users":[{"name":"inner-first"}]},
                 "users":[{"users":[{"name":"deep"}],"name":"outer-first"},
                          {"name":"outer-second"}],
                 "name":"root","later":{"name":null}}
                """;
        Object root = new SimpleJsonBinder().readNode(nested, Object.class);
        for (Class<? extends Paths> policy : List.of(type, completeScanType(type))) {
            Paths paths = CompiledInstances.create(policy);
            assertEquals(Arrays.asList("root", "inner-first", "outer-first", "deep", "outer-second", null),
                    paths.descendantNames(nested));
            assertEquals(List.of("outer-first", "outer-second", "inner-first", "deep"),
                    paths.descendantUsers(nested));
            assertEquals(JsonPath.parse("$..name").find(root, String.class), paths.descendantNames(nested));
            assertEquals(JsonPath.parse("$..users[*].name").find(root, String.class), paths.descendantUsers(nested));
            assertEquals(JsonPath.parse("$..[0].name").find(root, String.class), paths.descendantIndex(nested));
            assertEquals(JsonPath.parse("$..[0:2:1].name").find(root, String.class), paths.descendantSlice(nested));
            assertEquals(List.of("a", "b"), paths.descendantWildcard("[\"a\",\"b\"]"));
            assertEquals(List.of("outer-first", "deep", "outer-second"), paths.prefixedDescendant(nested));
            String duplicates = "{\"name\":\"first\",\"name\":\"ignored\",\"child\":{\"name\":\"nested\"}}";
            Object duplicateRoot = new SimpleJsonBinder().readNode(duplicates, Object.class);
            assertEquals(JsonPath.parse("$..name").find(duplicateRoot, String.class),
                    paths.descendantNames(duplicates));
            assertEquals(List.of(OptionalInt.empty(), OptionalInt.of(3)), paths.descendantAges(
                    "{\"child\":{\"age\":3},\"age\":null}"));
            assertEquals(List.of(), paths.descendantNames("null"));
            assertEquals(List.of(), paths.descendantNames("[0,1]"));
            assertThrows(NodeException.class, () -> paths.descendantNames("{\"name\":{}}"));
            assertThrows(NodeException.class, () -> paths.descendantNames("{\"name\":\"a\",\"tail\":[1,"));
            assertEquals(paths.descendantNames(nested), paths.descendantNames(new StringReader(nested)));
            assertEquals(paths.descendantNames(nested), paths.descendantNames(nested.getBytes(StandardCharsets.UTF_8)));
            assertEquals(paths.descendantNames(nested), paths.descendantNames(
                    new ByteArrayInputStream(nested.getBytes(StandardCharsets.UTF_8))));
            String books = """
                    {"books":[
                      {"name":{"title":"outer","nested":{"title":"nested"}}},
                      {"name":{"details":{"title":"second"}}}
                    ]}
                    """;
            Object booksRoot = new SimpleJsonBinder().readNode(books, Object.class);
            assertEquals(JsonPath.parse("$.books..name..title").find(booksRoot, String.class),
                    paths.multipleDescendant(books));

            String structures = "{\"a\":{\"x\":1},\"b\":[3,{\"y\":4}]}";
            assertEquals(Arrays.asList(Map.of("x", 1), List.of(3, Map.of("y", 4)),
                            1, 3, Map.of("y", 4), 4),
                    paths.descendantObjects(structures));

            String multiStructures = "{\"a\":{\"b\":{\"v\":1,\"nested\":{\"a\":{\"b\":{\"v\":2}}}}}}";
            Object multiStructuresRoot = new SimpleJsonBinder().readNode(multiStructures, Object.class);
            assertEquals(JsonPath.parse("$..a..b").find(multiStructuresRoot, Map.class),
                    paths.multipleDescendantObjects(multiStructures));

            String userLists = """
                    {"users":[{"name":"A","age":1}],
                     "nested":{"users":[{"name":"B","age":null}]}}
                    """;
            assertEquals(List.of(
                            List.of(new User("A", OptionalInt.of(1))),
                            List.of(new User("B", OptionalInt.empty()))),
                    paths.descendantUserLists(userLists));

            // Node selection order, not parser event order. The root users
            // array is selected before descending into the earlier sibling.
            String earlierNested = "{\"nested\":{\"users\":[{\"name\":\"B\",\"age\":2}]},"
                    + "\"users\":[{\"name\":\"A\",\"age\":1}]}";
            assertEquals(List.of(
                            List.of(new User("A", OptionalInt.of(1))),
                            List.of(new User("B", OptionalInt.of(2)))),
                    paths.descendantUserLists(earlierNested));
            String groups = "{\"ignored\":{\"users\":[{\"name\":\"ignored\"}]},"
                    + "\"groups\":[{\"nested\":{\"users\":[{\"name\":\"B\",\"age\":2}]},"
                    + "\"users\":[{\"name\":\"A\",\"age\":1}]},"
                    + "{\"users\":[{\"name\":\"C\",\"age\":3}]}]}";
            assertEquals(List.of(
                            List.of(new User("A", OptionalInt.of(1))),
                            List.of(new User("B", OptionalInt.of(2))),
                            List.of(new User("C", OptionalInt.of(3)))),
                    paths.groupUserLists(groups));
            assertEquals(List.of(), paths.groupUserLists("{\"groups\":[null,1,{}]}"));
        }
    }

    @Test
    void descendantFallbackUsesRawDuplicateMemberSemantics() {
        Paths paths = CompiledInstances.create(SimplePaths.class);
        String json = "{\"a\":{\"x\":1,\"x\":2}}";
        Object raw = new SimpleJsonBinder().readNode(json, Object.class);
        assertEquals(JsonPath.parse("$..*").find(raw, Object.class), paths.descendantObjects(json));
        assertEquals(Arrays.asList(Map.of("x", 2), 2), paths.descendantObjects(json));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void compiledSuffixSupportsUnionFilterAndNonForwardSelectors(Class<? extends Paths> type) {
        Paths paths = CompiledInstances.create(type);
        String json = "{\"users\":[{\"name\":\"A\",\"age\":1},{\"name\":\"B\",\"age\":2},"
                + "{\"name\":\"C\",\"age\":3}],\"min\":2}";
        Object root = new SimpleJsonBinder().readNode(json, Object.class);
        assertEquals(List.of("C", "A", "C"), paths.unionNames(json));
        assertEquals(List.of("C"), paths.lastName(json));
        assertEquals(List.of("B", "C"), paths.tailNames(json));
        assertEquals(List.of("C", "B", "A"), paths.reverseNames(json));
        assertEquals(JsonPath.parse("$.users[?(@.age > 1)].name").find(root, String.class),
                paths.filteredNames(json));
        assertEquals(List.of("C"), paths.rootFilteredNames(json));
    }

    record User(String name, OptionalInt age) {}
    record Envelope(List<User> users) {}

    interface Paths {
        @FindByPath("$.users[2,0,2].name") List<String> unionNames(@Input String input);
        @FindByPath("$.users[-1].name") List<String> lastName(@Input String input);
        @FindByPath("$.users[-2:].name") List<String> tailNames(@Input String input);
        @FindByPath("$.users[::-1].name") List<String> reverseNames(@Input String input);
        @FindByPath("$.users[?(@.age > 1)].name") List<String> filteredNames(@Input String input);
        @FindByPath("$.users[?(@.age > $.min)].name") List<String> rootFilteredNames(@Input String input);
        @FindByPath("$..name") List<String> descendantNames(@Input String input);
        @FindByPath("$..name") List<String> descendantNames(@Input byte[] input);
        @FindByPath("$..name") List<String> descendantNames(Reader input);
        @FindByPath("$..name") List<String> descendantNames(InputStream input);
        @FindByPath("$..users[*].name") List<String> descendantUsers(@Input String input);
        @FindByPath("$..[0].name") List<String> descendantIndex(@Input String input);
        @FindByPath("$..[0:2:1].name") List<String> descendantSlice(@Input String input);
        @FindByPath("$..*") List<String> descendantWildcard(@Input String input);
        @FindByPath("$.users..name") List<String> prefixedDescendant(@Input String input);
        @FindByPath("$..age") List<OptionalInt> descendantAges(@Input String input);
        @FindByPath("$.books..name..title") List<String> multipleDescendant(@Input String input);
        @FindByPath("$..a..b") List<Map<String, Object>> multipleDescendantObjects(@Input String input);
        @FindByPath("$..*") List<Object> descendantObjects(@Input String input);
        @FindByPath("$..users") List<List<User>> descendantUserLists(@Input String input);
        @FindByPath("$.groups[*]..users") List<List<User>> groupUserLists(@Input String input);
        @GetByPath("$.users[{index}][{key}]") String dynamicName(@Input String input, int index, String key);
        @GetByPath("$.byName[{org}].name") String dynamicReader(Reader input, String org);
        @GetByPath("$.users[{JsonType}].name") String dynamicBytes(@Input byte[] input, int JsonType);
        @GetByPath("$.byName[{_input}].name") String dynamicStream(InputStream input, String _input);
        @GetByPath("$[{key}][{key}]") String repeatedKey(@Input String input, String key);
        @FindByPath("$") List<User> rootUser(@Input String input);
        @FindByPath("$") List<List<Integer>> rootList(@Input String input);
        @FindByPath("$") List<Object> rootRaw(@Input String input);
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
        @GetByPath("/users/1/name") String pointer(@Input String input);
        @FindByPath("/users/1/name") List<String> pointerFind(@Input String input);
        @GetByPath("/a~1b/~0/-") String pointerEscaped(@Input String input);
        @FindByPath("$.users[*].name") List<String> nodeNames(Envelope root);
    }

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON2)
    interface Jackson2Paths extends Paths {}
    @CompiledNavigator(fallback = true, backend = Backend.JACKSON3)
    interface Jackson3Paths extends Paths {}
    @CompiledNavigator(fallback = true, backend = Backend.GSON)
    interface GsonPaths extends Paths {}
    @CompiledNavigator(fallback = true, backend = Backend.FASTJSON2)
    interface Fastjson2Paths extends Paths {}
    @CompiledNavigator(fallback = true, backend = Backend.JSONP)
    interface JsonpPaths extends Paths {}
    @CompiledNavigator(fallback = true, backend = Backend.SIMPLE)
    interface SimplePaths extends Paths {}
    @CompiledNavigator(fallback = true, format = Format.YAML, backend = Backend.SNAKE)
    interface SnakePaths extends Paths {}
    @CompiledNavigator(fallback = true)
    interface AutoPaths extends Paths {}
    @CompiledNavigator(fallback = true, format = Format.YAML)
    interface AutoYamlPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON2, earlyTerminate = false)
    interface Jackson2CompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON3, earlyTerminate = false)
    interface Jackson3CompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.GSON, earlyTerminate = false)
    interface GsonCompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.FASTJSON2, earlyTerminate = false)
    interface Fastjson2CompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.JSONP, earlyTerminate = false)
    interface JsonpCompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, backend = Backend.SIMPLE, earlyTerminate = false)
    interface SimpleCompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, format = Format.YAML, backend = Backend.SNAKE, earlyTerminate = false)
    interface SnakeCompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, earlyTerminate = false)
    interface AutoCompleteScanPaths extends Paths {}

    @CompiledNavigator(fallback = true, format = Format.YAML, earlyTerminate = false)
    interface AutoYamlCompleteScanPaths extends Paths {}
}
