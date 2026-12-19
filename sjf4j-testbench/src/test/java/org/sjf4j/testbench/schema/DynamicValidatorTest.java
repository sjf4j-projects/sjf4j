package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.ValidationException;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Smoke tests for the public runtime-compiled validator APIs.
 */
final class DynamicValidatorTest {
    private static final String SCHEMA = """
            {
              "type": "object",
              "required": ["id"],
              "properties": {
                "id": { "type": "integer", "minimum": 2 }
              },
              "additionalProperties": false
            }
            """;

    @Test
    void nodeValidatorChecksMaterializedValues() {
        DynamicValidator validator = DynamicCompiler.compileValidator(SCHEMA);

        assertTrue(validator.isValid(Map.of("id", 2)));
        assertFalse(validator.isValid(Map.of("id", 1)));
        assertFalse(validator.isValid(Map.of("name", "missing id")));
    }

    @Test
    void nodeRequireValidatorThrowsForInvalidValues() {
        DynamicValidator validator = DynamicCompiler.compileRequireValidator(SCHEMA);

        assertDoesNotThrow(() -> validator.requireValid(Map.of("id", 2)));
        assertThrows(ValidationException.class,
                () -> validator.requireValid(Map.of("id", 1)));
    }

    public static class Pojo {
        public String x;
    }

    public static class Jojo extends org.sjf4j.JsonObject {
        public String x;
    }

    @Test
    void projectedPresenceAgreesWithRuntime() {
        String[] schemas = {
                "{\"properties\":{\"x\":{\"type\":\"string\"}},\"maxProperties\":0}",
                "{\"patternProperties\":{\"^x$\":{\"type\":\"string\"}},\"maxProperties\":0}",
                "{\"additionalProperties\":{\"type\":\"string\"},\"maxProperties\":0}",
                "{\"allOf\":[{\"properties\":{\"x\":{\"type\":\"string\"}}},{\"required\":[\"x\"]}]}",
                "{\"allOf\":[{\"properties\":{\"x\":{\"type\":\"string\"}}},{\"propertyNames\":false}]}",
                "{\"allOf\":[{\"properties\":{\"x\":{\"type\":\"string\"}}},{\"additionalProperties\":false}]}",
                "{\"properties\":{\"x\":{\"type\":[\"string\",\"null\"]}},\"required\":[\"x\"]}"
        };
        for (String schema : schemas) {
            var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            var compiled = DynamicCompiler.compileValidator(schema);
            var required = DynamicCompiler.compileRequireValidator(schema);
            for (Object value : new Object[]{new Pojo(), new Jojo(), java.util.Optional.of(new Pojo()),
                    java.util.Optional.of(new Jojo()), java.util.Collections.singletonMap("x", null)}) {
                boolean expected = plan.isValid(value);
                org.junit.jupiter.api.Assertions.assertEquals(expected, compiled.isValid(value), schema);
                if (expected) assertDoesNotThrow(() -> required.requireValid(value));
                else assertThrows(ValidationException.class, () -> required.requireValid(value));
            }
        }
    }

    public static class MixedPojo {
        public String x;
        public String y = "present";
        public java.util.Optional<String> z = java.util.Optional.empty();
    }

    @Test
    void projectedPropertyReadsWithEmptyAndNonEmptyMissingSets() {
        String schema = "{\"properties\":{\"x\":{\"type\":\"string\"},"
                + "\"y\":{\"type\":\"string\"}}}";
        var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        var compiled = DynamicCompiler.compileValidator(schema);
        var required = DynamicCompiler.compileRequireValidator(schema);
        MixedPojo bean = new MixedPojo();
        for (Object value : new Object[]{bean, Map.of("x", "value", "y", "present"),
                java.util.Collections.singletonMap("x", null)}) {
            boolean expected = plan.isValid(value);
            org.junit.jupiter.api.Assertions.assertEquals(expected, compiled.isValid(value));
            if (expected) assertDoesNotThrow(() -> required.requireValid(value));
            else assertThrows(ValidationException.class, () -> required.requireValid(value));
        }
        bean.x = "value";
        assertTrue(compiled.isValid(bean));
        assertDoesNotThrow(() -> required.requireValid(bean));
        var optional = DynamicCompiler.compileValidator("{\"properties\":{\"z\":{\"type\":\"string\"}}}");
        assertFalse(optional.isValid(bean)); // Optional.empty is explicit null.
    }
}
