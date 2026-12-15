package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Nodes;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Read;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.annotation.path.GetByPath;
import org.sjf4j.binding.Binder;
import org.sjf4j.path.JsonPath;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** End-to-end serialized input navigation, not prebuilt-tree query latency. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class StreamingNavigatorBackends {
    private static final String GET_NAME = "$.users[2].name";
    private static final String GET_USER = "$.users[2]";
    private static final String FIND_NAMES = "$.users[*].name";
    private static final String FIND_USERS = "$.users[*]";
    private static final String FIND_DESCENDANT_NAMES = "$..users..name";
    private static final String FIND_DESCENDANT_USERS = "$..users[*]";
    private static final String FIND_DESCENDANT_RAW = "$..users";

    public record User(int id, String name, List<String> tags) {}
    public record Detail(String source, long sequence) {}
    public record Padding(int id, String label, List<Integer> counts, Detail detail, boolean active) {}
    public record Root(List<User> users, List<Padding> padding) {}
    public record PartialRoot(List<User> users, Object padding) {}

    public interface InputPaths {
        @GetByPath(GET_NAME) String name(@Input String json);
        @GetByPath(GET_USER) User user(@Input String json);
        @FindByPath(FIND_NAMES) List<String> names(@Input String json);
        @FindByPath(FIND_USERS) List<User> users(@Input String json);
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(@Input String json);
        @FindByPath(FIND_DESCENDANT_USERS) List<User> descendantUsers(@Input String json);
        @FindByPath(FIND_DESCENDANT_RAW) List<Object> descendantRaw(@Input String json);
    }

    public interface RootRead {
        @Read Root read(String json);
    }

    @CompiledNavigator
    public interface NodePaths {
        @GetByPath(GET_NAME) String name(Root root);
        @GetByPath(GET_USER) User user(Root root);
        @FindByPath(FIND_NAMES) List<String> names(Root root);
        @FindByPath(FIND_USERS) List<User> users(Root root);
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(Root root);
        @FindByPath(FIND_DESCENDANT_USERS) List<User> descendantUsers(Root root);
    }

    @CompiledNavigator
    public interface PartialNodePaths {
        @GetByPath(GET_NAME) String name(PartialRoot root);
        @GetByPath(GET_USER) User user(PartialRoot root);
        @FindByPath(FIND_NAMES) List<String> names(PartialRoot root);
        @FindByPath(FIND_USERS) List<User> users(PartialRoot root);
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(PartialRoot root);
        @FindByPath(FIND_DESCENDANT_USERS) List<User> descendantUsers(PartialRoot root);
    }

    @CompiledNavigator
    public interface RawNodePaths {
        @GetByPath(GET_NAME) String name(Object root);
        @GetByPath(GET_USER) Object user(Object root);
        @FindByPath(FIND_NAMES) List<String> names(Object root);
        @FindByPath(FIND_USERS) List<Object> users(Object root);
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(Object root);
        @FindByPath(FIND_DESCENDANT_USERS) List<Object> descendantUsers(Object root);
        @FindByPath(FIND_DESCENDANT_RAW) List<Object> descendantRaw(Object root);
    }

    public interface PartialRootRead {
        @Read PartialRoot read(String json);
    }

    @CompiledNavigator(backend = Backend.JACKSON2, fullScan = true)
    public interface JACKSON2Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JACKSON2)
    public interface JACKSON2EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JACKSON2)
    public interface JACKSON2Read extends RootRead {}
    @CompiledBinder(backend = Backend.JACKSON2)
    public interface JACKSON2PartialRead extends PartialRootRead {}

    @CompiledNavigator(backend = Backend.JACKSON3, fullScan = true)
    public interface JACKSON3Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JACKSON3)
    public interface JACKSON3EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JACKSON3)
    public interface JACKSON3Read extends RootRead {}
    @CompiledBinder(backend = Backend.JACKSON3)
    public interface JACKSON3PartialRead extends PartialRootRead {}

    @CompiledNavigator(backend = Backend.FASTJSON2, fullScan = true)
    public interface FASTJSON2Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.FASTJSON2)
    public interface FASTJSON2EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface FASTJSON2Read extends RootRead {}
    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface FASTJSON2PartialRead extends PartialRootRead {}

    @CompiledNavigator(backend = Backend.GSON, fullScan = true)
    public interface GSONPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.GSON)
    public interface GSONEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.GSON)
    public interface GSONRead extends RootRead {}
    @CompiledBinder(backend = Backend.GSON)
    public interface GSONPartialRead extends PartialRootRead {}

    @CompiledNavigator(backend = Backend.JSONP, fullScan = true)
    public interface JSONPPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JSONP)
    public interface JSONPEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JSONP)
    public interface JSONPRead extends RootRead {}
    @CompiledBinder(backend = Backend.JSONP)
    public interface JSONPPartialRead extends PartialRootRead {}

    @CompiledNavigator(backend = Backend.SIMPLE, fullScan = true)
    public interface SIMPLEPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.SIMPLE)
    public interface SIMPLEEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.SIMPLE)
    public interface SIMPLERead extends RootRead {}
    @CompiledBinder(backend = Backend.SIMPLE)
    public interface SIMPLEPartialRead extends PartialRootRead {}

    @State(Scope.Thread)
    public static class Data {
        @Param({"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE"})
        public String backend;

        @Param({"10", "100", "1024"})
        public int sizeKb;

        @Param({"head", "tail"})
        public String position;

        String json;
        Binder<?, ?> binder;
        RootRead compiled;
        InputPaths streaming;
        InputPaths early;
        NodePaths node;
        RawNodePaths rawNode;
        PartialNodePaths partialNode;
        PartialRootRead partialCompiled;
        JsonPath getName, getUser, findNames, findUsers, findDescendantNames, findDescendantUsers, findDescendantRaw;

        @Setup(Level.Trial)
        public void setup() throws IOException {
            switch (backend) {
                case "JACKSON2" -> {
                    binder = new org.sjf4j.backend.jackson2.binding.Jackson2Binder();
                    streaming = CompiledInstances.create(JACKSON2Paths.class);
                    early = CompiledInstances.create(JACKSON2EarlyPaths.class);
                    compiled = CompiledInstances.create(JACKSON2Read.class);
                    partialCompiled = CompiledInstances.create(JACKSON2PartialRead.class);
                }
                case "JACKSON3" -> {
                    binder = new org.sjf4j.backend.jackson3.binding.Jackson3Binder();
                    streaming = CompiledInstances.create(JACKSON3Paths.class);
                    early = CompiledInstances.create(JACKSON3EarlyPaths.class);
                    compiled = CompiledInstances.create(JACKSON3Read.class);
                    partialCompiled = CompiledInstances.create(JACKSON3PartialRead.class);
                }
                case "FASTJSON2" -> {
                    binder = new org.sjf4j.backend.fastjson2.binding.Fastjson2Binder();
                    streaming = CompiledInstances.create(FASTJSON2Paths.class);
                    early = CompiledInstances.create(FASTJSON2EarlyPaths.class);
                    compiled = CompiledInstances.create(FASTJSON2Read.class);
                    partialCompiled = CompiledInstances.create(FASTJSON2PartialRead.class);
                }
                case "GSON" -> {
                    binder = new org.sjf4j.backend.gson.binding.GsonBinder();
                    streaming = CompiledInstances.create(GSONPaths.class);
                    early = CompiledInstances.create(GSONEarlyPaths.class);
                    compiled = CompiledInstances.create(GSONRead.class);
                    partialCompiled = CompiledInstances.create(GSONPartialRead.class);
                }
                case "JSONP" -> {
                    binder = new org.sjf4j.backend.jsonp.binding.JsonpBinder();
                    streaming = CompiledInstances.create(JSONPPaths.class);
                    early = CompiledInstances.create(JSONPEarlyPaths.class);
                    compiled = CompiledInstances.create(JSONPRead.class);
                    partialCompiled = CompiledInstances.create(JSONPPartialRead.class);
                }
                case "SIMPLE" -> {
                    binder = new org.sjf4j.binding.simple.SimpleJsonBinder();
                    streaming = CompiledInstances.create(SIMPLEPaths.class);
                    early = CompiledInstances.create(SIMPLEEarlyPaths.class);
                    compiled = CompiledInstances.create(SIMPLERead.class);
                    partialCompiled = CompiledInstances.create(SIMPLEPartialRead.class);
                }
                default -> throw new IllegalArgumentException(backend);
            }
            node = CompiledInstances.create(NodePaths.class);
            rawNode = CompiledInstances.create(RawNodePaths.class);
            partialNode = CompiledInstances.create(PartialNodePaths.class);
            getName = JsonPath.parse(GET_NAME);
            getUser = JsonPath.parse(GET_USER);
            findNames = JsonPath.parse(FIND_NAMES);
            findUsers = JsonPath.parse(FIND_USERS);
            findDescendantNames = JsonPath.parse(FIND_DESCENDANT_NAMES);
            findDescendantUsers = JsonPath.parse(FIND_DESCENDANT_USERS);
            findDescendantRaw = JsonPath.parse(FIND_DESCENDANT_RAW);

            List<User> users = new ArrayList<>();
            List<String> names = new ArrayList<>();
            StringBuilder selected = new StringBuilder("[");
            for (int i = 0; i < 8; i++) {
                if (i != 0) selected.append(',');
                String name = "user-" + i;
                names.add(name);
                users.add(new User(i, name, List.of("alpha", "beta", "gamma")));
                selected.append(userJson(i, name));
            }
            selected.append(']');
            json = rootJson("users", selected.toString(), sizeKb, position);
            System.out.printf("Streaming fixture %s %dKiB %s: %d bytes, %d selected%n",
                    backend, sizeKb, position, json.getBytes(StandardCharsets.UTF_8).length, users.size());

            // Every measured implementation must produce the same result on
            // this valid unique-member fixture before JMH starts timing.
            StreamingNavigatorBackends b = new StreamingNavigatorBackends();
            for (Object actual : List.of(b.name_raw_runtime(this), b.name_typed_runtime(this),
                    b.name_raw_compiled(this), b.name_partial_compiled(this), b.name_typed_compiled(this), b.name_streaming(this), b.name_early(this))) {
                require(names.get(2), actual);
            }
            for (Object actual : List.of(b.user_raw_runtime(this), b.user_typed_runtime(this),
                    b.user_raw_compiled(this), b.user_partial_compiled(this), b.user_typed_compiled(this), b.user_streaming(this), b.user_early(this))) {
                require(users.get(2), actual);
            }
            for (Object actual : List.of(b.names_raw_runtime(this), b.names_typed_runtime(this),
                    b.names_raw_compiled(this), b.names_partial_compiled(this), b.names_typed_compiled(this), b.names_streaming(this), b.names_early(this))) {
                require(names, actual);
            }
            for (Object actual : List.of(b.users_raw_runtime(this), b.users_typed_runtime(this),
                    b.users_raw_compiled(this), b.users_partial_compiled(this), b.users_typed_compiled(this), b.users_streaming(this), b.users_early(this))) {
                require(users, actual);
            }
            for (Object actual : List.of(b.descendant_names_raw_runtime(this),
                    b.descendant_names_typed_runtime(this), b.descendant_names_raw_compiled(this), b.descendant_names_partial_compiled(this), b.descendant_names_typed_compiled(this),
                    b.descendant_names_streaming(this), b.descendant_names_early(this))) {
                require(names, actual);
            }
            for (Object actual : List.of(b.descendant_users_raw_runtime(this),
                    b.descendant_users_raw_compiled(this), b.descendant_users_partial_compiled(this),
                    b.descendant_users_typed_runtime(this), b.descendant_users_typed_compiled(this),
                    b.descendant_users_streaming(this), b.descendant_users_early(this))) {
                require(users, actual);
            }
            List<Object> descendantRaw = findDescendantRaw.find(
                    binder.readNode(json, Object.class), Object.class);
            for (Object actual : List.of(b.descendant_raw_raw_runtime(this),
                    b.descendant_raw_raw_compiled(this), b.descendant_raw_streaming(this),
                    b.descendant_raw_early(this))) {
                require(descendantRaw, actual);
            }
        }

        static String rootJson(String key, String selected, int sizeKb, String position) {
            // Same input for every implementation. Only the fully typed baseline
            // knows the padding model; the partial baseline preserves it as raw OBNT.
            // Different object shapes mix arrays, objects, numbers, strings, booleans and nulls.
            // No padding field is named "users", so every descendant query has
            // the same matches without assuming the padding is unsearchable.
            String first = "{\"id\":999,\"label\":\"unselected-payload-abcdefghijklmnopqrstuvwxyz\","
                    + "\"counts\":[1,2,3],\"detail\":null,\"active\":true}";
            String second = "{\"id\":1000,\"label\":\"unselected-detail\",\"counts\":null,"
                    + "\"detail\":{\"source\":\"another-shape\",\"sequence\":123456},\"active\":false}";
            String pair = first + "," + second;
            int count = Math.max(1, (sizeKb * 1024 - selected.length() - key.length() - 19)
                    / (pair.length() + 1));
            String padding = "[" + (pair + ",").repeat(count - 1) + pair + "]";
            String target = "\"" + key + "\":" + selected;
            return position.equals("head")
                    ? "{" + target + ",\"padding\":" + padding + "}"
                    : "{\"padding\":" + padding + "," + target + "}";
        }

        static String userJson(int id, String name) {
            return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"tags\":[\"alpha\",\"beta\",\"gamma\"]}";
        }

        private static void require(Object expected, Object actual) {
            if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
        }
    }

    // All complete-document cases include parser construction, full consumption
    // and close. Only the query/type metadata and input construction are outside timing.
    @Benchmark public String name_raw_runtime(Data d) {
        return d.getName.get(d.binder.readNode(d.json, Object.class), String.class);
    }
    @Benchmark public String name_typed_runtime(Data d) {
        return d.node.name((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public String name_typed_compiled(Data d) {
        return d.node.name(d.compiled.read(d.json));
    }
    @Benchmark public String name_streaming(Data d) {
        return d.streaming.name(d.json);
    }

    @Benchmark public User user_raw_runtime(Data d) {
        return d.getUser.get(d.binder.readNode(d.json, Object.class), User.class);
    }
    @Benchmark public User user_typed_runtime(Data d) {
        return d.node.user((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public User user_typed_compiled(Data d) {
        return d.node.user(d.compiled.read(d.json));
    }
    @Benchmark public User user_streaming(Data d) {
        return d.streaming.user(d.json);
    }

    @Benchmark public List<String> names_raw_runtime(Data d) {
        return d.findNames.find(d.binder.readNode(d.json, Object.class), String.class);
    }
    @Benchmark public List<String> names_typed_runtime(Data d) {
        return d.node.names((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public List<String> names_typed_compiled(Data d) {
        return d.node.names(d.compiled.read(d.json));
    }
    @Benchmark public List<String> names_streaming(Data d) {
        return d.streaming.names(d.json);
    }

    @Benchmark public List<User> users_raw_runtime(Data d) {
        return d.findUsers.find(d.binder.readNode(d.json, Object.class), User.class);
    }
    @Benchmark public List<User> users_typed_runtime(Data d) {
        return d.node.users((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public List<User> users_typed_compiled(Data d) {
        return d.node.users(d.compiled.read(d.json));
    }
    @Benchmark public List<User> users_streaming(Data d) {
        return d.streaming.users(d.json);
    }

    @Benchmark public String name_early(Data d) {
        return d.early.name(d.json);
    }

    @Benchmark public User user_early(Data d) {
        return d.early.user(d.json);
    }

    @Benchmark public List<String> names_early(Data d) {
        return d.early.names(d.json);
    }

    @Benchmark public List<User> users_early(Data d) {
        return d.early.users(d.json);
    }
    @Benchmark public List<String> descendant_names_raw_runtime(Data d) {
        return d.findDescendantNames.find(d.binder.readNode(d.json, Object.class), String.class);
    }
    @Benchmark public List<String> descendant_names_typed_runtime(Data d) {
        return d.node.descendantNames((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public List<String> descendant_names_typed_compiled(Data d) {
        return d.node.descendantNames(d.compiled.read(d.json));
    }
    @Benchmark public List<String> descendant_names_streaming(Data d) {
        return d.streaming.descendantNames(d.json);
    }
    @Benchmark public List<String> descendant_names_early(Data d) {
        return d.early.descendantNames(d.json);
    }

    @Benchmark public List<User> descendant_users_raw_runtime(Data d) {
        return d.findDescendantUsers.find(d.binder.readNode(d.json, Object.class), User.class);
    }
    @Benchmark public List<User> descendant_users_typed_runtime(Data d) {
        return d.node.descendantUsers((Root) d.binder.readNode(d.json, Root.class));
    }
    @Benchmark public List<User> descendant_users_typed_compiled(Data d) {
        return d.node.descendantUsers(d.compiled.read(d.json));
    }
    @Benchmark public List<User> descendant_users_streaming(Data d) {
        return d.streaming.descendantUsers(d.json);
    }
    @Benchmark public List<User> descendant_users_early(Data d) {
        return d.early.descendantUsers(d.json);
    }

    // Raw Compiled has the same input materialization as Raw Runtime. Node
    // navigation projects existing nodes, so explicitly convert typed results
    // after navigation instead of comparing raw Map values with POJOs.
    private static List<User> toUsers(List<Object> nodes) {
        List<User> result = new ArrayList<>(nodes.size());
        for (Object node : nodes) result.add(Nodes.to(node, User.class));
        return result;
    }

    @Benchmark public String name_raw_compiled(Data d) {
        return d.rawNode.name(d.binder.readNode(d.json, Object.class));
    }
    @Benchmark public String name_partial_compiled(Data d) {
        return d.partialNode.name(d.partialCompiled.read(d.json));
    }
    @Benchmark public User user_raw_compiled(Data d) {
        return Nodes.to(d.rawNode.user(d.binder.readNode(d.json, Object.class)), User.class);
    }
    @Benchmark public User user_partial_compiled(Data d) {
        return d.partialNode.user(d.partialCompiled.read(d.json));
    }
    @Benchmark public List<String> names_raw_compiled(Data d) {
        return d.rawNode.names(d.binder.readNode(d.json, Object.class));
    }
    @Benchmark public List<String> names_partial_compiled(Data d) {
        return d.partialNode.names(d.partialCompiled.read(d.json));
    }
    @Benchmark public List<User> users_raw_compiled(Data d) {
        return toUsers(d.rawNode.users(d.binder.readNode(d.json, Object.class)));
    }
    @Benchmark public List<User> users_partial_compiled(Data d) {
        return d.partialNode.users(d.partialCompiled.read(d.json));
    }
    @Benchmark public List<String> descendant_names_raw_compiled(Data d) {
        return d.rawNode.descendantNames(d.binder.readNode(d.json, Object.class));
    }
    @Benchmark public List<String> descendant_names_partial_compiled(Data d) {
        return d.partialNode.descendantNames(d.partialCompiled.read(d.json));
    }
    @Benchmark public List<User> descendant_users_raw_compiled(Data d) {
        return toUsers(d.rawNode.descendantUsers(d.binder.readNode(d.json, Object.class)));
    }
    @Benchmark public List<User> descendant_users_partial_compiled(Data d) {
        return d.partialNode.descendantUsers(d.partialCompiled.read(d.json));
    }

    // The raw array terminal is a separate workload, without a typed-root
    // baseline: all four implementations must return actual raw containers.
    @Benchmark public List<Object> descendant_raw_raw_runtime(Data d) {
        return d.findDescendantRaw.find(d.binder.readNode(d.json, Object.class), Object.class);
    }
    @Benchmark public List<Object> descendant_raw_raw_compiled(Data d) {
        return d.rawNode.descendantRaw(d.binder.readNode(d.json, Object.class));
    }
    @Benchmark public List<Object> descendant_raw_streaming(Data d) {
        return d.streaming.descendantRaw(d.json);
    }
    @Benchmark public List<Object> descendant_raw_early(Data d) {
        return d.early.descendantRaw(d.json);
    }
}
