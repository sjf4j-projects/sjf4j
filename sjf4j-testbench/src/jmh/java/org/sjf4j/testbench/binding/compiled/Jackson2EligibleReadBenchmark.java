package org.sjf4j.testbench.binding.compiled;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.module.blackbird.BlackbirdModule;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Read;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Only native-eligible types; identical workloads for portable and native variants. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class Jackson2EligibleReadBenchmark {

    private static final String ORDERED = """
            {"id":839201,"count":0,"active":true,"name":"Alice","score":98.75,
            "boxed":null,"tags":["one",null,"雪"],"children":[{"id":7,"name":"Bill"},null,{"id":8,"name":"Cindy"}]}
            """;
    private static final String REVERSED = """
            {"children":[{"name":"Bill","id":7},null,{"name":"Cindy","id":8}],
            "tags":["one",null,"雪"],"boxed":null,"score":98.75,"name":"Alice","active":true,"count":0,"id":839201}
            """;

    private static final Jackson2Binder RUNTIME = new Jackson2Binder();
    private static final ObjectMapper NATIVE = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final ObjectMapper BLACKBIRD = new ObjectMapper()
            .registerModule(new BlackbirdModule())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final Binding COMPILED = CompiledInstances.create(Binding.class);
    private static final PortableBinding PORTABLE = CompiledInstances.create(PortableBinding.class);

    @Param({"ordered", "reversed"})
    public String order;
    @Param({"string", "bytes", "stream", "reader"})
    public String input;
    @Param({"compiled", "portable", "runtime", "native", "blackbird"})
    public String implementation;

    private String json;
    private byte[] bytes;
    private ReaderFunction read;

    @FunctionalInterface
    private interface ReaderFunction {
        Bean read() throws IOException;
    }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        json = order.equals("ordered") ? ORDERED : REVERSED;
        bytes = json.getBytes(StandardCharsets.UTF_8);
        if (implementation.equals("portable")) {
            read = switch (input) {
                case "string" -> () -> PORTABLE.string(json);
                case "bytes" -> () -> PORTABLE.bytes(bytes);
                case "stream" -> () -> PORTABLE.stream(new ByteArrayInputStream(bytes));
                case "reader" -> () -> PORTABLE.reader(new StringReader(json));
                default -> throw new IllegalArgumentException(input);
            };
        } else if (implementation.equals("compiled")) {
            read = switch (input) {
                case "string" -> () -> COMPILED.string(json);
                case "bytes" -> () -> COMPILED.bytes(bytes);
                case "stream" -> () -> COMPILED.stream(new ByteArrayInputStream(bytes));
                case "reader" -> () -> COMPILED.reader(new StringReader(json));
                default -> throw new IllegalArgumentException(input);
            };
        } else if (implementation.equals("runtime")) {
            read = switch (input) {
                case "string" -> () -> (Bean) RUNTIME.readNode(json, Bean.class);
                case "bytes" -> () -> (Bean) RUNTIME.readNode(bytes, Bean.class);
                case "stream" -> () -> (Bean) RUNTIME.readNode(new ByteArrayInputStream(bytes), Bean.class);
                case "reader" -> () -> (Bean) RUNTIME.readNode(new StringReader(json), Bean.class);
                default -> throw new IllegalArgumentException(input);
            };
        } else {
            ObjectMapper mapper = implementation.equals("native") ? NATIVE : BLACKBIRD;
            read = switch (input) {
                case "string" -> () -> mapper.readValue(json, Bean.class);
                case "bytes" -> () -> mapper.readValue(bytes, Bean.class);
                case "stream" -> () -> mapper.readValue(new ByteArrayInputStream(bytes), Bean.class);
                case "reader" -> () -> mapper.readValue(new StringReader(json), Bean.class);
                default -> throw new IllegalArgumentException(input);
            };
        }
        if (!NATIVE.valueToTree(NATIVE.readValue(ORDERED, Bean.class)).equals(NATIVE.valueToTree(read.read()))) {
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

    @CompiledBinder(backend = Backend.JACKSON2, implementation = Implementation.PORTABLE)
    public interface PortableBinding {
        @Read Bean string(String json) throws IOException;
        @Read Bean bytes(byte[] json) throws IOException;
        @Read Bean stream(InputStream json) throws IOException;
        @Read Bean reader(Reader json) throws IOException;
    }

    @CompiledBinder(backend = Backend.JACKSON2)
    public interface Binding {
        @Read Bean string(String json) throws IOException;
        @Read Bean bytes(byte[] json) throws IOException;
        @Read Bean stream(InputStream json) throws IOException;
        @Read Bean reader(Reader json) throws IOException;
    }
}
