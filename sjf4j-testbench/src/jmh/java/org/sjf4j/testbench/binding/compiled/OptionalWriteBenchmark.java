package org.sjf4j.testbench.binding.compiled;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Write;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.binding.Binder;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Focused diagnostic for the logical-null check at dynamic omit-null boundaries. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Thread)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class OptionalWriteBenchmark {

    @Param({"jackson2", "jackson3", "fastjson2"})
    public String backend;

    @Param({"plain", "optional"})
    public String content;

    @Param({"runtime", "compiled"})
    public String implementation;

    private Map<String, Object> value;
    private Function<Map<String, Object>, byte[]> writer;

    @Setup(Level.Trial)
    public void setup() {
        value = new LinkedHashMap<>();
        for (int i = 0; i < 128; i++) {
            boolean empty = i % 4 == 0;
            Object item = "plain".equals(content)
                    ? (empty ? null : i)
                    : (empty ? Optional.of(OptionalInt.empty()) : OptionalInt.of(i));
            value.put("member" + i, item);
        }
        Binder<?, ?> runtime;
        Writer compiled;
        switch (backend) {
            case "jackson2":
                runtime = new Jackson2Binder(NodeConfig.OMIT_NULLS);
                compiled = CompiledInstances.create(Jackson2.class);
                break;
            case "jackson3":
                runtime = new Jackson3Binder(NodeConfig.OMIT_NULLS);
                compiled = CompiledInstances.create(Jackson3.class);
                break;
            case "fastjson2":
                runtime = new Fastjson2Binder(NodeConfig.OMIT_NULLS);
                compiled = CompiledInstances.create(Fastjson2.class);
                break;
            default:
                throw new AssertionError(backend);
        }
        Object expected = runtime.readNode(runtime.writeNodeAsBytes(value), Map.class);
        Object actual = runtime.readNode(compiled.write(value), Map.class);
        if (!expected.equals(actual)) throw new AssertionError("Compiled/Runtime null omission mismatch");
        writer = "runtime".equals(implementation) ? runtime::writeNodeAsBytes : compiled::write;
    }

    @Benchmark
    public byte[] write() {
        return writer.apply(value);
    }

    public interface Writer {
        @Write byte[] write(Map<String, Object> value);
    }

    @CompiledBinder(backend = Backend.JACKSON2, includeNulls = false)
    public interface Jackson2 extends Writer {}

    @CompiledBinder(backend = Backend.JACKSON3, includeNulls = false)
    public interface Jackson3 extends Writer {}

    @CompiledBinder(backend = Backend.FASTJSON2, includeNulls = false)
    public interface Fastjson2 extends Writer {}
}
