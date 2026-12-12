package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flipkart.zjsonpatch.DiffFlags;
import com.flipkart.zjsonpatch.JsonDiff;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.patch.DiffStrategy;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.Patches;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Diff only: input trees and output verification are outside the measured region. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PatchDiffComparisonBenchmark {

    @Param({"array", "object"})
    public String shape;
    @Param({"equal", "insert", "delete", "replace", "reorder", "disjoint"})
    public String workload;
    @Param({"32", "256"})
    public int size;

    private static final ObjectMapper JACKSON = new ObjectMapper();
    private static final Sjf4j SJF4J = Sjf4j.global();
    private Object source;
    private Object target;
    private JsonNode nativeSource;
    private JsonNode nativeTarget;
    private EnumSet<DiffFlags> noMoves;

    @Setup
    public void setup() throws Exception {
        PatchDiffBenchmark fixture = new PatchDiffBenchmark();
        fixture.shape = shape;
        fixture.workload = workload;
        fixture.size = size;
        fixture.setup();
        source = fixture.source;
        target = fixture.target;
        if ("reorder".equals(workload)) {
            List<?> items = "array".equals(shape) ? (List<?>) target
                    : (List<?>) ((Map<?, ?>) target).get("items");
            Collections.rotate(items, 1);
        }
        nativeSource = JACKSON.valueToTree(source);
        nativeTarget = JACKSON.valueToTree(target);
        noMoves = DiffFlags.dontNormalizeOpIntoMoveAndCopy().clone();

        Object original = SJF4J.deepCopy(source);
        JsonNode nativeOriginal = nativeSource.deepCopy();
        JsonNode targetOriginal = nativeTarget.deepCopy();
        verify("indexed_map", indexed_map(), source, target);
        verify("myers_map", myers_map(), source, target);
        verify("indexed_tree", indexed_tree(), nativeSource, nativeTarget);
        verify("myers_tree", myers_tree(), nativeSource, nativeTarget);
        verifyNative("zjsonpatch", zjsonpatch());
        verifyNative("zjsonpatch_no_moves", zjsonpatch_no_moves());
        if (!Nodes.equals(original, source) || !nativeOriginal.equals(nativeSource)
                || !targetOriginal.equals(nativeTarget) || !Nodes.equals(target, nativeTarget)) {
            throw new IllegalStateException("Diff verification changed its inputs");
        }
    }

    private void verify(String implementation, JsonPatch patch, Object input, Object expected) {
        patch.validate();
        if (!Nodes.equals(expected, patch.copyApply(input))) {
            throw new IllegalStateException("Incorrect patch: " + implementation);
        }
        quality(implementation, patch.size(), SJF4J.toJsonBytes(patch).length);
    }

    private void verifyNative(String implementation, JsonNode patch) throws Exception {
        JsonNode result = com.flipkart.zjsonpatch.JsonPatch.apply(patch, nativeSource);
        if (!nativeTarget.equals(result)) {
            throw new IllegalStateException("Incorrect patch: " + implementation);
        }
        quality(implementation, patch.size(), JACKSON.writeValueAsBytes(patch).length);
    }

    private void quality(String implementation, int ops, int bytes) {
        System.out.printf("PATCH_QUALITY %s %s %d %s %d %d%n",
                shape, workload, size, implementation, ops, bytes);
    }

    @Benchmark
    public JsonPatch indexed_map() {
        return Patches.diff(source, target, DiffStrategy.INDEXED);
    }

    @Benchmark
    public JsonPatch myers_map() {
        return Patches.diff(source, target, DiffStrategy.MYERS);
    }

    @Benchmark
    public JsonPatch indexed_tree() {
        return Patches.diff(nativeSource, nativeTarget, DiffStrategy.INDEXED);
    }

    @Benchmark
    public JsonPatch myers_tree() {
        return Patches.diff(nativeSource, nativeTarget, DiffStrategy.MYERS);
    }

    @Benchmark
    public JsonNode zjsonpatch() {
        return JsonDiff.asJson(nativeSource, nativeTarget);
    }

    @Benchmark
    public JsonNode zjsonpatch_no_moves() {
        return JsonDiff.asJson(nativeSource, nativeTarget, noMoves);
    }
}
