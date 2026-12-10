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

/** JSON-semantic duplicate detection over prebuilt arrays and lists. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledUniqueItemsBenchmark {
    static final String UNIQUE = "{\"uniqueItems\":true}";

    @Param({"8", "1024"})
    public int size;
    @Param({"unique", "early", "late"})
    public String scenario;

    private int[] ints;
    private long[] longs;
    private List<Integer> list;
    private SchemaPlan plan;
    private Validator compiled;

    @Setup
    public void setup() {
        ints = new int[size];
        longs = new long[size];
        for (int i = 0; i < size; i++) {
            ints[i] = 1024 + i;
            longs[i] = (1L << 40) + i;
        }
        if ("early".equals(scenario)) {
            ints[1] = ints[0];
            longs[1] = longs[0];
        } else if ("late".equals(scenario)) {
            ints[size - 1] = ints[0];
            longs[size - 1] = longs[0];
        }
        list = new ArrayList<>(size);
        for (int item : ints) list.add(item);
        plan = JsonSchema.fromJson(UNIQUE).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        compiled = CompiledInstances.create(Validator.class);
        boolean expected = "unique".equals(scenario);
        if (intArrayRuntime() != expected || intArrayCompiled() != expected
                || longArrayRuntime() != expected || longArrayCompiled() != expected
                || dynamicRuntime() != expected || dynamicCompiled() != expected
                || typedListRuntime() != expected || typedListCompiled() != expected) {
            throw new IllegalStateException("Invalid uniqueItems benchmark fixture: " + scenario);
        }
    }

    @Benchmark public boolean intArrayRuntime() { return plan.isValid(ints); }
    @Benchmark public boolean intArrayCompiled() { return compiled.ints(ints); }
    @Benchmark public boolean longArrayRuntime() { return plan.isValid(longs); }
    @Benchmark public boolean longArrayCompiled() { return compiled.longs(longs); }
    @Benchmark public boolean dynamicRuntime() { return plan.isValid(ints); }
    @Benchmark public boolean dynamicCompiled() { return compiled.dynamic(ints); }
    @Benchmark public boolean typedListRuntime() { return plan.isValid(list); }
    @Benchmark public boolean typedListCompiled() { return compiled.list(list); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(UNIQUE) boolean ints(int[] value);
        @ValidJsonSchema(UNIQUE) boolean longs(long[] value);
        @ValidJsonSchema(UNIQUE) boolean dynamic(Object value);
        @ValidJsonSchema(UNIQUE) boolean list(List<Integer> value);
    }
}
