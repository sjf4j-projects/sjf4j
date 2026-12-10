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
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Isolate homogeneous, prefix-only and prefix+suffix validation. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledItemsBenchmark {
    static final String PREFIX = "{\"prefixItems\":[{\"minimum\":1},true,{\"maximum\":9},true]}";
    static final String ITEMS = "{\"items\":{\"minimum\":1}}";
    static final String MIXED = "{\"prefixItems\":[{\"minimum\":1},true,{\"maximum\":9},true],\"items\":{\"minimum\":1}}";

    @Param({"8", "1024"})
    public int size;
    @Param({"prefix", "items", "mixed"})
    public String schema;
    @Param({"array", "arrayList", "linkedList"})
    public String representation;

    private Object input;
    private SchemaPlan plan;
    private Validator validator;

    @Setup
    public void setup() {
        int[] array = new int[size];
        java.util.Arrays.fill(array, 5);
        if ("array".equals(representation)) {
            input = array;
        } else {
            List<Integer> values = "arrayList".equals(representation) ? new ArrayList<>() : new LinkedList<>();
            for (int item : array) values.add(item);
            input = values;
        }
        String json = "prefix".equals(schema) ? PREFIX : "items".equals(schema) ? ITEMS : MIXED;
        plan = JsonSchema.fromJson(json).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        validator = CompiledInstances.create(Validator.class);
        if (!runtime() || !compiled()) throw new IllegalStateException("Invalid items benchmark fixture");
    }

    @Benchmark public boolean runtime() { return plan.isValid(input); }

    @Benchmark public boolean compiled() {
        if (input instanceof int[]) {
            int[] values = (int[]) input;
            switch (schema) {
                case "prefix": return validator.prefixArray(values);
                case "items": return validator.itemsArray(values);
                default: return validator.mixedArray(values);
            }
        }
        switch (schema) {
            case "prefix": return validator.prefixDynamic(input);
            case "items": return validator.itemsDynamic(input);
            default: return validator.mixedDynamic(input);
        }
    }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(PREFIX) boolean prefixArray(int[] values);
        @ValidJsonSchema(ITEMS) boolean itemsArray(int[] values);
        @ValidJsonSchema(MIXED) boolean mixedArray(int[] values);
        @ValidJsonSchema(PREFIX) boolean prefixDynamic(Object values);
        @ValidJsonSchema(ITEMS) boolean itemsDynamic(Object values);
        @ValidJsonSchema(MIXED) boolean mixedDynamic(Object values);
    }
}
