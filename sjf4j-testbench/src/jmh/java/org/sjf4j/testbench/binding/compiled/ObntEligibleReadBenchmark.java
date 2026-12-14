package org.sjf4j.testbench.binding.compiled;
import org.sjf4j.annotation.Backend;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonArray;
import org.sjf4j.annotation.binding.*;
import org.sjf4j.binding.Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Native-first, Portable and Runtime reads of plain and extensible OBNT containers. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class ObntEligibleReadBenchmark {
    @Param({"jackson2", "jackson3", "fastjson2"}) public String backend;
    @Param({"compiled", "portable", "runtime"}) public String implementation;
    @Param({"object", "array", "static", "mixed", "dynamic", "envelope"}) public String workload;
    @Param({"string", "bytes"}) public String input;

    private ReaderFunction read;
    @FunctionalInterface
    interface ReaderFunction { Object read() throws IOException; }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String raw = "{\"name\":\"Ada\",\"count\":7,\"tags\":[\"a\",\"b\"],\"meta\":{\"active\":true,\"n\":12}}";
        String declared = "\"name\":\"Ada\",\"count\":7,\"tags\":[\"a\",\"b\"]";
        String extras = "\"meta\":{\"active\":true,\"n\":12},\"extra\":[1,2,null],\"note\":null";
        String json = switch (workload) {
            case "object" -> raw;
            case "array" -> "[" + raw + ",null," + raw + "]";
            case "static" -> "{" + declared + "}";
            case "mixed" -> "{" + declared + "," + extras + "}";
            case "dynamic" -> "{" + extras + "}";
            case "envelope" -> "{\"id\":12,\"obj\":" + raw + ",\"arr\":[" + raw + "],\"jojo\":{" + declared + "," + extras + "},\"after\":19}";
            default -> throw new IllegalArgumentException(workload);
        };
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        boolean utf8 = input.equals("bytes");
        if (implementation.equals("runtime")) {
            Binder<?, ?> binder = switch (backend) {
                case "jackson2" -> new Jackson2Binder();
                case "jackson3" -> new Jackson3Binder();
                case "fastjson2" -> new Fastjson2Binder();
                default -> throw new IllegalArgumentException(backend);
            };
            Class<?> type = switch (workload) {
                case "object" -> JsonObject.class;
                case "array" -> JsonArray.class;
                case "envelope" -> Envelope.class;
                default -> Dynamic.class;
            };
            read = utf8 ? () -> binder.readNode(bytes, type) : () -> binder.readNode(json, type);
        } else {
            boolean portable = implementation.equals("portable");
            Methods binder = switch (backend) {
                case "jackson2" -> portable ? CompiledInstances.create(J2Portable.class) : CompiledInstances.create(J2.class);
                case "jackson3" -> portable ? CompiledInstances.create(J3Portable.class) : CompiledInstances.create(J3.class);
                case "fastjson2" -> portable ? CompiledInstances.create(F2Portable.class) : CompiledInstances.create(F2.class);
                default -> throw new IllegalArgumentException(backend);
            };
            read = switch (workload) {
                case "object" -> utf8 ? () -> binder.object(bytes) : () -> binder.object(json);
                case "array" -> utf8 ? () -> binder.array(bytes) : () -> binder.array(json);
                case "envelope" -> utf8 ? () -> binder.envelope(bytes) : () -> binder.envelope(json);
                default -> utf8 ? () -> binder.jojo(bytes) : () -> binder.jojo(json);
            };
        }
        Object value = read.read();
        switch (workload) {
            case "object" -> {
                if (!(value instanceof JsonObject obj) || !obj.dynamicMembers().containsKey("meta"))
                    throw new IllegalStateException("object differs");
            }
            case "array" -> {
                if (!(value instanceof JsonArray arr) || arr.size() != 3)
                    throw new IllegalStateException("array differs");
            }
            case "envelope" -> {
                if (!(value instanceof Envelope e) || e.id != 12 || e.after != 19
                        || !e.obj.dynamicMembers().containsKey("meta") || e.arr.size() != 1)
                    throw new IllegalStateException("envelope differs");
                checkJojo(e.jojo, true, true);
            }
            default -> checkJojo((Dynamic) value, !workload.equals("dynamic"), !workload.equals("static"));
        }
    }

    private static void checkJojo(Dynamic jojo, boolean declared, boolean dynamic) {
        if (declared && (!"Ada".equals(jojo.name) || jojo.count != 7 || !List.of("a", "b").equals(jojo.tags)))
            throw new IllegalStateException("declared properties differ");
        if (dynamic && (!jojo.dynamicMembers().containsKey("meta")
                || !jojo.dynamicMembers().containsKey("extra") || !jojo.dynamicMembers().containsKey("note")))
            throw new IllegalStateException("dynamic properties differ");
        if (!dynamic && !jojo.dynamicMembers().isEmpty()) throw new IllegalStateException("unexpected dynamic properties");
    }

    @Benchmark public Object read() throws IOException { return read.read(); }

    public static class Dynamic extends JsonObject {
        public String name;
        public int count;
        public List<String> tags;
    }

    public static class Envelope {
        public long id;
        public JsonObject obj;
        public JsonArray arr;
        public Dynamic jojo;
        public int after;
    }

    public interface Methods {
        @Read JsonObject object(String json) throws IOException;
        @Read JsonObject object(byte[] json) throws IOException;
        @Read JsonArray array(String json) throws IOException;
        @Read JsonArray array(byte[] json) throws IOException;
        @Read Dynamic jojo(String json) throws IOException;
        @Read Dynamic jojo(byte[] json) throws IOException;
        @Read Envelope envelope(String json) throws IOException;
        @Read Envelope envelope(byte[] json) throws IOException;
    }
    @CompiledBinder(backend = Backend.JACKSON2) public interface J2 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON2, implementation = Implementation.PORTABLE) public interface J2Portable extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3) public interface J3 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3, implementation = Implementation.PORTABLE) public interface J3Portable extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2) public interface F2 extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2, implementation = Implementation.PORTABLE) public interface F2Portable extends Methods {}
}
