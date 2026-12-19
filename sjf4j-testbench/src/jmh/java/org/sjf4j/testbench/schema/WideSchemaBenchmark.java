package org.sjf4j.testbench.schema;

import org.openjdk.jmh.annotations.*;
import org.sjf4j.annotation.schema.*;
import org.sjf4j.CompiledInstances;
import java.util.*;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class WideSchemaBenchmark {
    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema("{\"type\":\"object\",\"properties\":{\"child\":{\"type\":\"object\",\"properties\":{\"p0\":{\"type\":\"string\",\"minLength\":2},\"p1\":{\"type\":\"string\",\"minLength\":2},\"p2\":{\"type\":\"string\",\"minLength\":2},\"p3\":{\"type\":\"string\",\"minLength\":2},\"p4\":{\"type\":\"string\",\"minLength\":2},\"p5\":{\"type\":\"string\",\"minLength\":2},\"p6\":{\"type\":\"string\",\"minLength\":2},\"p7\":{\"type\":\"string\",\"minLength\":2},\"p8\":{\"type\":\"string\",\"minLength\":2},\"p9\":{\"type\":\"string\",\"minLength\":2},\"p10\":{\"type\":\"string\",\"minLength\":2},\"p11\":{\"type\":\"string\",\"minLength\":2},\"p12\":{\"type\":\"string\",\"minLength\":2},\"p13\":{\"type\":\"string\",\"minLength\":2},\"p14\":{\"type\":\"string\",\"minLength\":2},\"p15\":{\"type\":\"string\",\"minLength\":2},\"p16\":{\"type\":\"string\",\"minLength\":2},\"p17\":{\"type\":\"string\",\"minLength\":2},\"p18\":{\"type\":\"string\",\"minLength\":2},\"p19\":{\"type\":\"string\",\"minLength\":2},\"p20\":{\"type\":\"string\",\"minLength\":2},\"p21\":{\"type\":\"string\",\"minLength\":2},\"p22\":{\"type\":\"string\",\"minLength\":2},\"p23\":{\"type\":\"string\",\"minLength\":2},\"p24\":{\"type\":\"string\",\"minLength\":2},\"p25\":{\"type\":\"string\",\"minLength\":2},\"p26\":{\"type\":\"string\",\"minLength\":2},\"p27\":{\"type\":\"string\",\"minLength\":2},\"p28\":{\"type\":\"string\",\"minLength\":2},\"p29\":{\"type\":\"string\",\"minLength\":2},\"p30\":{\"type\":\"string\",\"minLength\":2},\"p31\":{\"type\":\"string\",\"minLength\":2}}},\"items\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"p0\":{\"type\":\"string\",\"minLength\":2},\"p1\":{\"type\":\"string\",\"minLength\":2},\"p2\":{\"type\":\"string\",\"minLength\":2},\"p3\":{\"type\":\"string\",\"minLength\":2},\"p4\":{\"type\":\"string\",\"minLength\":2},\"p5\":{\"type\":\"string\",\"minLength\":2},\"p6\":{\"type\":\"string\",\"minLength\":2},\"p7\":{\"type\":\"string\",\"minLength\":2},\"p8\":{\"type\":\"string\",\"minLength\":2},\"p9\":{\"type\":\"string\",\"minLength\":2},\"p10\":{\"type\":\"string\",\"minLength\":2},\"p11\":{\"type\":\"string\",\"minLength\":2},\"p12\":{\"type\":\"string\",\"minLength\":2},\"p13\":{\"type\":\"string\",\"minLength\":2},\"p14\":{\"type\":\"string\",\"minLength\":2},\"p15\":{\"type\":\"string\",\"minLength\":2},\"p16\":{\"type\":\"string\",\"minLength\":2},\"p17\":{\"type\":\"string\",\"minLength\":2},\"p18\":{\"type\":\"string\",\"minLength\":2},\"p19\":{\"type\":\"string\",\"minLength\":2},\"p20\":{\"type\":\"string\",\"minLength\":2},\"p21\":{\"type\":\"string\",\"minLength\":2},\"p22\":{\"type\":\"string\",\"minLength\":2},\"p23\":{\"type\":\"string\",\"minLength\":2},\"p24\":{\"type\":\"string\",\"minLength\":2},\"p25\":{\"type\":\"string\",\"minLength\":2},\"p26\":{\"type\":\"string\",\"minLength\":2},\"p27\":{\"type\":\"string\",\"minLength\":2},\"p28\":{\"type\":\"string\",\"minLength\":2},\"p29\":{\"type\":\"string\",\"minLength\":2},\"p30\":{\"type\":\"string\",\"minLength\":2},\"p31\":{\"type\":\"string\",\"minLength\":2}}}}}}")
        boolean wide(Map<String, Object> value);
        @ValidJsonSchema("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2}}}")
        boolean small(Map<String, Object> value);
    }

    private Checks checks;
    private Map<String, Object> wide;
    private Map<String, Object> small;

    @Setup
    public void setup() {
        checks = CompiledInstances.create(Checks.class);
        Map<String, Object> child = new LinkedHashMap<>();
        for (int i = 0; i < 32; i++) child.put("p" + i, "value");
        wide = Map.of("child", child, "items", List.of(child, child, child, child));
        small = Map.of("name", "value");
        if (!checks.wide(wide) || !checks.small(small)) throw new AssertionError();
    }

    @Benchmark public boolean wide() { return checks.wide(wide); }
    @Benchmark public boolean small() { return checks.small(small); }
}
