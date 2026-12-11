package org.sjf4j.testbench.node;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeWalker;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class ValueRawDuplicateBenchmark {
    @Param({"8", "1024"})
    public int size;

    @Param({"unique", "early", "late"})
    public String scenario;

    @Param({"number", "string", "codec", "optionalCodec", "object"})
    public String representation;

    private List<Object> values;

    @Setup
    public void setup() {
        values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            int n = i;
            if (("early".equals(scenario) && i == 1)
                    || ("late".equals(scenario) && i == size - 1)) n = 0;
            switch (representation) {
                case "number": values.add(1024 + n); break;
                case "string": values.add("value-" + n); break;
                case "codec": values.add(Instant.ofEpochSecond(n)); break;
                case "optionalCodec": values.add(Optional.of(Instant.ofEpochSecond(n))); break;
                case "object": values.add(Collections.singletonMap("n", n)); break;
                default: throw new IllegalArgumentException(representation);
            }
        }
        if (duplicates() == "unique".equals(scenario)) {
            throw new IllegalStateException("Invalid duplicate fixture");
        }
    }

    @Benchmark
    public boolean duplicates() {
        return NodeWalker.hasDuplicateInArray(values, NodeConfig.DEFAULT);
    }
}
