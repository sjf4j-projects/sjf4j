package org.sjf4j.testbench.path;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.GetByPath;
import org.sjf4j.testbench.path.StreamingNavigatorBackends.User;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** End-to-end JSON Pointer Get: tree lookup, filtered reader and generated streaming navigation. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
@Threads(1)
public class StreamingGetBenchmark {
    private static final String SIMPLE = "/users/2";
    private static final String NESTED = "/departments/3/teams/2/members/5/profile";

    @CompiledNavigator(backend = Backend.JACKSON2)
    public interface Paths {
        @GetByPath(SIMPLE + "/name") String name(@Input String json);
        @GetByPath(SIMPLE) User user(@Input String json);
        @GetByPath(NESTED + "/name") String nestedName(@Input String json);
        @GetByPath(NESTED) User nestedUser(@Input String json);
    }

    @State(Scope.Thread)
    public static class Data {
        @Param({"10", "1024"})
        public int sizeKb;
        @Param({"head", "tail"})
        public String position;

        String json, nestedJson;
        Paths navigator;
        ObjectMapper mapper;
        ObjectReader name, user, nestedName, nestedUser;
        JsonPointer namePointer, userPointer, nestedNamePointer, nestedUserPointer;

        @Setup(Level.Trial)
        public void setup() throws Exception {
            StreamingNavigatorBackends.Data fixture = new StreamingNavigatorBackends.Data();
            fixture.backend = "JACKSON2";
            fixture.sizeKb = sizeKb;
            fixture.position = position;
            fixture.setup();
            json = fixture.json;
            nestedJson = nestedFixture(sizeKb, position);
            mapper = new ObjectMapper();
            namePointer = JsonPointer.compile(SIMPLE + "/name");
            userPointer = JsonPointer.compile(SIMPLE);
            nestedNamePointer = JsonPointer.compile(NESTED + "/name");
            nestedUserPointer = JsonPointer.compile(NESTED);
            name = mapper.readerFor(String.class).at(namePointer)
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            user = mapper.readerFor(User.class).at(userPointer)
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            nestedName = mapper.readerFor(String.class).at(nestedNamePointer)
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            nestedUser = mapper.readerFor(User.class).at(nestedUserPointer)
                    .without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            navigator = CompiledInstances.create(Paths.class);

            StreamingGetBenchmark b = new StreamingGetBenchmark();
            User expectedUser = new User(2, "user-2", List.of("alpha", "beta", "gamma"));
            String expectedName = expectedUser.name();
            for (String actual : new String[]{b.name_tree(this), b.name_at(this), b.name_early(this),
                    b.nested_name_tree(this), b.nested_name_at(this), b.nested_name_early(this)}) {
                if (!Objects.equals(expectedName, actual)) throw new AssertionError("name mismatch: " + actual);
            }
            for (User actual : new User[]{b.user_tree(this), b.user_at(this), b.user_early(this),
                    b.nested_user_tree(this), b.nested_user_at(this), b.nested_user_early(this)}) {
                if (!Objects.equals(expectedUser, actual)) throw new AssertionError("user mismatch: " + actual);
            }
        }
    }

    private static String nestedFixture(int sizeKb, String position) {
        String member = "{\"profile\":" + StreamingNavigatorBackends.Data.userJson(999, "unselected") + "}";
        String team = "{\"members\":[" + member + "]}";
        String department = "{\"teams\":[" + team + "]}";
        String target = "{\"profile\":" + StreamingNavigatorBackends.Data.userJson(2, "user-2") + "}";
        String targetTeam = "{\"members\":[" + (member + ",").repeat(5) + target + "," + member + "]}";
        String targetDepartment = "{\"teams\":[" + (team + ",").repeat(2) + targetTeam + "," + team + "]}";
        String departments = "[" + (department + ",").repeat(3) + targetDepartment + "," + department + "]";
        return StreamingNavigatorBackends.Data.rootJson("departments", departments, sizeKb, position);
    }

    @Benchmark public String name_tree(Data d) throws Exception {
        return d.mapper.readTree(d.json).at(d.namePointer).textValue();
    }

    @Benchmark public User user_tree(Data d) throws Exception {
        return d.mapper.treeToValue(d.mapper.readTree(d.json).at(d.userPointer), User.class);
    }

    @Benchmark public String nested_name_tree(Data d) throws Exception {
        return d.mapper.readTree(d.nestedJson).at(d.nestedNamePointer).textValue();
    }

    @Benchmark public User nested_user_tree(Data d) throws Exception {
        return d.mapper.treeToValue(d.mapper.readTree(d.nestedJson).at(d.nestedUserPointer), User.class);
    }

    @Benchmark public String name_at(Data d) throws Exception {
        return d.name.readValue(d.json);
    }

    @Benchmark public User user_at(Data d) throws Exception {
        return d.user.readValue(d.json);
    }

    @Benchmark public String name_early(Data d) {
        return d.navigator.name(d.json);
    }

    @Benchmark public User user_early(Data d) {
        return d.navigator.user(d.json);
    }

    @Benchmark public String nested_name_at(Data d) throws Exception {
        return d.nestedName.readValue(d.nestedJson);
    }

    @Benchmark public User nested_user_at(Data d) throws Exception {
        return d.nestedUser.readValue(d.nestedJson);
    }

    @Benchmark public String nested_name_early(Data d) {
        return d.navigator.nestedName(d.nestedJson);
    }

    @Benchmark public User nested_user_early(Data d) {
        return d.navigator.nestedUser(d.nestedJson);
    }
}
