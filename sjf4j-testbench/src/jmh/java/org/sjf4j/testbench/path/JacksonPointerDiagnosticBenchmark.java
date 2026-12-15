package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.JsonType;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingParser;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Diagnostic only: isolate nested Pointer traversal shape and prepared name
 * matching. The manual probes use the same logical parser and terminal read.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class JacksonPointerDiagnosticBenchmark {
    @State(Scope.Thread)
    public static class Data {
        @Param({"10", "1024"})
        public int sizeKb;
        @Param({"head", "tail"})
        public String position;

        JacksonAtBenchmark.Data fixture;
        final Jackson2Binder binder = new Jackson2Binder();

        @Setup(Level.Trial)
        public void setup() throws Exception {
            fixture = new JacksonAtBenchmark.Data();
            fixture.sizeKb = sizeKb;
            fixture.position = position;
            fixture.setup();
            JacksonPointerDiagnosticBenchmark b = new JacksonPointerDiagnosticBenchmark();
            if (!"user-2".equals(b.generated(this))
                    || !"user-2".equals(b.flat_string(this))
                    || !"user-2".equals(b.flat_matcher(this))) {
                throw new AssertionError("nested Pointer diagnostic mismatch");
            }
        }
    }

    private static final NameMatcher DEPARTMENTS = new Jackson2NameMatcher("departments");
    private static final NameMatcher THREE = new Jackson2NameMatcher("3");
    private static final NameMatcher TEAMS = new Jackson2NameMatcher("teams");
    private static final NameMatcher TWO = new Jackson2NameMatcher("2");
    private static final NameMatcher MEMBERS = new Jackson2NameMatcher("members");
    private static final NameMatcher FIVE = new Jackson2NameMatcher("5");
    private static final NameMatcher PROFILE = new Jackson2NameMatcher("profile");
    private static final NameMatcher NAME = new Jackson2NameMatcher("name");

    @Benchmark
    public String generated(Data d) {
        return d.fixture.navigator.nestedName(d.fixture.nestedJson);
    }

    @Benchmark
    public String flat_string(Data d) throws IOException {
        return read(d, false);
    }

    @Benchmark
    public String flat_matcher(Data d) throws IOException {
        return read(d, true);
    }

    private static String read(Data d, boolean prepared) throws IOException {
        try (StreamingParser p = d.binder.createParser(d.fixture.nestedJson)) {
            p.beginDocument();
            if (!seek(p, "departments", -1, prepared ? DEPARTMENTS : null)
                    || !seek(p, "3", 3, prepared ? THREE : null)
                    || !seek(p, "teams", -1, prepared ? TEAMS : null)
                    || !seek(p, "2", 2, prepared ? TWO : null)
                    || !seek(p, "members", -1, prepared ? MEMBERS : null)
                    || !seek(p, "5", 5, prepared ? FIVE : null)
                    || !seek(p, "profile", -1, prepared ? PROFILE : null)
                    || !seek(p, "name", -1, prepared ? NAME : null)) {
                return null;
            }
            return p.readString();
        }
    }

    private static boolean seek(StreamingParser p, String key, int index,
                                NameMatcher matcher) throws IOException {
        JsonType shape = p.peek();
        if (shape == JsonType.OBJECT) {
            p.beginObject();
            if (matcher == null) {
                String name;
                while ((name = p.nextName()) != null) {
                    if (key.equals(name)) return true;
                    p.skip();
                }
            } else {
                int match;
                while ((match = p.nextNameMatch(matcher, 0)) != NameMatcher.OBJECT_END) {
                    if (match == 0) return true;
                    p.skip();
                }
            }
        } else if (index >= 0 && shape == JsonType.ARRAY) {
            p.beginArray();
            while (p.nextElement()) {
                if (index-- == 0) return true;
                p.skip();
            }
        } else {
            p.skip();
        }
        return false;
    }
}
