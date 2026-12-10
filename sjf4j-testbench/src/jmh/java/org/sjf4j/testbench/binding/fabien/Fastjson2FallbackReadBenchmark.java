package org.sjf4j.testbench.binding.fabien;

import com.alibaba.fastjson2.JSON;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Read;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.testbench.model.fabien.Clients;
import org.sjf4j.testbench.model.fabien.Users;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Same-fixture diagnostic for removing Fastjson2 hybrid reads.
 * Users is the eligible native control; Clients and Mixed require fallback.
 * Not a Full baseline workload.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class Fastjson2FallbackReadBenchmark {

    @Param({"users", "clients", "mixed"})
    public String model;
    @Param({"1", "100"})
    public int sizeKb;
    @Param({"native", "runtime", "compiled", "portable"})
    public String implementation;

    private byte[] input;
    private FabienBindings.Reader reader;

    @Setup(Level.Trial)
    public void setup() throws Exception {
        Portable portable = CompiledInstances.create(Portable.class);
        FabienFixtures.Fixture fixture = FabienFixtures.create("fastjson2",
                "mixed".equals(model) ? "users" : model, "pojo", sizeKb, 12345);
        Object expected = fixture.value;
        input = fixture.input;
        if ("mixed".equals(model)) {
            Mixed value = new Mixed();
            value.users = (Users) expected;
            value.extra = Map.of("source", "diagnostic", "values", List.of(1, 2, 3));
            Fastjson2Binder runtime = new Fastjson2Binder();
            input = runtime.writeNodeAsBytes(value);
            expected = value;
            reader = switch (implementation) {
                case "native" -> bytes -> JSON.parseObject(bytes, Mixed.class);
                case "runtime" -> bytes -> runtime.readNode(bytes, Mixed.class);
                case "compiled" -> CompiledInstances.create(DefaultMixed.class)::read;
                case "portable" -> portable::readMixed;
                default -> throw new IllegalArgumentException(implementation);
            };
        } else if ("portable".equals(implementation)) {
            reader = "users".equals(model) ? portable::readUsers : portable::readClients;
        } else {
            reader = FabienBindings.reader("fastjson2", implementation, model, "pojo");
        }
        FabienFixtures.verify(model + "/" + implementation, expected, reader.read(input));
    }

    @Benchmark
    public Object read() throws Exception {
        return reader.read(input);
    }

    public static class Mixed {
        public Users users;
        public Map<String, Object> extra;
    }

    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface DefaultMixed {
        @Read Mixed read(byte[] input);
    }

    @CompiledBinder(backend = Backend.FASTJSON2, implementation = Implementation.PORTABLE)
    public interface Portable {
        @Read Users readUsers(byte[] input);
        @Read Clients readClients(byte[] input);
        @Read Mixed readMixed(byte[] input);
    }
}
