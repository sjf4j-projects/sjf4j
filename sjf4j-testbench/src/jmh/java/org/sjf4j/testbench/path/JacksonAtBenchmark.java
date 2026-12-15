package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;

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
    @State(Scope.Thread)
    public static class Data {
        @Param({"JACKSON2", "JACKSON3"})
        public String backend;
        @Param({"10", "100", "1024"})
        public int sizeKb;
        @Param({"head", "tail"})
        public String position;

        StreamingNavigatorBenchmark.Data fixture;
        com.fasterxml.jackson.databind.ObjectReader name2, user2;
        tools.jackson.databind.ObjectReader name3, user3;

        @Setup(Level.Trial)
        public void setup() throws Exception {
            fixture = new StreamingNavigatorBenchmark.Data();
            fixture.backend = backend;
            fixture.sizeKb = sizeKb;
            fixture.position = position;
            fixture.setup();
            if (backend.equals("JACKSON2")) {
                com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
                name2 = mapper.readerFor(String.class).at("/users/0/name")
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                user2 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at("/users/0")
                        .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            } else {
                tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();
                name3 = mapper.readerFor(String.class).at("/users/0/name")
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
                user3 = mapper.readerFor(StreamingNavigatorBenchmark.User.class).at("/users/0")
                        .without(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            }
            JacksonAtBenchmark b = new JacksonAtBenchmark();
            if (!Objects.equals(b.name_at(this), b.name_early(this))
                    || !Objects.equals(b.user_at(this), b.user_early(this))) {
                throw new AssertionError("Jackson at / streaming result mismatch");
            }
        }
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
}
