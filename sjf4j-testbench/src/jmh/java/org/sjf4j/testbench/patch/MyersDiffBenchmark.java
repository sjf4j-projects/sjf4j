package org.sjf4j.testbench.patch;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.sjf4j.Nodes;
import org.sjf4j.patch.DiffStrategy;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.Patches;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class MyersDiffBenchmark {
    @Benchmark
    public JsonPatch myers(PatchDiffBenchmark input) {
        return Patches.diff(input.source, input.target, DiffStrategy.MYERS);
    }

    /** Measure patch size outside the timed JMH workload and verify both results. */
    public static void main(String[] args) {
        System.out.println("| Shape | Workload | Size | Indexed ops | Myers ops | Indexed bytes | Myers bytes |");
        System.out.println("|---|---|---:|---:|---:|---:|---:|");
        for (String shape : new String[]{"array", "object"}) {
            for (String workload : new String[]{"equal", "insert", "delete", "replace", "disjoint"}) {
                for (int size : new int[]{32, 256}) {
                    PatchDiffBenchmark input = new PatchDiffBenchmark();
                    input.shape = shape;
                    input.workload = workload;
                    input.size = size;
                    input.setup();
                    JsonPatch indexed = Patches.diff(input.source, input.target, DiffStrategy.INDEXED);
                    JsonPatch myers = Patches.diff(input.source, input.target, DiffStrategy.MYERS);
                    if (!Nodes.equals(input.target, indexed.copyApply(input.source))
                            || !Nodes.equals(input.target, myers.copyApply(input.source))) {
                        throw new IllegalStateException("Diff fixture failed: " + shape + "/" + workload + "/" + size);
                    }
                    System.out.printf("| %s | %s | %d | %d | %d | %d | %d |%n",
                            shape, workload, size, indexed.size(), myers.size(),
                            indexed.toJson().getBytes(StandardCharsets.UTF_8).length,
                            myers.toJson().getBytes(StandardCharsets.UTF_8).length);
                }
            }
        }
    }
}
