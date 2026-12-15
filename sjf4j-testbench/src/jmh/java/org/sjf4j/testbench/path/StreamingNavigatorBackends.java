package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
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
    private static final String FIND_DESCENDANT_USERS = "$..users";

    public record User(int id, String name, List<String> tags) {}
    public record Root(List<User> users, List<User> padding) {}
    public record RawRoot(List<Object> users, List<Object> padding) {}

    public interface InputPaths {
        @GetByPath(GET_NAME) String name(@Input String json);
        @GetByPath(GET_USER) User user(@Input String json);
        @FindByPath(FIND_NAMES) List<String> names(@Input String json);
        @FindByPath(FIND_USERS) List<User> users(@Input String json);
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(@Input String json);
        @FindByPath(FIND_DESCENDANT_USERS) List<Object> descendantUsers(@Input String json);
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
    }

    @CompiledNavigator
    public interface RawNodePaths {
        @FindByPath(FIND_DESCENDANT_USERS) List<Object> descendantUsers(RawRoot root);
    }

    public interface RawRootRead {
        @Read RawRoot read(String json);
    }

    @CompiledNavigator(backend = Backend.JACKSON2, fullScan = true)
    public interface JACKSON2Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JACKSON2)
    public interface JACKSON2EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JACKSON2)
    public interface JACKSON2Read extends RootRead {}
    @CompiledBinder(backend = Backend.JACKSON2)
    public interface JACKSON2RawRead extends RawRootRead {}

    @CompiledNavigator(backend = Backend.JACKSON3, fullScan = true)
    public interface JACKSON3Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JACKSON3)
    public interface JACKSON3EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JACKSON3)
    public interface JACKSON3Read extends RootRead {}
    @CompiledBinder(backend = Backend.JACKSON3)
    public interface JACKSON3RawRead extends RawRootRead {}

    @CompiledNavigator(backend = Backend.FASTJSON2, fullScan = true)
    public interface FASTJSON2Paths extends InputPaths {}

    @CompiledNavigator(backend = Backend.FASTJSON2)
    public interface FASTJSON2EarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface FASTJSON2Read extends RootRead {}
    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface FASTJSON2RawRead extends RawRootRead {}

    @CompiledNavigator(backend = Backend.GSON, fullScan = true)
    public interface GSONPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.GSON)
    public interface GSONEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.GSON)
    public interface GSONRead extends RootRead {}
    @CompiledBinder(backend = Backend.GSON)
    public interface GSONRawRead extends RawRootRead {}

    @CompiledNavigator(backend = Backend.JSONP, fullScan = true)
    public interface JSONPPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.JSONP)
    public interface JSONPEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.JSONP)
    public interface JSONPRead extends RootRead {}
    @CompiledBinder(backend = Backend.JSONP)
    public interface JSONPRawRead extends RawRootRead {}

    @CompiledNavigator(backend = Backend.SIMPLE, fullScan = true)
    public interface SIMPLEPaths extends InputPaths {}

    @CompiledNavigator(backend = Backend.SIMPLE)
    public interface SIMPLEEarlyPaths extends InputPaths {}

    @CompiledBinder(backend = Backend.SIMPLE)
    public interface SIMPLERead extends RootRead {}
    @CompiledBinder(backend = Backend.SIMPLE)
    public interface SIMPLERawRead extends RawRootRead {}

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
        RawRootRead rawCompiled;
        JsonPath getName, getUser, findNames, findUsers, findDescendantNames, findDescendantUsers;

        @Setup(Level.Trial)
        public void setup() throws IOException {
            switch (backend) {
                case "JACKSON2" -> {
                    binder = new org.sjf4j.backend.jackson2.binding.Jackson2Binder();
                    streaming = CompiledInstances.create(JACKSON2Paths.class);
                    early = CompiledInstances.create(JACKSON2EarlyPaths.class);
                    compiled = CompiledInstances.create(JACKSON2Read.class);
                    rawCompiled = CompiledInstances.create(JACKSON2RawRead.class);
                }
                case "JACKSON3" -> {
                    binder = new org.sjf4j.backend.jackson3.binding.Jackson3Binder();
                    streaming = CompiledInstances.create(JACKSON3Paths.class);
                    early = CompiledInstances.create(JACKSON3EarlyPaths.class);
                    compiled = CompiledInstances.create(JACKSON3Read.class);
                    rawCompiled = CompiledInstances.create(JACKSON3RawRead.class);
                }
                case "FASTJSON2" -> {
                    binder = new org.sjf4j.backend.fastjson2.binding.Fastjson2Binder();
                    streaming = CompiledInstances.create(FASTJSON2Paths.class);
                    early = CompiledInstances.create(FASTJSON2EarlyPaths.class);
                    compiled = CompiledInstances.create(FASTJSON2Read.class);
                    rawCompiled = CompiledInstances.create(FASTJSON2RawRead.class);
                }
                case "GSON" -> {
                    binder = new org.sjf4j.backend.gson.binding.GsonBinder();
                    streaming = CompiledInstances.create(GSONPaths.class);
                    early = CompiledInstances.create(GSONEarlyPaths.class);
                    compiled = CompiledInstances.create(GSONRead.class);
                    rawCompiled = CompiledInstances.create(GSONRawRead.class);
                }
                case "JSONP" -> {
                    binder = new org.sjf4j.backend.jsonp.binding.JsonpBinder();
                    streaming = CompiledInstances.create(JSONPPaths.class);
                    early = CompiledInstances.create(JSONPEarlyPaths.class);
                    compiled = CompiledInstances.create(JSONPRead.class);
                    rawCompiled = CompiledInstances.create(JSONPRawRead.class);
                }
                case "SIMPLE" -> {
                    binder = new org.sjf4j.binding.simple.SimpleJsonBinder();
                    streaming = CompiledInstances.create(SIMPLEPaths.class);
                    early = CompiledInstances.create(SIMPLEEarlyPaths.class);
                    compiled = CompiledInstances.create(SIMPLERead.class);
                    rawCompiled = CompiledInstances.create(SIMPLERawRead.class);
                }
                default -> throw new IllegalArgumentException(backend);
            }
            node = CompiledInstances.create(NodePaths.class);
            rawNode = CompiledInstances.create(RawNodePaths.class);
            getName = JsonPath.parse(GET_NAME);
            getUser = JsonPath.parse(GET_USER);
            findNames = JsonPath.parse(FIND_NAMES);
            findUsers = JsonPath.parse(FIND_USERS);
            findDescendantNames = JsonPath.parse(FIND_DESCENDANT_NAMES);
            findDescendantUsers = JsonPath.parse(FIND_DESCENDANT_USERS);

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
                    b.name_typed_compiled(this), b.name_streaming(this), b.name_early(this))) {
                require(names.get(2), actual);
            }
            for (Object actual : List.of(b.user_raw_runtime(this), b.user_typed_runtime(this),
                    b.user_typed_compiled(this), b.user_streaming(this), b.user_early(this))) {
                require(users.get(2), actual);
            }
            for (Object actual : List.of(b.names_raw_runtime(this), b.names_typed_runtime(this),
                    b.names_typed_compiled(this), b.names_streaming(this), b.names_early(this))) {
                require(names, actual);
            }
            for (Object actual : List.of(b.users_raw_runtime(this), b.users_typed_runtime(this),
                    b.users_typed_compiled(this), b.users_streaming(this), b.users_early(this))) {
                require(users, actual);
            }
            for (Object actual : List.of(b.descendant_names_raw_runtime(this),
                    b.descendant_names_typed_runtime(this), b.descendant_names_typed_compiled(this),
                    b.descendant_names_streaming(this), b.descendant_names_early(this))) {
                require(names, actual);
            }
            List<Object> descendantUsers = findDescendantUsers.find(
                    binder.readNode(json, Object.class), Object.class);
            for (Object actual : List.of(b.descendant_users_raw_runtime(this),
                    b.descendant_users_typed_runtime(this), b.descendant_users_typed_compiled(this),
                    b.descendant_users_streaming(this), b.descendant_users_early(this))) {
                require(descendantUsers, actual);
            }
        }

        static String rootJson(String key, String selected, int sizeKb, String position) {
            String filler = userJson(999, "unselected-payload-abcdefghijklmnopqrstuvwxyz");
            int count = Math.max(1, (sizeKb * 1024 - selected.length() - key.length() - 19)
                    / (filler.length() + 1));
            String padding = "[" + (filler + ",").repeat(count - 1) + filler + "]";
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

    @Benchmark public List<Object> descendant_users_raw_runtime(Data d) {
        return d.findDescendantUsers.find(d.binder.readNode(d.json, Object.class), Object.class);
    }
    @Benchmark public List<Object> descendant_users_typed_runtime(Data d) {
        return d.rawNode.descendantUsers((RawRoot) d.binder.readNode(d.json, RawRoot.class));
    }
    @Benchmark public List<Object> descendant_users_typed_compiled(Data d) {
        return d.rawNode.descendantUsers(d.rawCompiled.read(d.json));
    }
    @Benchmark public List<Object> descendant_users_streaming(Data d) {
        return d.streaming.descendantUsers(d.json);
    }
    @Benchmark public List<Object> descendant_users_early(Data d) {
        return d.early.descendantUsers(d.json);
    }


}
