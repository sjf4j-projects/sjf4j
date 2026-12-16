package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.Backend;
import org.sjf4j.compiler.DynamicCompiler;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.ValidationException;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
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

    @Test
    void streamingValidatorAcceptsSerializedInputs() {
        DynamicStreamingValidator validator =
                DynamicCompiler.compileStreamingValidator(SCHEMA, Backend.SIMPLE);
        String valid = "{\"id\":2}";
        byte[] validBytes = valid.getBytes(UTF_8);

        assertTrue(validator.isValid(valid));
        assertTrue(validator.isValid(validBytes));
        assertTrue(validator.isValid(new StringReader(valid)));
        assertTrue(validator.isValid(new ByteArrayInputStream(validBytes)));

        assertFalse(validator.isValid("{\"id\":1}"));
    }

    @Test
    void streamingRequireValidatorThrowsForInvalidInput() {
        DynamicStreamingValidator validator =
                DynamicCompiler.compileStreamingRequireValidator(SCHEMA, Backend.SIMPLE);

        assertDoesNotThrow(() -> validator.requireValid("{\"id\":2}"));
        assertThrows(ValidationException.class,
                () -> validator.requireValid("{\"id\":1}"));
    }
}
