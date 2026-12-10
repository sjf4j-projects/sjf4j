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

/** Isolated array cardinality checks, without parsing or traversal in timing. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledArraySizeBenchmark {
    static final String SINGLE = "{\"minItems\":2}";
    static final String RANGE = "{\"minItems\":2,\"maxItems\":16}";
    static final String COMBINED = "{\"minItems\":2,\"maxItems\":16,\"contains\":true,"
            + "\"minContains\":3,\"maxContains\":10,"
            + "\"prefixItems\":[true,true,true,true,true,true,true,true],\"items\":false}";

    @Param({"1", "8", "17"})
    public int size;

    private int[] array;
    private List<Integer> list;
    private SchemaPlan singlePlan;
    private SchemaPlan rangePlan;
    private SchemaPlan combinedPlan;
    private Validator compiled;

    private static SchemaPlan plan(String schema) {
        return JsonSchema.fromJson(schema).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
    }

    @Setup
    public void setup() {
        array = new int[size];
        list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) list.add(i);
        singlePlan = plan(SINGLE);
        rangePlan = plan(RANGE);
        combinedPlan = plan(COMBINED);
        compiled = CompiledInstances.create(Validator.class);
        boolean expectedSingle = size >= 2;
        boolean expectedRange = size >= 2 && size <= 16;
        boolean expectedCombined = size >= 3 && size <= 8;
        if (singleArrayRuntime() != expectedSingle || singleArrayCompiled() != expectedSingle
                || singleDynamicRuntime() != expectedSingle || singleDynamicCompiled() != expectedSingle
                || singleListRuntime() != expectedSingle || singleListCompiled() != expectedSingle
                || rangeArrayRuntime() != expectedRange || rangeArrayCompiled() != expectedRange
                || rangeDynamicRuntime() != expectedRange || rangeDynamicCompiled() != expectedRange
                || rangeListRuntime() != expectedRange || rangeListCompiled() != expectedRange
                || combinedArrayRuntime() != expectedCombined || combinedArrayCompiled() != expectedCombined
                || combinedDynamicRuntime() != expectedCombined || combinedDynamicCompiled() != expectedCombined
                || combinedListRuntime() != expectedCombined || combinedListCompiled() != expectedCombined) {
            throw new IllegalStateException("Invalid array size benchmark fixture");
        }
    }

    @Benchmark public boolean singleArrayRuntime() { return singlePlan.isValid(array); }
    @Benchmark public boolean singleArrayCompiled() { return compiled.singleArray(array); }
    @Benchmark public boolean singleDynamicRuntime() { return singlePlan.isValid(list); }
    @Benchmark public boolean singleDynamicCompiled() { return compiled.singleDynamic(list); }
    @Benchmark public boolean singleListRuntime() { return singlePlan.isValid(list); }
    @Benchmark public boolean singleListCompiled() { return compiled.singleList(list); }

    @Benchmark public boolean rangeArrayRuntime() { return rangePlan.isValid(array); }
    @Benchmark public boolean rangeArrayCompiled() { return compiled.rangeArray(array); }
    @Benchmark public boolean rangeDynamicRuntime() { return rangePlan.isValid(list); }
    @Benchmark public boolean rangeDynamicCompiled() { return compiled.rangeDynamic(list); }
    @Benchmark public boolean rangeListRuntime() { return rangePlan.isValid(list); }
    @Benchmark public boolean rangeListCompiled() { return compiled.rangeList(list); }

    @Benchmark public boolean combinedArrayRuntime() { return combinedPlan.isValid(array); }
    @Benchmark public boolean combinedArrayCompiled() { return compiled.combinedArray(array); }
    @Benchmark public boolean combinedDynamicRuntime() { return combinedPlan.isValid(list); }
    @Benchmark public boolean combinedDynamicCompiled() { return compiled.combinedDynamic(list); }
    @Benchmark public boolean combinedListRuntime() { return combinedPlan.isValid(list); }
    @Benchmark public boolean combinedListCompiled() { return compiled.combinedList(list); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(SINGLE) boolean singleArray(int[] value);
        @ValidJsonSchema(SINGLE) boolean singleDynamic(Object value);
        @ValidJsonSchema(SINGLE) boolean singleList(List<Integer> value);
        @ValidJsonSchema(RANGE) boolean rangeArray(int[] value);
        @ValidJsonSchema(RANGE) boolean rangeDynamic(Object value);
        @ValidJsonSchema(RANGE) boolean rangeList(List<Integer> value);
        @ValidJsonSchema(COMBINED) boolean combinedArray(int[] value);
        @ValidJsonSchema(COMBINED) boolean combinedDynamic(Object value);
        @ValidJsonSchema(COMBINED) boolean combinedList(List<Integer> value);
    }
}
