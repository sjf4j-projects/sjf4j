package org.sjf4j.testbench.binding.compiled;
import org.sjf4j.annotation.Backend;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.*;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.binding.Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Compare eligible OneOf plans with the explicit Portable implementation. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class OneOfEligibleReadBenchmark {
    @Param({"jackson2", "jackson3", "fastjson2"})
    public String backend;
    @Param({"compiled", "portable", "runtime"})
    public String implementation;
    @Param({"keyRoot", "keyEnvelope", "shapeEnvelope"})
    public String workload;
    @Param({"string", "bytes"})
    public String input;
    @Param({"first", "last"})
    public String order;

    private ReaderFunction read;
    @FunctionalInterface
    interface ReaderFunction { Object read() throws IOException; }

    @Setup(Level.Trial)
    public void setup() throws IOException {
        String fields = "\"name\":\"Rex\",\"age\":7,\"detail\":{\"city\":\"Seattle\",\"zip\":\"98101\"}";
        String pet = order.equals("first") ? "{\"kind\":\"dog\"," + fields + "}" : "{" + fields + ",\"kind\":\"dog\"}";
        String json = workload.equals("keyRoot") ? pet
                : "{\"id\":12,\"tags\":[\"a\",\"b\"],\"pet\":" + pet + ",\"after\":19}";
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
                case "keyRoot" -> Keyed.class;
                case "keyEnvelope" -> KeyEnvelope.class;
                case "shapeEnvelope" -> ShapeEnvelope.class;
                default -> throw new IllegalArgumentException(workload);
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
                case "keyRoot" -> utf8 ? () -> binder.key(bytes) : () -> binder.key(json);
                case "keyEnvelope" -> utf8 ? () -> binder.keyEnvelope(bytes) : () -> binder.keyEnvelope(json);
                case "shapeEnvelope" -> utf8 ? () -> binder.shapeEnvelope(bytes) : () -> binder.shapeEnvelope(json);
                default -> throw new IllegalArgumentException(workload);
            };
        }
        Object actual = read.read();
        Object dog = actual;
        if (actual instanceof KeyEnvelope e) {
            if (e.id != 12 || e.after != 19 || !List.of("a", "b").equals(e.tags)) throw new IllegalStateException("key envelope differs");
            dog = e.pet;
        } else if (actual instanceof ShapeEnvelope e) {
            if (e.id != 12 || e.after != 19 || !List.of("a", "b").equals(e.tags)) throw new IllegalStateException("shape envelope differs");
            dog = e.pet;
        }
        if (!(dog instanceof Dog d) || d.age != 7 || !"Rex".equals(d.name)
                || d.detail == null || !"Seattle".equals(d.detail.city) || !"98101".equals(d.detail.zip)) {
            throw new IllegalStateException(backend + "/" + implementation + "/" + workload + " differs");
        }
    }

    @Benchmark
    public Object read() throws IOException { return read.read(); }

    @OneOf(discriminatorKey = "kind", cases = {@OneOfCase(type = Dog.class, when = "dog"), @OneOfCase(type = Cat.class, when = "cat")})
    public interface Keyed {}
    @OneOf(cases = {@OneOfCase(type = Dog.class), @OneOfCase(type = Text.class)})
    public interface Shape {}
    public static class Dog implements Keyed, Shape { public String name; public int age; public Detail detail; }
    public static class Cat implements Keyed { public int lives; }
    public enum Text implements Shape { HELLO }
    public static class Detail { public String city; public String zip; }
    public static class KeyEnvelope { public long id; public List<String> tags; public Keyed pet; public int after; }
    public static class ShapeEnvelope { public long id; public List<String> tags; public Shape pet; public int after; }

    public interface Methods {
        @Read Keyed key(String json) throws IOException;
        @Read Keyed key(byte[] json) throws IOException;
        @Read KeyEnvelope keyEnvelope(String json) throws IOException;
        @Read KeyEnvelope keyEnvelope(byte[] json) throws IOException;
        @Read ShapeEnvelope shapeEnvelope(String json) throws IOException;
        @Read ShapeEnvelope shapeEnvelope(byte[] json) throws IOException;
    }
    @CompiledBinder(backend = Backend.JACKSON2) public interface J2 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON2, implementation = Implementation.PORTABLE) public interface J2Portable extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3) public interface J3 extends Methods {}
    @CompiledBinder(backend = Backend.JACKSON3, implementation = Implementation.PORTABLE) public interface J3Portable extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2) public interface F2 extends Methods {}
    @CompiledBinder(backend = Backend.FASTJSON2, implementation = Implementation.PORTABLE) public interface F2Portable extends Methods {}
}
