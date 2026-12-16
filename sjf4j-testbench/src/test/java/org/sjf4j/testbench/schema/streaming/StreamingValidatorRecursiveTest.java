package org.sjf4j.testbench.schema.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;

import java.io.Reader;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

class StreamingValidatorRecursiveTest {
    private static final String TREE = """
            {"type":"object","required":["id"],"properties":{
              "id":{"type":"integer","minimum":1},
              "children":{"type":"array","items":{"$ref":"#"}}
            }}
            """;
    private static final String LINK = """
            {"$ref":"#/$defs/link","$defs":{"link":{"anyOf":[
              {"type":"null"},
              {"type":"object","required":["value","next"],"properties":{
                "value":{"type":"string","format":"email"},
                "next":{"$ref":"#/$defs/link"}
              }}
            ]}}}
            """;

    @CompiledValidator
    public interface Checks {
        @ValidJsonSchema(TREE)
        boolean tree(@Input String json);

        @ValidJsonSchema(TREE)
        void requireTree(Reader input);

        @ValidJsonSchema(LINK)
        boolean link(@Input String json, boolean strict);
    }

    @Test
    void returnsToTheNextSiblingAfterARecursiveCall() {
        Checks checks = CompiledInstances.create(Checks.class);
        String tree = """
                {"children":[{"children":[{"id":3}],"id":2},{"id":4}],"id":1}
                """;
        assertTrue(checks.tree(tree));
        assertFalse(checks.tree(tree.replace("3", "0")));
        assertFalse(checks.tree(tree.replace("4", "0")));
        assertFalse(checks.tree(tree.replace("1", "0")));
        checks.requireTree(new StringReader(tree));
        assertThrows(ValidationException.class, () -> checks.requireTree(new StringReader(tree.replace("3", "0"))));
    }

    @Test
    void preservesStrictFormatAcrossNullableReferences() {
        Checks checks = CompiledInstances.create(Checks.class);
        String link = """
                {"next":{"next":null,"value":"bad"},"value":"user@example.org"}
                """;
        assertTrue(checks.link("null", true));
        assertTrue(checks.link(link, false));
        assertFalse(checks.link(link, true));
        assertFalse(checks.link(link.replace("null", "[]"), false));
    }
}
