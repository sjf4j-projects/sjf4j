package org.sjf4j.testbench.path;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.testbench.path.StreamingNavigatorBackends.User;

import java.util.List;
import java.util.concurrent.TimeUnit;

/** Diagnostic: one ignored array versus many distinct ignored root properties. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class StreamingGetFieldsBenchmark {
    @State(Scope.Thread)
    public static class Data {
        @Param({"array", "fields"})
        public String layout;

        @Param({"10", "1024"})
        public int sizeKb;

        @Param({"head", "tail"})
        public String position;

        String json;
        ObjectReader nameReader, userReader;
        StreamingGetBenchmark.Paths navigator;

        @Setup(Level.Trial)
        public void setup() throws Exception {
            StringBuilder users = new StringBuilder("[");
            for (int i = 0; i < 8; i++) {
                if (i != 0) users.append(',');
                users.append(StreamingNavigatorBackends.Data.userJson(i, "user-" + i));
            }
            users.append(']');
            String selected = users.toString();
            json = switch (layout) {
                case "array" -> StreamingNavigatorBackends.Data.rootJson(
                        "users", selected, sizeKb, position);
                case "fields" -> flatFields(selected, sizeKb, position);
                default -> throw new IllegalArgumentException(layout);
            };
            ObjectMapper mapper = new ObjectMapper();
            nameReader = mapper.readerFor(String.class).at(JsonPointer.compile("/users/2/name"))
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            userReader = mapper.readerFor(User.class).at(JsonPointer.compile("/users/2"))
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            navigator = CompiledInstances.create(StreamingGetBenchmark.Paths.class);
            User expected = new User(2, "user-2", List.of("alpha", "beta", "gamma"));
            StreamingGetFieldsBenchmark b = new StreamingGetFieldsBenchmark();
            if (!expected.name().equals(b.name_at(this)) || !expected.name().equals(b.name_early(this))
                    || !expected.equals(b.user_at(this)) || !expected.equals(b.user_early(this))) {
                throw new AssertionError("Streaming Get result mismatch");
            }
            System.out.printf("Fields fixture %s %dKiB %s: %d ASCII bytes, %d root properties%n",
                    layout, sizeKb, position, json.length(), layout.equals("array") ? 2 : 1 + countFields(json));
        }
    }

    private static int countFields(String json) {
        int count = 0;
        for (int offset = 0; (offset = json.indexOf("\"field_", offset)) >= 0; offset += 7) count++;
        return count;
    }

    private static String flatFields(String selected, int sizeKb, String position) {
        String filler = StreamingNavigatorBackends.Data.userJson(
                999, "unselected-payload-abcdefghijklmnopqrstuvwxyz");
        String target = "\"users\":" + selected;
        StringBuilder padding = new StringBuilder(sizeKb * 1024);
        int limit = sizeKb * 1024 - target.length() - 2;
        for (int i = 0; ; i++) {
            String field = "\"field_" + i + "\":" + filler + ",";
            if (padding.length() + field.length() > limit) break;
            padding.append(field);
        }
        if (padding.isEmpty()) throw new AssertionError("fixture has no padding");
        return position.equals("head")
                ? "{" + target + "," + padding.substring(0, padding.length() - 1) + "}"
                : "{" + padding + target + "}";
    }

    @Benchmark public String name_at(Data d) throws Exception {
        return d.nameReader.readValue(d.json);
    }

    @Benchmark public String name_early(Data d) {
        return d.navigator.name(d.json);
    }

    @Benchmark public User user_at(Data d) throws Exception {
        return d.userReader.readValue(d.json);
    }

    @Benchmark public User user_early(Data d) {
        return d.navigator.user(d.json);
    }
}
