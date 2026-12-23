package org.sjf4j.testbench.binding.fabien;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Write;
import org.sjf4j.testbench.model.fabien.FabienDataGenerator;
import org.sjf4j.testbench.model.fabien.Users;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/** Users POJO serialization into a reusable stream, as in java-json-benchmark. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
public class FabienStreamWriteBenchmark {
    @Param("10")
    public int sizeKb;

    @Param("12345")
    public long seed;

    @Param("full")
    public String fixture;

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final JsonMapper sortedMapper = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();
    private final JsonMapper unsortedMapper = JsonMapper.builder()
            .disable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .build();
    private final Jackson3Binder binder = CompiledInstances.create(Jackson3Binder.class);
    private final Jackson3PortableBinder portableBinder = CompiledInstances.create(Jackson3PortableBinder.class);
    private Users value;

    @Setup
    public void setup() throws IOException {
        value = FabienDataGenerator.users(Math.multiplyExact(sizeKb, 1000), seed);
        switch (fixture) {
            case "full" -> {}
            case "noTags" -> value.getUsers().forEach(user -> user.getTags().clear());
            case "noFriends" -> value.getUsers().forEach(user -> user.getFriends().clear());
            default -> throw new IllegalArgumentException("Unknown Users fixture: " + fixture);
        }
        byte[] sorted = jacksonNativeSorted().toByteArray();
        byte[] unsorted = jacksonNativeUnsorted().toByteArray();
        byte[] compiled = sjf4jCompiled().toByteArray();
        byte[] portable = sjf4jCompiledPortable().toByteArray();
        var expected = unsortedMapper.readTree(unsorted);
        if (!expected.equals(unsortedMapper.readTree(sorted))
                || !expected.equals(unsortedMapper.readTree(compiled))
                || !expected.equals(unsortedMapper.readTree(portable))) {
            throw new IllegalStateException("Jackson3 and SJF4J did not write equivalent Users JSON");
        }
        System.out.printf("Jackson %s; Users JSON bytes: sorted=%d, unsorted=%d, compiled=%d, portable=%d%n",
                unsortedMapper.version(), sorted.length, unsorted.length, compiled.length, portable.length);
    }

    @Benchmark
    public ByteArrayOutputStream jacksonNativeSorted() {
        output.reset();
        sortedMapper.writeValue(output, value);
        return output;
    }

    @Benchmark
    public ByteArrayOutputStream jacksonNativeUnsorted() {
        output.reset();
        unsortedMapper.writeValue(output, value);
        return output;
    }

    @Benchmark
    public ByteArrayOutputStream sjf4jCompiled() throws IOException {
        output.reset();
        binder.write(value, output);
        return output;
    }

    @Benchmark
    public ByteArrayOutputStream sjf4jCompiledPortable() throws IOException {
        output.reset();
        portableBinder.write(value, output);
        return output;
    }

    @CompiledBinder(backend = Backend.JACKSON3)
    public interface Jackson3Binder {
        @Write
        void write(Users value, OutputStream output) throws IOException;
    }

    @CompiledBinder(backend = Backend.JACKSON3, implementation = Implementation.PORTABLE)
    public interface Jackson3PortableBinder extends Jackson3Binder {
    }
}
