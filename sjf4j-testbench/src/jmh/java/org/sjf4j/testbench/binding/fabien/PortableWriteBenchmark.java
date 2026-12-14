package org.sjf4j.testbench.binding.fabien;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Write;
import org.sjf4j.testbench.model.fabien.Users;

import java.util.concurrent.TimeUnit;

/** Same fixture and output contract for Native-first and Portable compiled writes. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class PortableWriteBenchmark {

    @Param({"jackson2", "jackson3", "fastjson2", "gson", "simple"})
    public String backend;

    @Param({"runtime", "compiled", "portable"})
    public String implementation;

    @Param({"1", "10", "100"})
    public int sizeKb;

    private Object value;
    private FabienBindings.Writer writer;

    @Setup(Level.Trial)
    public void setup() throws Exception {
        FabienFixtures.Fixture fixture = FabienFixtures.create(backend, "users", "pojo", sizeKb, 12345);
        value = fixture.value;
        if ("portable".equals(implementation)) {
            Writer portable;
            switch (backend) {
                case "jackson2": portable = CompiledInstances.create(Jackson2.class); break;
                case "jackson3": portable = CompiledInstances.create(Jackson3.class); break;
                case "fastjson2": portable = CompiledInstances.create(Fastjson2.class); break;
                case "gson": portable = CompiledInstances.create(Gson.class); break;
                case "simple": portable = CompiledInstances.create(Simple.class); break;
                default: throw new AssertionError(backend);
            }
            writer = node -> portable.write((Users) node);
        } else {
            writer = FabienBindings.writer(backend, implementation, "users", "pojo");
        }
        FabienFixtures.verifyOutput(backend + "/" + implementation + "/users/pojo",
                fixture, writer.write(value));
    }

    @Benchmark
    public byte[] write() throws Exception {
        return writer.write(value);
    }

    public interface Writer {
        @Write byte[] write(Users value);
    }

    @CompiledBinder(backend = Backend.JACKSON2, implementation = Implementation.PORTABLE)
    public interface Jackson2 extends Writer {}

    @CompiledBinder(backend = Backend.JACKSON3, implementation = Implementation.PORTABLE)
    public interface Jackson3 extends Writer {}

    @CompiledBinder(backend = Backend.FASTJSON2, implementation = Implementation.PORTABLE)
    public interface Fastjson2 extends Writer {}

    @CompiledBinder(backend = Backend.GSON, implementation = Implementation.PORTABLE)
    public interface Gson extends Writer {}

    @CompiledBinder(backend = Backend.SIMPLE, implementation = Implementation.PORTABLE)
    public interface Simple extends Writer {}
}
