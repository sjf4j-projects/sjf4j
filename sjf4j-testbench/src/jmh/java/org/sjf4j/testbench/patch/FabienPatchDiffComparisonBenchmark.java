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

import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

/**
 * Compares SJF4J Indexed/Myers on Map/List with zjsonpatch LCS modes on its
 * native Jackson2 JsonNode representation. Setup and verification are excluded.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class FabienPatchDiffComparisonBenchmark {

    @Param({"10", "100"})
    public int sizeKb;

    private static final ObjectMapper JACKSON = new ObjectMapper();
    private static final Sjf4j SJF4J = Sjf4j.global();
    private Object source;
    private Object target;
    private JsonNode zjsonpatchSource;
    private JsonNode zjsonpatchTarget;
    private EnumSet<DiffFlags> noMoves;

    @Setup
    public void setup() throws Exception {
        FabienPatchFixtures fixture = new FabienPatchFixtures(sizeKb);
        source = fixture.source;
        target = fixture.target;
        zjsonpatchSource = fixture.nativeSource;
        zjsonpatchTarget = fixture.nativeTarget;
        noMoves = DiffFlags.dontNormalizeOpIntoMoveAndCopy().clone();

        Object original = SJF4J.deepCopy(source);
        Object originalTarget = SJF4J.deepCopy(target);
        JsonNode nativeOriginal = zjsonpatchSource.deepCopy();
        JsonNode nativeTargetOriginal = zjsonpatchTarget.deepCopy();
        verify("sjf4j_indexed", sjf4j_indexed(), source, target);
        verify("sjf4j_myers", sjf4j_myers(), source, target);
        verifyNative("zjsonpatch", zjsonpatch());
        verifyNative("zjsonpatch_no_moves", zjsonpatch_no_moves());
        if (!Nodes.equals(original, source) || !Nodes.equals(originalTarget, target)
                || !nativeOriginal.equals(zjsonpatchSource)
                || !nativeTargetOriginal.equals(zjsonpatchTarget)
                || !Nodes.equals(source, zjsonpatchSource)
                || !Nodes.equals(target, zjsonpatchTarget)) {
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
        JsonNode result = com.flipkart.zjsonpatch.JsonPatch.apply(patch, zjsonpatchSource);
        if (!zjsonpatchTarget.equals(result)) {
            throw new IllegalStateException("Incorrect patch: " + implementation);
        }
        quality(implementation, patch.size(), JACKSON.writeValueAsBytes(patch).length);
    }

    private void quality(String implementation, int ops, int bytes) {
        System.out.printf("PATCH_QUALITY %d %s %d %d%n",
                sizeKb, implementation, ops, bytes);
    }

    @Benchmark
    public JsonPatch sjf4j_indexed() {
        return Patches.diff(source, target, DiffStrategy.INDEXED);
    }

    @Benchmark
    public JsonPatch sjf4j_myers() {
        return Patches.diff(source, target, DiffStrategy.MYERS);
    }

    @Benchmark
    public JsonNode zjsonpatch() {
        return JsonDiff.asJson(zjsonpatchSource, zjsonpatchTarget);
    }

    @Benchmark
    public JsonNode zjsonpatch_no_moves() {
        return JsonDiff.asJson(zjsonpatchSource, zjsonpatchTarget, noMoves);
    }
}
