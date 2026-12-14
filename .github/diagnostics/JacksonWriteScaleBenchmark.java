package org.sjf4j.testbench.binding.fabien;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Implementation;
import org.sjf4j.annotation.binding.Write;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.binding.Binder;
import org.sjf4j.testbench.model.fabien.FabienDataGenerator;
import org.sjf4j.testbench.model.fabien.Users;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Temporary diagnostic: original byte[] entry points, fixed workload scaling, and sink-only output. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(1)
public class JacksonWriteScaleBenchmark {
    @Param({"jackson2", "jackson3"})
    public String backend;
    @Param({"runtime", "compiled", "portable"})
    public String implementation;
    @Param({"10", "100"})
    public int sizeKb;
    @Param({"original", "scaled"})
    public String fixtureKind;

    private Users value;
    private FabienBindings.Writer bytesWriter;
    private SinkWriter sinkWriter;
    private final CountingSink sink = new CountingSink();

    @Setup(Level.Trial)
    public void setup() throws Exception {
        FabienFixtures.Fixture original = FabienFixtures.create(backend, "users", "pojo", sizeKb, 12345);
        if ("scaled".equals(fixtureKind) && sizeKb != 10) {
            // Fresh independent objects; exactly the same composition and values
            // as the 10KB fixture, repeated ten times.
            value = new Users();
            List<Users.User> users = new ArrayList<>();
            for (int i = 0; i < sizeKb / 10; i++) {
                users.addAll(FabienDataGenerator.users(10000, 12345).getUsers());
            }
            value.setUsers(users);
        } else {
            value = (Users) original.value;
        }
        if ("portable".equals(implementation)) {
            PortableWriteBenchmark.Writer portable = "jackson2".equals(backend)
                    ? CompiledInstances.create(PortableWriteBenchmark.Jackson2.class)
                    : CompiledInstances.create(PortableWriteBenchmark.Jackson3.class);
            bytesWriter = node -> portable.write((Users) node);
            sinkWriter = "jackson2".equals(backend)
                    ? CompiledInstances.create(Jackson2Portable.class)
                    : CompiledInstances.create(Jackson3Portable.class);
        } else {
            bytesWriter = FabienBindings.writer(backend, implementation, "users", "pojo");
            if ("runtime".equals(implementation)) {
                Binder<?, ?> binder = "jackson2".equals(backend) ? new Jackson2Binder() : new Jackson3Binder();
                sinkWriter = (node, out) -> binder.writeNode(out, node);
            } else {
                sinkWriter = "jackson2".equals(backend)
                        ? CompiledInstances.create(Jackson2Native.class)
                        : CompiledInstances.create(Jackson3Native.class);
            }
        }
        byte[] encoded = bytesWriter.write(value);
        FabienFixtures.Fixture fixture = new FabienFixtures.Fixture(encoded, value, backend);
        FabienFixtures.verifyOutput("scale/bytes/" + backend + "/" + implementation, fixture, encoded);
        ByteArrayOutputStream check = new ByteArrayOutputStream();
        sinkWriter.write(value, check);
        FabienFixtures.verifyOutput("scale/sink/" + backend + "/" + implementation, fixture, check.toByteArray());
        if (!Arrays.equals(encoded, check.toByteArray())) {
            throw new AssertionError("bytes and sink output differ");
        }
        int friends = 0, tags = 0;
        for (Users.User u : value.getUsers()) {
            friends += u.getFriends().size();
            tags += u.getTags().size();
        }
        List<String> order = new ArrayList<>();
        Iterator<String> names = new ObjectMapper().readTree(encoded).path("users").get(0).fieldNames();
        names.forEachRemaining(order::add);
        System.out.printf("SCALE_FIXTURE backend=%s impl=%s fixture=%s nominalKB=%d actualBytes=%d users=%d friends=%d tags=%d order=%s%n",
                backend, implementation, fixtureKind, sizeKb, encoded.length, value.getUsers().size(), friends, tags, order);
    }

    @Benchmark
    public byte[] writeBytes() throws Exception {
        return bytesWriter.write(value);
    }

    @Benchmark
    public int writeSink() throws Exception {
        sink.count = 0;
        sinkWriter.write(value, sink);
        return sink.count;
    }

    private static final class CountingSink extends OutputStream {
        int count;
        @Override public void write(int b) { count++; }
        @Override public void write(byte[] b, int off, int len) { count += len; }
    }

    public interface SinkWriter {
        @Write void write(Users value, OutputStream output);
    }
    @CompiledBinder(backend = Backend.JACKSON2)
    public interface Jackson2Native extends SinkWriter {}
    @CompiledBinder(backend = Backend.JACKSON3)
    public interface Jackson3Native extends SinkWriter {}
    @CompiledBinder(backend = Backend.JACKSON2, implementation = Implementation.PORTABLE)
    public interface Jackson2Portable extends SinkWriter {}
    @CompiledBinder(backend = Backend.JACKSON3, implementation = Implementation.PORTABLE)
    public interface Jackson3Portable extends SinkWriter {}
}
