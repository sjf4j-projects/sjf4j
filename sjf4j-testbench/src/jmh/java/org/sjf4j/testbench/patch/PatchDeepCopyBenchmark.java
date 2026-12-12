package org.sjf4j.testbench.patch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openjdk.jmh.annotations.*;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Isolate copying from patch construction, parsing and execution. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class PatchDeepCopyBenchmark {
    @Param({"32", "256"})
    public int size;

    private Object map;
    private JsonNode tree;

    @Setup
    public void setup() {
        PatchDiffBenchmark fixture = new PatchDiffBenchmark();
        fixture.shape = "object";
        fixture.workload = "equal";
        fixture.size = size;
        fixture.setup();
        map = fixture.source;
        tree = new ObjectMapper().valueToTree(map);

        Object mapCopy = sjf4j_map();
        JsonNode treeCopy = sjf4j_tree();
        JsonNode nativeCopy = jackson_tree();
        if (!Nodes.equals(map, mapCopy) || !tree.equals(treeCopy) || !tree.equals(nativeCopy)
                || map == mapCopy || tree == treeCopy || tree == nativeCopy
                || ((Map<?, ?>) map).get("items") == ((Map<?, ?>) mapCopy).get("items")
                || ((List<?>) ((Map<?, ?>) map).get("items")).get(0)
                    == ((List<?>) ((Map<?, ?>) mapCopy).get("items")).get(0)
                || tree.get("items") == treeCopy.get("items")
                || tree.get("items").get(0) == treeCopy.get("items").get(0)
                || tree.get("items") == nativeCopy.get("items")
                || tree.get("items").get(0) == nativeCopy.get("items").get(0)) {
            throw new IllegalStateException("Deep copy did not preserve detached structure");
        }
    }

    @Benchmark
    public Object sjf4j_map() { return Sjf4j.global().deepCopy(map); }

    @Benchmark
    public JsonNode sjf4j_tree() { return Sjf4j.global().deepCopy(tree); }

    @Benchmark
    public JsonNode jackson_tree() { return tree.deepCopy(); }
}
