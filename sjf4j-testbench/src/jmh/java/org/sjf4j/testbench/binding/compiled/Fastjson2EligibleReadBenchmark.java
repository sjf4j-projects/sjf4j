package org.sjf4j.testbench.binding.compiled;

import com.alibaba.fastjson2.JSON;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Read;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Identical input and model on the base (Hybrid) and head (Full Native). */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class Fastjson2EligibleReadBenchmark {

    private static final String ORDERED = """
            {"id":839201,"count":0,"active":true,"name":"Alice","score":98.75,
            "boxed":null,"tags":["one",null,"雪"],"children":[{"id":7,"name":"Bill"},null,{"id":8,"name":"Cindy"}]}
            """;
    private static final String REVERSED = """
            {"children":[{"name":"Bill","id":7},null,{"name":"Cindy","id":8}],
            "tags":["one",null,"雪"],"boxed":null,"score":98.75,"name":"Alice","active":true,"count":0,"id":839201}
            """;

    private static final Binding COMPILED = CompiledInstances.create(Binding.class);
    private static final PortableBinding PORTABLE = CompiledInstances.create(PortableBinding.class);

    @Param({"ordered", "reversed"})
    public String order;
    @Param({"string", "bytes"})
    public String input;
    @Param({"compiled", "portable", "native"})
    public String implementation;

    private ReaderFunction read;

    @FunctionalInterface
    private interface ReaderFunction {
        Bean read() throws IOException;
    }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String json = order.equals("ordered") ? ORDERED : REVERSED;
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        boolean utf8 = input.equals("bytes");
        read = switch (implementation) {
            case "compiled" -> utf8 ? () -> COMPILED.bytes(bytes) : () -> COMPILED.string(json);
            case "portable" -> utf8 ? () -> PORTABLE.bytes(bytes) : () -> PORTABLE.string(json);
            case "native" -> utf8 ? () -> JSON.parseObject(bytes, Bean.class) : () -> JSON.parseObject(json, Bean.class);
            default -> throw new IllegalArgumentException(implementation);
        };
        Bean result = read.read();
        if (result.id != 839201 || result.count != 0 || !result.active
                || !Objects.equals(result.name, "Alice") || result.score != 98.75 || result.boxed != null
                || result.tags.size() != 3 || result.tags.get(1) != null || !Objects.equals(result.tags.get(2), "雪")
                || result.children.size() != 3 || result.children.get(1) != null
                || result.children.get(0).id != 7 || !Objects.equals(result.children.get(2).name, "Cindy")) {
            throw new IllegalStateException(order + "/" + input + "/" + implementation + " differs");
        }
    }

    @Benchmark
    public Bean read() throws IOException {
        return read.read();
    }

    public static class Bean {
        public long id;
        public int count;
        public boolean active;
        public String name;
        public double score;
        public Integer boxed;
        public List<String> tags;
        public List<Child> children;
    }

    public static class Child {
        public int id;
        public String name;
    }

    @CompiledBinder(backend = Backend.FASTJSON2, implementation = Implementation.PORTABLE)
    public interface PortableBinding {
        @Read Bean string(String json) throws IOException;
        @Read Bean bytes(byte[] json) throws IOException;
    }

    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface Binding {
        @Read Bean string(String json) throws IOException;
        @Read Bean bytes(byte[] json) throws IOException;
    }
}
