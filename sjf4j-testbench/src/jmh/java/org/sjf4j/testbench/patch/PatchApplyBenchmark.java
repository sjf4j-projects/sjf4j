package org.sjf4j.testbench.patch;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.path.PathSegment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Apply prebuilt operations to stable, mutable fixtures. Paired writes restore their input. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PatchApplyBenchmark {
    private Map<String, Object> root;
    private List<Object> items;
    private PatchOperation add, remove, append, removeTail, replace, ensure, copy;
    private PatchOperation move, moveBack, testRoot, testName, testIndex, testNested;
    private PathSegment generated;

    private static PatchOperation op(String name, String path, Object value, String from) {
        return new PatchOperation(name, JsonPointer.parse(path), value,
                from == null ? null : JsonPointer.parse(from));
    }

    @Setup
    public void setup() {
        root = new LinkedHashMap<>();
        root.put("id", 1);
        root.put("source", 2);
        root.put("copied", 2);
        items = new ArrayList<>(Arrays.asList(0, 1, 2, 3));
        root.put("items", items);
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("id", 3);
        root.put("nested", nested);
        add = op("add", "/fresh", 4, null);
        remove = op("remove", "/fresh", null, null);
        append = op("add", "/items/-", 4, null);
        removeTail = op("remove", "/items/4", null, null);
        replace = op("replace", "/id", 1, null);
        ensure = op("ensurePut", "/nested/id", 3, null);
        copy = op("copy", "/copied", null, "/source");
        move = op("move", "/moved", null, "/source");
        moveBack = op("move", "/source", null, "/moved");
        testRoot = op("test", "", 1, null);
        testName = op("test", "/id", 1, null);
        testIndex = op("test", "/items/3", 3, null);
        testNested = op("test", "/nested/id", 3, null);
        generated = new PathSegment.Name(new PathSegment.Index(
                new PathSegment.Name(PathSegment.Root.INSTANCE, "items"), 3), "id");
    }

    @Benchmark
    public Object addRemove() {
        add.apply(root);
        return remove.apply(root);
    }

    @Benchmark
    public Object appendRemove() {
        append.apply(root);
        return removeTail.apply(root);
    }

    @Benchmark
    public Object replace() { return replace.apply(root); }

    @Benchmark
    public Object ensure() { return ensure.apply(root); }

    @Benchmark
    public Object copy() { return copy.apply(root); }

    @Benchmark
    public Object moveRoundTrip() {
        move.apply(root);
        return moveBack.apply(root);
    }

    @Benchmark
    public Object testRoot() { return testRoot.apply(1); }

    @Benchmark
    public Object testName() { return testName.apply(root); }

    @Benchmark
    public Object testIndex() { return testIndex.apply(root); }

    @Benchmark
    public Object testNested() { return testNested.apply(root); }

    @Benchmark
    public JsonPointer parsePointer() { return JsonPointer.parse("/items/3/id"); }

    @Benchmark
    public JsonPointer generatedPointer() { return JsonPointer.fromLast(generated); }
    @Benchmark
    public PatchOperation constructOperation() {
        return new PatchOperation("replace", replace.getPath(), 1, null);
    }

    @Benchmark
    public JsonPatch parsePatch() {
        return JsonPatch.fromJson("[{\"op\":\"add\",\"path\":\"/x\",\"value\":1},"
                + "{\"op\":\"move\",\"path\":\"/y\",\"from\":\"/x\"},"
                + "{\"op\":\"remove\",\"path\":\"/y\"}]");
    }

}
