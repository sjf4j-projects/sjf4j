package org.sjf4j.testbench.schema.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;

import java.io.Reader;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

class StreamingValidatorCoverageTest {
    private static final String OBJECT = """
            {"type":"object","$ref":"#/$defs/base",
             "$defs":{"base":{"properties":{"id":{"type":"integer"}},"required":["id"]}},
             "allOf":[{"properties":{"name":{"type":"string"}},"required":["name"]}],
             "unevaluatedProperties":false}
            """;
    private static final String ARRAY = """
            {"prefixItems":[true],"contains":{"type":"string"},
             "minContains":1,"maxContains":2,"unevaluatedItems":false}
            """;
    private static final String DYNAMIC = """
            {"items":{"anyOf":[
                {"properties":{"a":{"type":"integer"}},"required":["a"]},
                {"properties":{"b":{"type":"string"}},"required":["b"]}],
                "unevaluatedProperties":false}}
            """;

    @CompiledValidator
    public interface Direct {
        @ValidJsonSchema(OBJECT)
        boolean object(@Input String input);

        @ValidJsonSchema(ARRAY)
        boolean array(Reader input);
    }

    @CompiledValidator(fallback = true)
    public interface Hybrid {
        @ValidJsonSchema(DYNAMIC)
        boolean array(@Input String input);
    }

    @Test
    void combinesStaticCoverageAndContains() {
        Direct direct = CompiledInstances.create(Direct.class);
        assertTrue(direct.object("{\"name\":\"a\",\"id\":1}"));
        assertFalse(direct.object("{\"name\":\"a\",\"id\":1,\"extra\":null}"));
        assertFalse(direct.object("{\"name\":\"a\"}"));
        assertTrue(direct.array(new StringReader("[1,\"a\",\"b\"]")));
        assertFalse(direct.array(new StringReader("[1,2,\"a\"]")));
        assertFalse(direct.array(new StringReader("[1]")));
    }

    @Test
    void delegatesOnlyTheDynamicItem() {
        Hybrid hybrid = CompiledInstances.create(Hybrid.class);
        assertTrue(hybrid.array("[{\"a\":1},{\"b\":\"x\"},{\"a\":2,\"b\":\"y\"}]"));
        assertFalse(hybrid.array("[{\"a\":1},{\"a\":1,\"b\":0}]"));
    }
}
