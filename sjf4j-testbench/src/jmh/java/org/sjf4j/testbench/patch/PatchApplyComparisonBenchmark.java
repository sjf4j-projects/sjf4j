package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.path.JsonPointer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Identical operations; prebuilt patches for execution and separate parse + copy cases. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PatchApplyComparisonBenchmark {
    @Param({"32", "256"})
    public int size;
    @Param({"replace", "mixed"})
    public String workload;

    private static final ObjectMapper JACKSON = new ObjectMapper();
    private static final Sjf4j SJF4J = Sjf4j.builder()
            .jsonProvider(BinderProvider.of(Format.JSON, 0, Jackson2Binder::new)).build();
    private Object source;
    private JsonNode nativeSource;
    private JsonPatch forward, roundTrip, nativeForward, nativeRoundTrip;
    private JsonNode zForward, zRoundTrip;
    private String forwardJson;

    @Setup
    public void setup() throws Exception {
        List<Object> items = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            items.add(new LinkedHashMap<>(Map.of("id", i, "value", "value-" + i)));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("id", 1);
        root.put("items", items);
        source = root;
        nativeSource = JACKSON.valueToTree(source);
        String replace = "{\"op\":\"replace\",\"path\":\"/id\",\"value\":2}";
        String undoReplace = "{\"op\":\"replace\",\"path\":\"/id\",\"value\":1}";
        String operations = replace;
        String undo = undoReplace;
        if ("mixed".equals(workload)) {
            operations = "{\"op\":\"test\",\"path\":\"/items/0/id\",\"value\":0},"
                    + "{\"op\":\"add\",\"path\":\"/temp\",\"value\":7},"
                    + "{\"op\":\"move\",\"from\":\"/temp\",\"path\":\"/moved\"},"
                    + "{\"op\":\"copy\",\"from\":\"/items/0\",\"path\":\"/copied\"},"
                    + "{\"op\":\"remove\",\"path\":\"/moved\"}," + replace;
            undo = "{\"op\":\"remove\",\"path\":\"/copied\"}," + undoReplace;
        }
        forwardJson = "[" + operations + "]";
        String roundTripJson = "[" + operations + "," + undo + "]";
        forward = SJF4J.fromJson(forwardJson, JsonPatch.class);
        roundTrip = SJF4J.fromJson(roundTripJson, JsonPatch.class);
        forward.validate();
        roundTrip.validate();
        zForward = JACKSON.readTree(forwardJson);
        zRoundTrip = JACKSON.readTree(roundTripJson);
        nativeForward = nativePatch(zForward);
        nativeRoundTrip = nativePatch(zRoundTrip);

        Map<String, Object> expected = new LinkedHashMap<>(root);
        expected.put("id", 2);
        if ("mixed".equals(workload)) expected.put("copied", items.get(0));
        JsonNode nativeExpected = JACKSON.valueToTree(expected);
        Object original = SJF4J.deepCopy(source);
        JsonNode nativeOriginal = nativeSource.deepCopy();
        verify(expected, copy_map());
        verify(nativeExpected, copy_tree());
        verify(nativeExpected, copy_zjsonpatch());
        verify(expected, parse_copy_map());
        verify(nativeExpected, parse_copy_zjsonpatch());
        verify(original, inplace_map());
        verify(nativeOriginal, inplace_tree());
        verify(nativeOriginal, inplace_zjsonpatch());
        verify(original, source);
        verify(nativeOriginal, nativeSource);
    }

    private static JsonPatch nativePatch(JsonNode patch) {
        List<PatchOperation> ops = new ArrayList<>();
        for (JsonNode row : patch) {
            ops.add(new PatchOperation(row.get("op").asText(),
                    JsonPointer.parse(row.get("path").asText()), row.get("value"),
                    row.has("from") ? JsonPointer.parse(row.get("from").asText()) : null));
        }
        JsonPatch result = new JsonPatch(ops);
        result.validate();
        return result;
    }

    private static void verify(Object expected, Object result) {
        if (!Nodes.equals(expected, result)) {
            throw new IllegalStateException("Patch result differs from expected: " + Nodes.inspect(result));
        }
    }

    @Benchmark
    public Object inplace_map() { return roundTrip.apply(source); }

    @Benchmark
    public Object inplace_tree() { return nativeRoundTrip.apply(nativeSource); }

    @Benchmark
    public Object inplace_zjsonpatch() {
        com.flipkart.zjsonpatch.JsonPatch.applyInPlace(zRoundTrip, nativeSource);
        return nativeSource;
    }

    @Benchmark
    public Object copy_map() { return forward.copyApply(source); }

    @Benchmark
    public Object copy_tree() { return nativeForward.copyApply(nativeSource); }

    @Benchmark
    public JsonNode copy_zjsonpatch() {
        return com.flipkart.zjsonpatch.JsonPatch.apply(zForward, nativeSource);
    }

    @Benchmark
    public Object parse_copy_map() {
        JsonPatch patch = SJF4J.fromJson(forwardJson, JsonPatch.class);
        patch.validate();
        return patch.copyApply(source);
    }

    @Benchmark
    public JsonNode parse_copy_zjsonpatch() throws Exception {
        return com.flipkart.zjsonpatch.JsonPatch.apply(JACKSON.readTree(forwardJson), nativeSource);
    }
}
