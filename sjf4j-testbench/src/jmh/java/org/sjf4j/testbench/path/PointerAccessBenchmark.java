package org.sjf4j.testbench.path;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.spi.json.JacksonJsonNodeJsonProvider;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Precompiled numeric Pointer tokens compared with equivalent direct JSONPath queries. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class PointerAccessBenchmark {
    @Param({"map", "jsonnode"})
    public String representation;

    @Param({"plain", "nested"})
    public String wrapper;

    @Param({"object", "array"})
    public String token;

    private Object root;
    private Object plain;
    private JsonPointer pointer;
    private JsonPath path;
    private com.jayway.jsonpath.JsonPath jayway;
    private Configuration configuration;

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String json = "{\"0\":{\"01\":\"value\"},\"items\":[{\"name\":\"value\"}]}";
        ObjectMapper mapper = new ObjectMapper();
        boolean nativeNode = "jsonnode".equals(representation);
        plain = nativeNode ? mapper.readTree(json) : mapper.readValue(json, Map.class);
        root = "nested".equals(wrapper) ? Optional.of(Optional.of(plain)) : plain;
        boolean object = "object".equals(token);
        String expression = object ? "$['0']['01']" : "$.items[0].name";
        pointer = JsonPointer.parse(object ? "/0/01" : "/items/0/name");
        path = JsonPath.parse(expression);
        jayway = com.jayway.jsonpath.JsonPath.compile(expression);
        configuration = nativeNode
                ? Configuration.builder().jsonProvider(new JacksonJsonNodeJsonProvider()).build()
                : Configuration.defaultConfiguration();
        Object expected = path.getNode(root);
        if (expected == null || !Objects.equals(expected, pointer.getNode(root))
                || !Objects.equals(expected, jayway.read(plain, configuration))) {
            throw new IllegalStateException("non-equivalent pointer benchmark: " + representation + "/" + token);
        }
    }

    @Benchmark
    public Object pointer() {
        return pointer.getNode(root);
    }

    @Benchmark
    public Object path() {
        return path.getNode(root);
    }

    /** Unwrapped third-party control; Jayway does not navigate JDK Optional roots. */
    @Benchmark
    public Object jayway() {
        return jayway.read(plain, configuration);
    }
}
