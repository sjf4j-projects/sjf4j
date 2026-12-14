package org.sjf4j.testbench.binding.compiled;
import org.sjf4j.annotation.Backend;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.*;
import org.sjf4j.annotation.node.*;
import org.sjf4j.binding.Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Ordinary statically known codec raw types: native cursor vs Portable and Runtime. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class ValueCodecEligibleReadBenchmark {
    @Param({"jackson2", "jackson3", "fastjson2"}) public String backend;
    @Param({"compiled", "portable", "runtime"}) public String implementation;
    @Param({"string", "bytes"}) public String input;
    @Param({"root", "envelope"}) public String workload;

    private ReaderFunction reader;
    @FunctionalInterface interface ReaderFunction { Object read() throws IOException; }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        boolean root = workload.equals("root");
        String json = root ? "\"token\"" :
                "{\"id\":7,\"text\":\"token\",\"count\":42,\"items\":[\"a\",null,\"b\"],\"after\":9}";
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        boolean utf8 = input.equals("bytes");
        if (implementation.equals("runtime")) {
            Binder<?, ?> binder = switch (backend) {
                case "jackson2" -> new Jackson2Binder();
                case "jackson3" -> new Jackson3Binder();
                case "fastjson2" -> new Fastjson2Binder();
                default -> throw new IllegalArgumentException(backend);
            };
            Class<?> type = root ? Text.class : Envelope.class;
            reader = utf8 ? () -> binder.readNode(bytes, type) : () -> binder.readNode(json, type);
        } else {
            boolean portable = implementation.equals("portable");
            Methods binder = switch (backend) {
                case "jackson2" -> portable ? CompiledInstances.create(J2Portable.class) : CompiledInstances.create(J2.class);
                case "jackson3" -> portable ? CompiledInstances.create(J3Portable.class) : CompiledInstances.create(J3.class);
                case "fastjson2" -> portable ? CompiledInstances.create(F2Portable.class) : CompiledInstances.create(F2.class);
                default -> throw new IllegalArgumentException(backend);
            };
            reader = root ? (utf8 ? () -> binder.text(bytes) : () -> binder.text(json))
                    : (utf8 ? () -> binder.envelope(bytes) : () -> binder.envelope(json));
        }
        Object actual = reader.read();
        if (root) {
            if (!(actual instanceof Text t) || !"token".equals(t.raw)) throw new IllegalStateException("root differs");
        } else if (!(actual instanceof Envelope e) || e.id != 7 || e.after != 9
                || !"token".equals(e.text.raw) || e.count.raw != 42L || e.items.size() != 3
                || !"a".equals(e.items.get(0).raw) || e.items.get(1) != null
                || !"b".equals(e.items.get(2).raw)) {
            throw new IllegalStateException("envelope differs");
        }
    }

    @Benchmark public Object read() throws IOException { return reader.read(); }

    @NodeValue public static class Text {
        public final String raw;
        public Text(String raw) { this.raw = raw; }
        @ValueToRaw public String encode() { return raw; }
        @RawToValue public static Text decode(String raw) { return new Text(raw); }
    }
    @NodeValue public static class Count {
        public final Long raw;
        public Count(Long raw) { this.raw = raw; }
        @ValueToRaw public Long encode() { return raw; }
        @RawToValue public static Count decode(Long raw) { return new Count(raw); }
    }
    public static class Envelope {
        public int id;
        public Text text;
        public Count count;
        public List<Text> items;
        public int after;
    }
    public interface Methods {
        @Read Text text(String json) throws IOException;
        @Read Text text(byte[] json) throws IOException;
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
