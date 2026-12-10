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

    private int[] array;
    private List<Integer> arrayList;
    private List<Integer> linkedList;
    private SchemaPlan prefixPlan;
    private SchemaPlan itemsPlan;
    private SchemaPlan mixedPlan;
    private Validator validator;

    private static SchemaPlan plan(String schema) {
        return JsonSchema.fromJson(schema).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
    }

    @Setup
    public void setup() {
        array = new int[size];
        java.util.Arrays.fill(array, 5);
        arrayList = new ArrayList<>(size);
        for (int item : array) arrayList.add(item);
        linkedList = new LinkedList<>(arrayList);
        prefixPlan = plan(PREFIX);
        itemsPlan = plan(ITEMS);
        mixedPlan = plan(MIXED);
        validator = CompiledInstances.create(Validator.class);
        if (!(prefix_array_Runtime() && prefix_array_Compiled()
                && prefix_arrayList_Runtime() && prefix_arrayList_Compiled()
                && prefix_linkedList_Runtime() && prefix_linkedList_Compiled()
                && prefix_typedList_Runtime() && prefix_typedList_Compiled()
                && items_array_Runtime() && items_array_Compiled()
                && items_arrayList_Runtime() && items_arrayList_Compiled()
                && items_linkedList_Runtime() && items_linkedList_Compiled()
                && items_typedList_Runtime() && items_typedList_Compiled()
                && mixed_array_Runtime() && mixed_array_Compiled()
                && mixed_arrayList_Runtime() && mixed_arrayList_Compiled()
                && mixed_linkedList_Runtime() && mixed_linkedList_Compiled()
                && mixed_typedList_Runtime() && mixed_typedList_Compiled())) {
            throw new IllegalStateException("Invalid items benchmark fixture");
        }
    }

    @Benchmark public boolean prefix_array_Runtime() { return prefixPlan.isValid(array); }
    @Benchmark public boolean prefix_array_Compiled() { return validator.prefixArray(array); }
    @Benchmark public boolean prefix_arrayList_Runtime() { return prefixPlan.isValid(arrayList); }
    @Benchmark public boolean prefix_arrayList_Compiled() { return validator.prefixDynamic(arrayList); }
    @Benchmark public boolean prefix_linkedList_Runtime() { return prefixPlan.isValid(linkedList); }
    @Benchmark public boolean prefix_linkedList_Compiled() { return validator.prefixDynamic(linkedList); }
    @Benchmark public boolean prefix_typedList_Runtime() { return prefixPlan.isValid(arrayList); }
    @Benchmark public boolean prefix_typedList_Compiled() { return validator.prefixList(arrayList); }

    @Benchmark public boolean items_array_Runtime() { return itemsPlan.isValid(array); }
    @Benchmark public boolean items_array_Compiled() { return validator.itemsArray(array); }
    @Benchmark public boolean items_arrayList_Runtime() { return itemsPlan.isValid(arrayList); }
    @Benchmark public boolean items_arrayList_Compiled() { return validator.itemsDynamic(arrayList); }
    @Benchmark public boolean items_linkedList_Runtime() { return itemsPlan.isValid(linkedList); }
    @Benchmark public boolean items_linkedList_Compiled() { return validator.itemsDynamic(linkedList); }
    @Benchmark public boolean items_typedList_Runtime() { return itemsPlan.isValid(arrayList); }
    @Benchmark public boolean items_typedList_Compiled() { return validator.itemsList(arrayList); }

    @Benchmark public boolean mixed_array_Runtime() { return mixedPlan.isValid(array); }
    @Benchmark public boolean mixed_array_Compiled() { return validator.mixedArray(array); }
    @Benchmark public boolean mixed_arrayList_Runtime() { return mixedPlan.isValid(arrayList); }
    @Benchmark public boolean mixed_arrayList_Compiled() { return validator.mixedDynamic(arrayList); }
    @Benchmark public boolean mixed_linkedList_Runtime() { return mixedPlan.isValid(linkedList); }
    @Benchmark public boolean mixed_linkedList_Compiled() { return validator.mixedDynamic(linkedList); }
    @Benchmark public boolean mixed_typedList_Runtime() { return mixedPlan.isValid(arrayList); }
    @Benchmark public boolean mixed_typedList_Compiled() { return validator.mixedList(arrayList); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(PREFIX) boolean prefixArray(int[] values);
        @ValidJsonSchema(ITEMS) boolean itemsArray(int[] values);
        @ValidJsonSchema(MIXED) boolean mixedArray(int[] values);
        @ValidJsonSchema(PREFIX) boolean prefixDynamic(Object values);
        @ValidJsonSchema(ITEMS) boolean itemsDynamic(Object values);
        @ValidJsonSchema(MIXED) boolean mixedDynamic(Object values);
        @ValidJsonSchema(PREFIX) boolean prefixList(List<Integer> values);
        @ValidJsonSchema(ITEMS) boolean itemsList(List<Integer> values);
        @ValidJsonSchema(MIXED) boolean mixedList(List<Integer> values);
    }
}
