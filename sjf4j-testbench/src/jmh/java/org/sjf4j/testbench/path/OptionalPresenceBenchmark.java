package org.sjf4j.testbench.path;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.node.NodeWalker;

import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
@Fork(3)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class OptionalPresenceBenchmark {
    public static class Plain {
        public String name = "name";
        public String other;
        public int count = 1;
    }

    public static class Wrapped {
        public Optional<String> name = Optional.of("name");
        public Optional<String> other = Optional.empty();
        public int count = 1;
    }

    @Param({"plain", "optional", "missing"})
    public String shape;
    private Object bean;
    private BiConsumer<String, Object> visitor;
    private int visited;

    @Setup
    public void setup() {
        if ("plain".equals(shape)) {
            bean = new Plain();
        } else {
            Wrapped wrapped = new Wrapped();
            if ("missing".equals(shape)) wrapped.other = null;
            bean = wrapped;
        }
        visitor = (key, value) -> visited += key.length();
    }

    @Benchmark public boolean contains() { return NodeWalker.containsInObject(bean, "other"); }
    @Benchmark public int size() { return NodeWalker.sizeInObject(bean); }
    @Benchmark public Object get() { return NodeWalker.getInObject(bean, "name"); }
    @Benchmark public int traverse() {
        visited = 0;
        NodeWalker.forEachObject(bean, visitor);
        return visited;
    }
}
