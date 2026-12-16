package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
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
    private static final String FIND_USERS = "$.users[*]";
    private static final String FIND_DESCENDANT_NAMES = "$..name";
    private static final String PADDING_NAME = "unselected-payload-abcdefghijklmnopqrstuvwxyz";

    public record User(int id, String name, List<String> tags) {}

    public interface InputPaths {
        @GetByPath(GET_NAME) String name(@Input String json);
        @FindByPath(FIND_USERS) List<User> users(@Input String json);
    }

    public interface CompleteInputPaths extends InputPaths {
        @FindByPath(FIND_DESCENDANT_NAMES) List<String> descendantNames(@Input String json);
    }

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON2, earlyTerminate = false)
    public interface JACKSON2CompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON2)
    public interface JACKSON2EarlyPaths extends InputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON3, earlyTerminate = false)
    public interface JACKSON3CompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.JACKSON3)
    public interface JACKSON3EarlyPaths extends InputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.FASTJSON2, earlyTerminate = false)
    public interface FASTJSON2CompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.FASTJSON2)
    public interface FASTJSON2EarlyPaths extends InputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.GSON, earlyTerminate = false)
    public interface GSONCompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.GSON)
    public interface GSONEarlyPaths extends InputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.JSONP, earlyTerminate = false)
    public interface JSONPCompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.JSONP)
    public interface JSONPEarlyPaths extends InputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.SIMPLE, earlyTerminate = false)
    public interface SIMPLECompletePaths extends CompleteInputPaths {}

    @CompiledNavigator(fallback = true, backend = Backend.SIMPLE)
    public interface SIMPLEEarlyPaths extends InputPaths {}

    @State(Scope.Thread)
    public static class Data {
        @Param({"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE"})
        public String backend;

        @Param({"10", "1024"})
        public int sizeKb;

        @Param({"head", "tail"})
        public String position;

        String json;
        Binder<?, ?> binder;
        CompleteInputPaths streaming;
        InputPaths early;
        JsonPath getName, findUsers, findDescendantNames;

        @Setup(Level.Trial)
        public void setup() throws IOException {
            switch (backend) {
                case "JACKSON2" -> {
                    binder = new org.sjf4j.backend.jackson2.binding.Jackson2Binder();
                    streaming = CompiledInstances.create(JACKSON2CompletePaths.class);
                    early = CompiledInstances.create(JACKSON2EarlyPaths.class);
                }
                case "JACKSON3" -> {
                    binder = new org.sjf4j.backend.jackson3.binding.Jackson3Binder();
                    streaming = CompiledInstances.create(JACKSON3CompletePaths.class);
                    early = CompiledInstances.create(JACKSON3EarlyPaths.class);
                }
                case "FASTJSON2" -> {
                    binder = new org.sjf4j.backend.fastjson2.binding.Fastjson2Binder();
                    streaming = CompiledInstances.create(FASTJSON2CompletePaths.class);
                    early = CompiledInstances.create(FASTJSON2EarlyPaths.class);
                }
                case "GSON" -> {
                    binder = new org.sjf4j.backend.gson.binding.GsonBinder();
                    streaming = CompiledInstances.create(GSONCompletePaths.class);
                    early = CompiledInstances.create(GSONEarlyPaths.class);
                }
                case "JSONP" -> {
                    binder = new org.sjf4j.backend.jsonp.binding.JsonpBinder();
                    streaming = CompiledInstances.create(JSONPCompletePaths.class);
                    early = CompiledInstances.create(JSONPEarlyPaths.class);
                }
                case "SIMPLE" -> {
                    binder = new org.sjf4j.binding.simple.SimpleJsonBinder();
                    streaming = CompiledInstances.create(SIMPLECompletePaths.class);
                    early = CompiledInstances.create(SIMPLEEarlyPaths.class);
                }
                default -> throw new IllegalArgumentException(backend);
            }
            getName = JsonPath.parse(GET_NAME);
            findUsers = JsonPath.parse(FIND_USERS);
            findDescendantNames = JsonPath.parse(FIND_DESCENDANT_NAMES);

            List<User> users = new ArrayList<>();
            StringBuilder selected = new StringBuilder("[");
            for (int i = 0; i < 8; i++) {
                if (i != 0) selected.append(',');
                String name = "user-" + i;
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
            for (Object actual : List.of(b.name_raw_runtime(this),
                    b.name_streaming(this), b.name_early(this))) {
                require(users.get(2).name(), actual);
            }
            for (Object actual : List.of(b.users_raw_runtime(this),
                    b.users_streaming(this), b.users_early(this))) {
                require(users, actual);
            }
            List<String> expectedNames = new ArrayList<>();
            List<String> paddingNames = java.util.Collections.nCopies(
                    paddingCount("users", selected.toString(), sizeKb), PADDING_NAME);
            if (position.equals("tail")) expectedNames.addAll(paddingNames);
            for (User user : users) expectedNames.add(user.name());
            if (position.equals("head")) expectedNames.addAll(paddingNames);
            require(expectedNames, b.descendant_names_raw_runtime(this));
            require(expectedNames, b.descendant_names_streaming(this));
        }

        static String rootJson(String key, String selected, int sizeKb, String position) {
            String filler = userJson(999, PADDING_NAME);
            int count = paddingCount(key, selected, sizeKb);
            String padding = "[" + (filler + ",").repeat(count - 1) + filler + "]";
            String target = "\"" + key + "\":" + selected;
            return position.equals("head")
                    ? "{" + target + ",\"padding\":" + padding + "}"
                    : "{\"padding\":" + padding + "," + target + "}";
        }

        private static int paddingCount(String key, String selected, int sizeKb) {
            return Math.max(1, (sizeKb * 1024 - selected.length() - key.length() - 19)
                    / (userJson(999, PADDING_NAME).length() + 1));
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
    @Benchmark public String name_streaming(Data d) {
        return d.streaming.name(d.json);
    }

    @Benchmark public List<User> users_raw_runtime(Data d) {
        return d.findUsers.find(d.binder.readNode(d.json, Object.class), User.class);
    }
    @Benchmark public List<User> users_streaming(Data d) {
        return d.streaming.users(d.json);
    }

    @Benchmark public List<String> descendant_names_raw_runtime(Data d) {
        return d.findDescendantNames.find(d.binder.readNode(d.json, Object.class), String.class);
    }

    @Benchmark public List<String> descendant_names_streaming(Data d) {
        return d.streaming.descendantNames(d.json);
    }

    @Benchmark public String name_early(Data d) {
        return d.early.name(d.json);
    }

    @Benchmark public List<User> users_early(Data d) {
        return d.early.users(d.json);
    }
}
