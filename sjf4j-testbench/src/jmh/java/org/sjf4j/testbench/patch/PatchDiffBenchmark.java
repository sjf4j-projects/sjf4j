package org.sjf4j.testbench.patch;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.sjf4j.patch.DiffStrategy;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.Patches;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Shared fixtures for the Indexed and Myers diff benchmarks. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PatchDiffBenchmark {
    @Param({"array", "object"})
    public String shape;

    @Param({"equal", "insert", "delete", "replace", "disjoint"})
    public String workload;

    @Param({"32", "256"})
    public int size;

    Object source;
    Object target;

    @Setup
    public void setup() {
        List<Object> left = new ArrayList<>(size);
        List<Object> right = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            left.add(element(i));
            right.add(element("disjoint".equals(workload) ? i + size : i));
        }
        switch (workload) {
            case "insert": right.add(size / 3, element(-1)); break;
            case "delete": right.remove(size / 3); break;
            case "replace": right.set(size / 2, element(-1)); break;
            default: break;
        }
        source = root(left);
        target = root(right);
    }

    private Object element(int i) {
        if ("array".equals(shape)) return i;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", i);
        item.put("value", "value-" + i);
        return item;
    }

    private Object root(List<Object> items) {
        if ("array".equals(shape)) return items;
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("items", items);
        root.put("version", 1);
        return root;
    }

    @Benchmark
    public JsonPatch indexed() {
        return Patches.diff(source, target, DiffStrategy.INDEXED);
    }
}
