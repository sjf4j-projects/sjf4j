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
import org.sjf4j.JsonType;
import org.sjf4j.path.JsonPath;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Compares identical logical roots with and without transparent Optional layers. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class OptionalDirectBenchmark {
    @Param({"map", "jsonnode"})
    public String representation;

    @Param({"plain", "optional", "nested"})
    public String wrapper;

    private Object root;
    private JsonPath path;

    @Setup(Level.Trial)
    public void setup() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        String json = "{\"items\":[{\"name\":\"example\"}]}";
        root = "map".equals(representation) ? mapper.readValue(json, Map.class) : mapper.readTree(json);
        if ("optional".equals(wrapper)) root = Optional.of(root);
        else if ("nested".equals(wrapper)) root = Optional.of(Optional.of(root));
        path = JsonPath.parse("$.items[0].name");
        if (!path.contains(root) || JsonType.of(root) != JsonType.OBJECT) {
            throw new IllegalStateException("invalid Optional benchmark fixture");
        }
    }

    @Benchmark
    public JsonType shape() {
        return JsonType.of(root);
    }

    @Benchmark
    public Object direct() {
        return path.getNode(root);
    }
}
