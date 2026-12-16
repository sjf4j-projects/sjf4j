package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorStreamingTest {
    static final String RECORDS = """
            {"type":"array","minItems":1,"maxItems":2,"items":{
              "type":"object","required":["id"],"additionalProperties":false,
              "properties":{"id":{"type":"integer","minimum":2},"name":{"type":"string","minLength":2}}
            }}
            """;
    static final String UNIQUE = "{\"items\":{\"uniqueItems\":true}}";

    static final String ROOT_REF = """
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
    static final String NESTED_REF = """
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

    @CompiledValidator(backend = Backend.SIMPLE)
    public interface Direct {
        @ValidJsonSchema(RECORDS) boolean valid(@Input String json);
        @ValidJsonSchema(RECORDS) boolean bytes(@Input byte[] json);
        @ValidJsonSchema(RECORDS) void requireValid(Reader reader);
        @ValidJsonSchema(RECORDS) boolean stream(InputStream input);
        @ValidJsonSchema(RECORDS) boolean node(Object value);
        @ValidJsonSchema(ROOT_REF) boolean rootRef(@Input String json);
        @ValidJsonSchema(NESTED_REF) boolean nestedRef(@Input String json);
    }

    @CompiledValidator(backend = Backend.SIMPLE, fallback = true)
    public interface Fallback {
        @ValidJsonSchema(UNIQUE) boolean unique(@Input String json);
    }

    @Test
    void directValidation() {
        Direct validator = CompiledInstances.create(Direct.class);
        String json = "[{\"id\":2.0,\"name\":\"ab\"}]";
        assertTrue(validator.valid(json));
        assertTrue(validator.bytes(json.getBytes(UTF_8)));
        assertTrue(validator.stream(new ByteArrayInputStream(json.getBytes(UTF_8))));
        assertDoesNotThrow(() -> validator.requireValid(new StringReader(json)));
        assertFalse(validator.node(json));
        assertFalse(validator.valid("[{}]"));
        assertFalse(validator.valid("[{\"id\":2.5}]"));
        assertFalse(validator.valid("[{\"id\":2,\"extra\":0}]"));
        ValidationException failure = assertThrows(ValidationException.class,
                () -> validator.requireValid(new StringReader("[{\"id\":2,\"name\":\"a\"}]")));
        assertEquals("/0/name", failure.getResult().getLastError().getInstancePs().rootedPointerExpr());
    }

    @Test
    void referencesAreInlinedIntoSinglePassStreamingChecks() {
        Direct validator = CompiledInstances.create(Direct.class);
        assertTrue(validator.rootRef("{\"id\":1}"));
        assertFalse(validator.rootRef("{\"id\":0}"));
        assertFalse(validator.rootRef("{\"id\":1.5}"));
        assertTrue(validator.nestedRef("[{\"id\":1},{\"id\":2}]"));
        assertFalse(validator.nestedRef("[{\"id\":1},{\"id\":0}]"));
        assertFalse(validator.nestedRef("[{\"id\":1},{}]"));
    }

    @Test
    void localMaterialization() {
        Fallback validator = CompiledInstances.create(Fallback.class);
        assertTrue(validator.unique("[[1,2],[1,2]]"));
        assertFalse(validator.unique("[[1,2],[1,1.0]]"));
    }
}
