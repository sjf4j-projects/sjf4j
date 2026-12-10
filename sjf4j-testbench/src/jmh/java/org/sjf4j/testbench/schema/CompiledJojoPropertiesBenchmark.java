package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;

import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledJojoPropertiesBenchmark {
    static final String SCHEMA = "{\"properties\":{\"a\":{\"type\":\"integer\",\"minimum\":1},"
            + "\"b\":{\"type\":\"string\",\"minLength\":2},\"c\":{\"type\":\"integer\",\"minimum\":1},"
            + "\"extra\":{\"type\":\"string\",\"minLength\":2}}}";

    public static final class Model extends JsonObject {
        public int a = 2;
        public String b = "ok";
        public int getC() { return 3; }
    }

    @Param({"present", "missing", "null"})
    public String scenario;

    private Model model;
    private SchemaPlan plan;
    private Validator compiled;

    @Setup
    public void setup() {
        model = new Model();
        if ("present".equals(scenario)) model.put("extra", "ok");
        if ("null".equals(scenario)) model.put("extra", null);
        plan = JsonSchema.fromJson(SCHEMA).formulate();
        compiled = CompiledInstances.create(Validator.class);
        boolean expected = !"null".equals(scenario);
        if (typedRuntime() != expected || typedCompiled() != expected
                || dynamicRuntime() != expected || dynamicCompiled() != expected)
            throw new IllegalStateException("Unexpected benchmark result");
    }

    @Benchmark public boolean typedRuntime() { return plan.isValid(model); }
    @Benchmark public boolean typedCompiled() { return compiled.typed(model); }
    @Benchmark public boolean dynamicRuntime() { return plan.isValid(model); }
    @Benchmark public boolean dynamicCompiled() { return compiled.dynamic(model); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(SCHEMA) boolean typed(Model value);
        @ValidJsonSchema(SCHEMA) boolean dynamic(Object value);
    }
}
