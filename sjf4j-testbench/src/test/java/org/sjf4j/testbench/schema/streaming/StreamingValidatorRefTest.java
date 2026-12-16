package org.sjf4j.testbench.schema.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;

import static org.junit.jupiter.api.Assertions.*;

/** Local static $ref targets should compile into the existing streaming checks. */
class StreamingValidatorRefTest {
    private static final String ROOT_REF = """
            {
              "$defs": {
                "record": {
                  "type": "object",
                  "required": ["id"],
                  "additionalProperties": false,
                  "properties": {
                    "id": {"$ref": "#/$defs/positiveInteger"}
                  }
                },
                "positiveInteger": {"type": "integer", "minimum": 1}
              },
              "$ref": "#/$defs/record"
            }
            """;

    private static final String NESTED_REF = """
            {
              "type": "array",
              "items": {"$ref": "#/$defs/record"},
              "$defs": {
                "record": {
                  "type": "object",
                  "required": ["id"],
                  "properties": {
                    "id": {"$ref": "#/$defs/positiveInteger"}
                  }
                },
                "positiveInteger": {"type": "integer", "minimum": 1}
              }
            }
            """;

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(ROOT_REF)
        boolean root(@Input String json);

        @ValidJsonSchema(NESTED_REF)
        boolean nested(@Input String json);
    }

    @Test
    void resolvesRootAndNestedLocalReferencesWithoutFallback() {
        Checks validator = CompiledInstances.create(Checks.class);

        assertTrue(validator.root("{\"id\":1}"));
        assertFalse(validator.root("{\"id\":0}"));
        assertFalse(validator.root("{\"id\":1.5}"));
        assertFalse(validator.root("{}"));
        assertFalse(validator.root("{\"id\":1,\"extra\":true}"));

        assertTrue(validator.nested("[{\"id\":1},{\"id\":2}]"));
        assertFalse(validator.nested("[{\"id\":1},{\"id\":0}]"));
        assertFalse(validator.nested("[{\"id\":1.5}]"));
        assertFalse(validator.nested("[{}]"));
    }
}
