package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.schema.JsonSchema;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class CompiledValidatorProjectionTest {
    static final String ITEM = "{\"allOf\":[{\"items\":{\"properties\":{\"x\":{\"type\":\"string\"}}}},"
            + "{\"items\":{\"maxProperties\":0}}]}";
    static final String PATTERN = "{\"patternProperties\":{\"^child$\":{\"properties\":{\"x\":{\"type\":\"string\"}},\"maxProperties\":0}}}";
    static final String RECURSIVE = "{\"$defs\":{\"node\":{\"properties\":{\"x\":{\"type\":\"string\"},"
            + "\"next\":{\"$ref\":\"#/$defs/node\"}}}},\"$ref\":\"#/$defs/node\"}";
    static final String HETEROGENEOUS = "{\"allOf\":[{\"prefixItems\":[{\"properties\":{\"x\":{\"type\":\"string\"}}}]},"
            + "{\"items\":{\"maxProperties\":0}}]}";

    public static final class Bean {
        public String x;
    }

    public static final class Recursive {
        public String x;
        public Recursive next;
    }

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(ITEM) boolean items(List<Bean> value);
        @ValidJsonSchema(PATTERN) boolean pattern(Object value);
        @ValidJsonSchema(RECURSIVE) boolean recursive(Recursive value);
    }

    @CompiledValidator(fallback = true)
    public interface VariableChecks {
        @ValidJsonSchema(HETEROGENEOUS) boolean items(Object value);
    }

    @Test
    void commonScopeAcrossArraysAndReferences() {
        Checks checks = CompiledInstances.create(Checks.class);
        List<Bean> values = Collections.singletonList(new Bean());
        assertTrue(JsonSchema.fromJson(ITEM).formulate().isValid(values));
        assertTrue(checks.items(values));
        assertTrue(DynamicCompiler.compileValidator(ITEM).isValid(values));

        Map<String, Bean> pattern = Collections.singletonMap("child", new Bean());
        assertTrue(JsonSchema.fromJson(PATTERN).formulate().isValid(pattern));
        assertTrue(checks.pattern(pattern));
        assertTrue(DynamicCompiler.compileValidator(PATTERN).isValid(pattern));

        Recursive recursive = new Recursive();
        recursive.next = new Recursive();
        assertTrue(JsonSchema.fromJson(RECURSIVE).formulate().isValid(recursive));
        assertTrue(checks.recursive(recursive));
        assertTrue(DynamicCompiler.compileValidator(RECURSIVE).isValid(recursive));
    }

    @Test
    void variableSuffixUsesWholeMethodFallback() {
        VariableChecks checks = CompiledInstances.create(VariableChecks.class);
        assertTrue(checks.items(Collections.singletonList(new Bean())));
        assertFalse(checks.items(List.of(new Bean(), new Bean())));
        assertFalse(checks.items(Collections.singletonList(Collections.singletonMap("x", null))));
    }
}
