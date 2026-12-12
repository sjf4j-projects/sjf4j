package org.sjf4j.testbench.mapping;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.Sjf4j;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PrimitiveArrayCopyBenchmark {
    @Param({"32", "256", "4096"})
    public int size;

    private int[] ints;
    private double[] doubles;
    private Integer[] boxed;
    private int[][] nested;

    @Setup
    public void setup() {
        ints = new int[size];
        doubles = new double[size];
        boxed = new Integer[size];
        for (int i = 0; i < size; i++) {
            ints[i] = i + 128;
            doubles[i] = i + 0.5;
            boxed[i] = ints[i];
        }
        nested = new int[][]{ints, ints.clone()};
        int[] ic = copyInts();
        double[] dc = copyDoubles();
        Integer[] bc = copyBoxed();
        int[][] nc = copyNested();
        if (ic == ints || !Arrays.equals(ic, ints)
                || dc == doubles || !Arrays.equals(dc, doubles)
                || bc == boxed || !Arrays.equals(bc, boxed)
                || nc == nested || nc[0] == nested[0] || nc[1] == nested[1]
                || !Arrays.deepEquals(nc, nested)) {
            throw new IllegalStateException("Copy result must be equal and detached");
        }
    }

    @Benchmark
    public int[] copyInts() { return Sjf4j.global().deepCopy(ints); }

    @Benchmark
    public double[] copyDoubles() { return Sjf4j.global().deepCopy(doubles); }

    @Benchmark
    public Integer[] copyBoxed() { return Sjf4j.global().deepCopy(boxed); }

    @Benchmark
    public int[][] copyNested() { return Sjf4j.global().deepCopy(nested); }
}
