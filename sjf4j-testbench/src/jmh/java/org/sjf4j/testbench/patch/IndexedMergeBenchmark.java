package org.sjf4j.testbench.patch;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.sjf4j.patch.Patches;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Existing-container indexed merge: stable topology, alternating patch values.
 * Fixture construction is outside the measured operation; no per-invocation reset.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class IndexedMergeBenchmark {

    @Param({"object", "array"})
    public String shape;

    @Param({"scalar", "mixed"})
    public String workload;

    @Param({"16", "256"})
    public int size;

    @Param({"true", "false"})
    public boolean overwrite;

    private Object target;
    private Object first;
    private Object second;
    private boolean toggle;

    @Setup(Level.Trial)
    public void setup() {
        target = fixture(1000, false);
        first = fixture(2000, true);
        second = fixture(3000, true);
    }

    private Object fixture(int base, boolean patch) {
        boolean object = "object".equals(shape);
        Map<String, Object> map = object ? new LinkedHashMap<>() : null;
        List<Object> list = object ? null : new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Object value = base + i;
            if ("mixed".equals(workload)) {
                switch (i % 4) {
                    case 0:
                        Map<String, Object> child = new LinkedHashMap<>();
                        child.put("x", base + i);
                        child.put("y", base + i + 1);
                        value = child;
                        break;
                    case 1:
                        List<Object> childArray = new ArrayList<>();
                        childArray.add(base + i);
                        childArray.add(base + i + 1);
                        value = childArray;
                        break;
                    case 3:
                        // Exercise object null writes and array null skips;
                        // do not truncate the stable top-level array.
                        if (i != size - 1) value = patch ? null : base + i;
                        break;
                    default:
                        break;
                }
            }
            if (object) map.put("k" + i, value);
            else list.add(value);
        }
        return object ? map : list;
    }

    @Benchmark
    public Object merge() {
        toggle = !toggle;
        Patches.mergeIndexed(target, toggle ? first : second, overwrite, false);
        return target;
    }
}
