package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Isolated contains validation: prebuilt inputs, no parsing or compilation in timing. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledContainsBenchmark {
    static final String MIN = "{\"contains\":{\"const\":1},\"minContains\":2}";
    static final String BOUNDED = "{\"contains\":{\"const\":1},\"minContains\":2,\"maxContains\":2}";

    @Param({"8", "1024"})
    public int size;
    @Param({"early", "late", "miss", "overflow"})
    public String scenario;

    private List<Integer> list;
    private int[] array;
    private SchemaPlan min;
    private SchemaPlan bounded;
    private Validator compiled;

    @Setup
    public void setup() {
        array = new int[size];
        if ("early".equals(scenario) || "overflow".equals(scenario)) {
            array[0] = array[1] = 1;
            if ("overflow".equals(scenario)) array[2] = 1;
        } else if ("late".equals(scenario)) {
            array[size - 2] = array[size - 1] = 1;
        }
        list = new ArrayList<>(size);
        for (int item : array) list.add(item);
        min = JsonSchema.fromJson(MIN).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        bounded = JsonSchema.fromJson(BOUNDED).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        compiled = CompiledInstances.create(Validator.class);
        boolean expectedMin = !"miss".equals(scenario);
        boolean expectedBounded = expectedMin && !"overflow".equals(scenario);
        if (min.isValid(list) != expectedMin || min.isValid(array) != expectedMin
                || compiled.minDynamic(list) != expectedMin || compiled.minArray(array) != expectedMin
                || bounded.isValid(list) != expectedBounded || bounded.isValid(array) != expectedBounded
                || compiled.boundedDynamic(list) != expectedBounded || compiled.boundedArray(array) != expectedBounded) {
            throw new IllegalStateException("Unexpected contains benchmark result: " + scenario);
        }
    }

    @Benchmark public boolean minDynamicRuntime() { return min.isValid(list); }
    @Benchmark public boolean minDynamicCompiled() { return compiled.minDynamic(list); }
    @Benchmark public boolean minArrayRuntime() { return min.isValid(array); }
    @Benchmark public boolean minArrayCompiled() { return compiled.minArray(array); }
    @Benchmark public boolean boundedDynamicRuntime() { return bounded.isValid(list); }
    @Benchmark public boolean boundedDynamicCompiled() { return compiled.boundedDynamic(list); }
    @Benchmark public boolean boundedArrayRuntime() { return bounded.isValid(array); }
    @Benchmark public boolean boundedArrayCompiled() { return compiled.boundedArray(array); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(MIN) boolean minDynamic(Object value);
        @ValidJsonSchema(MIN) boolean minArray(int[] value);
        @ValidJsonSchema(BOUNDED) boolean boundedDynamic(Object value);
        @ValidJsonSchema(BOUNDED) boolean boundedArray(int[] value);
    }
}
