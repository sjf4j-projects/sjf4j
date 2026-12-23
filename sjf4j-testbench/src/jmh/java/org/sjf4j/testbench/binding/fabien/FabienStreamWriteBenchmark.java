package org.sjf4j.testbench.binding.fabien;

import org.openjdk.jmh.Main;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(3)
/**
 * Complete POJO/Map serialization to a ThreadLocal, reset caller-owned OutputStream.
 * Matches java-json-benchmark's reusable ByteArrayOutputStream lifecycle.
 */
public class FabienStreamWriteBenchmark {

    /** Run directly from IDEA; edit the defaults here for local experiments. */
    public static void main(String[] args) throws Exception {
        Main.main(args.length != 0 ? args : new String[]{
                FabienStreamWriteBenchmark.class.getName() + ".write",
                "-p", "backend=jackson3",
                "-p", "implementation=runtime,compiled,native,blackbird",
                "-p", "model=users,clients",
                "-p", "shape=pojo",
                "-p", "sizeKb=1",
                "-p", "seed=12345",
                "-f", "1", "-wi", "5", "-i", "5",
                "-w", "500ms", "-r", "500ms"
        });
    }

    @Param({"jackson3"})
    public String backend;

    @Param({"runtime", "compiled", "native", "blackbird"})
    public String implementation;

    @Param({"users", "clients"})
    public String model;

    @Param({"pojo", "map"})
    public String shape;

    @Param({"1", "10", "100"})
    public int sizeKb;

    @Param({"12345", "324", "43201"})
    public long seed;

    private static final ThreadLocal<ByteArrayOutputStream> OUTPUT =
            ThreadLocal.withInitial(ByteArrayOutputStream::new);

    private Object value;
    private FabienBindings.StreamWriter writer;

    @Setup(Level.Trial)
    public void setup() throws Exception {
        FabienFixtures.Fixture fixture =
                FabienFixtures.create(backend, model, shape, sizeKb, seed);
        value = fixture.value;
        writer = FabienBindings.jackson3StreamWriter(implementation, model, shape);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        writer.write(value, output);
        FabienFixtures.verifyOutput(backend + "/" + implementation + "/" + model + "/" + shape,
                fixture, output.toByteArray());
    }

    @Benchmark
    public ByteArrayOutputStream write() throws Exception {
        ByteArrayOutputStream output = OUTPUT.get();
        output.reset();
        writer.write(value, output);
        return output;
    }
}
