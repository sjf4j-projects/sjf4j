package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.GetByPath;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** End-to-end JSON Pointer lookup versus generated streaming Get. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class JacksonAtBenchmark {
    private static final String NESTED = "$.departments[3].teams[2].members[5].profile";
    private static final String POINTER = "/departments/3/teams/2/members/5/profile";

    public interface NestedPaths {
        @GetByPath(NESTED + ".name") String name(@Input String json);
        @GetByPath(NESTED) StreamingNavigatorBenchmark.User user(@Input String json);
    }

    @CompiledNavigator(backend = Backend.JACKSON2)
    public interface Jackson2Nested extends NestedPaths {}

    @CompiledNavigator(backend = Backend.JACKSON3)
    public interface Jackson3Nested extends NestedPaths {}

    @State(Scope.Thread)
    public static class Data {
        @Param({"JACKSON2", "JACKSON3"})
        public String backend;
        @Param({"10", "100", "1024"})
        public int sizeKb;
        @Param({"head", "tail"})
        public String position;

        StreamingNavigatorBenchmark.Data fixture;
        String nestedJson;
        NestedPaths nested;
        com.fasterxml.jackson.databind.ObjectReader name2, user2, nestedName2, nestedUser2;
        tools.jackson.databind.ObjectReader name3, user3, nestedName3, nestedUser3;

        @Setup(Level.Trial)
        public void setup() throws Exception {
            fixture = new StreamingNavigatorBenchmark.Data();
            fixture.backend = backend;
            fixture.sizeKb = sizeKb;
            fixture.position = position;
            fixture.setup();
            nestedJson = nestedFixture(sizeKb, position);
            if (backend.equals("JACKSON2")) {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                name2 = mapper.readerFor(String.class).at("/users/2/name")
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                user2 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at("/users/2")
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nestedName2 = mapper.readerFor(String.class).at(POINTER + "/name")
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nestedUser2 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at(POINTER)
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nested = CompiledInstances.create(Jackson2Nested.class);
            } else {
                tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();
                name3 = mapper.readerFor(String.class).at("/users/2/name")
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                user3 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at("/users/2")
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nestedName3 = mapper.readerFor(String.class).at(POINTER + "/name")
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nestedUser3 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at(POINTER)
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                nested = CompiledInstances.create(Jackson3Nested.class);
            }
            JacksonAtBenchmark b = new JacksonAtBenchmark();
            if (!Objects.equals(b.name_at(this), b.name_early(this))
                    || !Objects.equals(b.user_at(this), b.user_early(this))
                    || !Objects.equals(b.name_early(this), b.nested_name_at(this))
                    || !Objects.equals(b.name_early(this), b.nested_name_early(this))
                    || !Objects.equals(b.user_early(this), b.nested_user_at(this))
                    || !Objects.equals(b.user_early(this), b.nested_user_early(this))) {
                throw new AssertionError("Jackson at / streaming result mismatch");
            }
        }
    }

    private static String nestedFixture(int sizeKb, String position) {
        String member = "{\"profile\":" + StreamingNavigatorBenchmark.Data.userJson(999, "unselected") + "}";
        String team = "{\"members\":[" + member + "]}";
        String department = "{\"teams\":[" + team + "]}";
        String target = "{\"profile\":" + StreamingNavigatorBenchmark.Data.userJson(2, "user-2") + "}";
        String targetTeam = "{\"members\":[" + (member + ",").repeat(5) + target + "," + member + "]}";
        String targetDepartment = "{\"teams\":[" + (team + ",").repeat(2) + targetTeam + "," + team + "]}";
        String departments = "[" + (department + ",").repeat(3) + targetDepartment + "," + department + "]";
        return StreamingNavigatorBenchmark.Data.rootJson("departments", departments, sizeKb, position);
    }

    @Benchmark
    public String name_at(Data d) throws Exception {
        return d.name2 != null ? d.name2.readValue(d.fixture.json) : d.name3.readValue(d.fixture.json);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User user_at(Data d) throws Exception {
        return d.user2 != null ? d.user2.readValue(d.fixture.json) : d.user3.readValue(d.fixture.json);
    }

    @Benchmark
    public String name_early(Data d) {
        return d.fixture.early.name(d.fixture.json);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User user_early(Data d) {
        return d.fixture.early.user(d.fixture.json);
    }

    @Benchmark
    public String nested_name_at(Data d) throws Exception {
        return d.nestedName2 != null ? d.nestedName2.readValue(d.nestedJson) : d.nestedName3.readValue(d.nestedJson);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User nested_user_at(Data d) throws Exception {
        return d.nestedUser2 != null ? d.nestedUser2.readValue(d.nestedJson) : d.nestedUser3.readValue(d.nestedJson);
    }

    @Benchmark
    public String nested_name_early(Data d) {
        return d.nested.name(d.nestedJson);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User nested_user_early(Data d) {
        return d.nested.user(d.nestedJson);
    }
}
