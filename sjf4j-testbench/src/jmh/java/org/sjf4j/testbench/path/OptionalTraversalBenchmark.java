package org.sjf4j.testbench.path;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.sjf4j.path.JsonPath;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Multi-node traversal through identical plain and Optional-wrapped roots. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class OptionalTraversalBenchmark {
    @Param({"map", "jsonnode"})
    public String representation;

    @Param({"plain", "nested"})
    public String wrapper;

    @Param({"wildcard", "filter", "slice", "union", "descendant"})
    public String operation;

    private Object root;
    private JsonPath path;

    @Setup(Level.Trial)
    public void setup() throws IOException {
        StringBuilder json = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 16; i++) {
            if (i != 0) json.append(',');
            json.append("{\"a\":").append(i).append('}');
        }
        json.append("]}");
        ObjectMapper mapper = new ObjectMapper();
        root = "map".equals(representation) ? mapper.readValue(json.toString(), Map.class) : mapper.readTree(json.toString());
        if ("nested".equals(wrapper)) root = Optional.of(Optional.of(root));

        int expected;
        switch (operation) {
            case "wildcard": path = JsonPath.parse("$.items[*].a"); expected = 16; break;
            case "filter": path = JsonPath.parse("$.items[?(@.a > 7)].a"); expected = 8; break;
            case "slice": path = JsonPath.parse("$.items[::2].a"); expected = 8; break;
            case "union": path = JsonPath.parse("$.items[7,0,7].a"); expected = 3; break;
            case "descendant": path = JsonPath.parse("$..a"); expected = 16; break;
            default: throw new IllegalStateException(operation);
        }
        if (path.find(root, Object.class).size() != expected) {
            throw new IllegalStateException("invalid traversal benchmark fixture: " + operation);
        }
    }

    @Benchmark
    public List<Object> query() {
        return path.find(root, Object.class);
    }
}
