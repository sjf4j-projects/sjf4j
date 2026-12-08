package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Runtime-only controls for numeric POJO reads and first/last functions. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class RuntimeAccessBoundaryBenchmark {
    public static final class NumericMember {
        @NodeProperty("0")
        public Object zero = "first";
    }

    @Param({"plain", "nested"})
    public String wrapper;
    private Object owner;
    private Object array;
    private List<String> values;
    private NumericMember member;
    private final JsonPointer pointer = JsonPointer.parse("/0");
    private final JsonPath path = JsonPath.parse("$['0']");
    private final JsonPath first = JsonPath.parse("$.first()");
    private final JsonPath last = JsonPath.parse("$.last()");

    @Setup
    public void setup() {
        member = new NumericMember();
        values = Arrays.asList("first", "last");
        owner = "nested".equals(wrapper) ? Optional.of(Optional.of(member)) : member;
        array = "nested".equals(wrapper) ? Optional.of(Optional.of(values)) : values;
        if (!"first".equals(pointer.getNode(owner)) || !"first".equals(path.getNode(owner))
                || !"first".equals(first.eval(array)) || !"last".equals(last.eval(array))) {
            throw new IllegalStateException("invalid runtime access benchmark fixture");
        }
    }

    @Benchmark public Object pojoPointer() { return pointer.getNode(owner); }
    @Benchmark public Object pojoPath() { return path.getNode(owner); }
    @Benchmark public Object first() { return first.eval(array); }
    @Benchmark public Object last() { return last.eval(array); }
    @Benchmark public Object nativeFirst() { return values.get(0); }
    @Benchmark public Object nativeLast() { return values.get(values.size() - 1); }
}
