package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.schema.SchemaDialect;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Named optional property validation, including property codec selection. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(2)
@Threads(1)
public class CompiledPropertiesBenchmark {
    static final String SCHEMA = "{\"properties\":{\"a\":{\"const\":1},\"b\":{\"const\":2},"
            + "\"c\":{\"const\":3},\"d\":{\"const\":4},\"when\":{\"const\":2000}}}";

    @Param({"present", "null", "missing"})
    public String scenario;

    private Map<String, Object> map;
    private JsonObject object;
    private Bean bean;
    private SchemaPlan plan;
    private Validator compiled;

    public static final class Bean {
        public Integer a = 1, b = 2, c = 3, d = 4;
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = Instant.ofEpochMilli(2000);
    }

    @Setup
    public void setup() {
        map = new LinkedHashMap<>();
        object = new JsonObject();
        bean = new Bean();
        if (!"missing".equals(scenario)) {
            map.put("a", 1);
            map.put("b", 2);
            map.put("c", 3);
            map.put("d", "null".equals(scenario) ? null : 4);
            map.put("when", 2000L);
        }
        if ("null".equals(scenario)) bean.d = null;
        for (Map.Entry<String, Object> entry : map.entrySet()) object.put(entry.getKey(), entry.getValue());
        plan = JsonSchema.fromJson(SCHEMA).formulate(new SchemaRegistry(SchemaDialect.DRAFT_2020_12));
        compiled = CompiledInstances.create(Validator.class);
        boolean expected = !"null".equals(scenario);
        if (mapRuntime() != expected || mapCompiled() != expected
                || jsonObjectRuntime() != expected || jsonObjectCompiled() != expected
                || typedMapRuntime() != expected || typedMapCompiled() != expected
                || dynamicPojoRuntime() != expected || dynamicPojoCompiled() != expected
                || typedPojoRuntime() != expected || typedPojoCompiled() != expected) {
            throw new IllegalStateException("Unexpected properties benchmark result: " + scenario);
        }
    }

    @Benchmark public boolean mapRuntime() { return plan.isValid(map); }
    @Benchmark public boolean mapCompiled() { return compiled.dynamic(map); }
    @Benchmark public boolean jsonObjectRuntime() { return plan.isValid(object); }
    @Benchmark public boolean jsonObjectCompiled() { return compiled.jsonObject(object); }
    @Benchmark public boolean typedMapRuntime() { return plan.isValid(map); }
    @Benchmark public boolean typedMapCompiled() { return compiled.map(map); }
    @Benchmark public boolean dynamicPojoRuntime() { return plan.isValid(bean); }
    @Benchmark public boolean dynamicPojoCompiled() { return compiled.dynamic(bean); }
    @Benchmark public boolean typedPojoRuntime() { return plan.isValid(bean); }
    @Benchmark public boolean typedPojoCompiled() { return compiled.pojo(bean); }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(SCHEMA) boolean dynamic(Object value);
        @ValidJsonSchema(SCHEMA) boolean map(Map<String, Object> value);
        @ValidJsonSchema(SCHEMA) boolean jsonObject(JsonObject value);
        @ValidJsonSchema(SCHEMA) boolean pojo(Bean value);
    }
}
