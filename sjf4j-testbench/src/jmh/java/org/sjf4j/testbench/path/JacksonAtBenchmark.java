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
        com.fasterxml.jackson.databind.ObjectMapper jackson2;
        tools.jackson.databind.ObjectMapper jackson3;
        com.fasterxml.jackson.core.JsonPointer name2, user2;
        tools.jackson.core.JsonPointer name3, user3;

        @Setup(Level.Trial)
        public void setup() throws Exception {
            fixture = new StreamingNavigatorBenchmark.Data();
            fixture.backend = backend;
            fixture.sizeKb = sizeKb;
            fixture.position = position;
            fixture.setup();
            if (backend.equals("JACKSON2")) {
                jackson2 = new com.fasterxml.jackson.databind.ObjectMapper();
                name2 = com.fasterxml.jackson.core.JsonPointer.compile("/users/0/name");
                user2 = com.fasterxml.jackson.core.JsonPointer.compile("/users/0");
            } else {
                jackson3 = new tools.jackson.databind.ObjectMapper();
                name3 = tools.jackson.core.JsonPointer.compile("/users/0/name");
                user3 = tools.jackson.core.JsonPointer.compile("/users/0");
            }
            JacksonAtBenchmark b = new JacksonAtBenchmark();
            if (!Objects.equals(b.name_at(this), b.name_full(this))
                    || !Objects.equals(b.name_at(this), b.name_early(this))
                    || !Objects.equals(b.user_at(this), b.user_full(this))
                    || !Objects.equals(b.user_at(this), b.user_early(this))) {
                throw new AssertionError("Jackson at / streaming result mismatch");
            }
        }
    }

    @Benchmark
    public String name_at(Data d) throws Exception {
        return d.jackson2 != null
                ? d.jackson2.readTree(d.fixture.json).at(d.name2).textValue()
                : d.jackson3.readTree(d.fixture.json).at(d.name3).stringValue();
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User user_at(Data d) throws Exception {
        return d.jackson2 != null
                ? d.jackson2.treeToValue(d.jackson2.readTree(d.fixture.json).at(d.user2),
                        StreamingNavigatorBenchmark.User.class)
                : d.jackson3.treeToValue(d.jackson3.readTree(d.fixture.json).at(d.user3),
                        StreamingNavigatorBenchmark.User.class);
    }

    @Benchmark
    public String name_full(Data d) {
        return d.fixture.streaming.name(d.fixture.json);
    }

    @Benchmark
    public String name_early(Data d) {
        return d.fixture.early.name(d.fixture.json);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User user_full(Data d) {
        return d.fixture.streaming.user(d.fixture.json);
    }

    @Benchmark
    public StreamingNavigatorBenchmark.User user_early(Data d) {
        return d.fixture.early.user(d.fixture.json);
    }
}
