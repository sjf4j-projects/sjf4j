package org.sjf4j.compiler;

import org.junit.jupiter.api.Test;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class SchemaCompilerTest {
    @Test
    void directValidation() {
        assertTrue(SchemaCompiler.isAvailable());
        SchemaCompiler.Validator validator = SchemaCompiler.compile(
                "{\"type\":\"object\",\"required\":[\"age\"],\"properties\":{\"age\":{\"type\":\"integer\",\"minimum\":18}}}");
        assertTrue(validator.isValid(Collections.singletonMap("age", 18)));
        assertFalse(validator.isValid(Collections.singletonMap("age", 17)));
        assertFalse(validator.isValid(null));
        assertFalse(validator.isValid(Collections.emptyMap()));
        assertTrue(SchemaCompiler.compile("true").isValid(null));
        assertFalse(SchemaCompiler.compile("false").isValid(null));
    }

    @Test
    void externalResourcesAreIsolated() {
        String schema = "{\"$ref\":\"https://example.test/common\"}";
        SchemaCompiler.Validator strings = SchemaCompiler.compile(schema,
                "{\"https://example.test/common\":{\"type\":\"string\"}}", false);
        SchemaCompiler.Validator integers = SchemaCompiler.compile(schema,
                "{\"https://example.test/common\":{\"type\":\"integer\"}}", false);
        assertTrue(strings.isValid("abc"));
        assertFalse(strings.isValid(3));
        assertTrue(integers.isValid(3));
        assertFalse(integers.isValid("abc"));
        assertNotSame(strings.getClass().getClassLoader(), integers.getClass().getClassLoader());
    }

    @Test
    void explicitFallbackRetainsResources() {
        String schema = "{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                + "\"unevaluatedProperties\":false}";
        assertThrows(CompilationException.class, () -> SchemaCompiler.compile(schema));
        SchemaCompiler.Validator validator = SchemaCompiler.compile(schema, "", true);
        assertTrue(validator.isValid(Collections.singletonMap("a", 1)));
        assertFalse(validator.isValid(Collections.singletonMap("c", 1)));
    }

    @Test
    void diagnosticsAndLargeResource() {
        assertThrows(CompilationException.class, () -> SchemaCompiler.compile("{broken"));
        StringBuilder schema = new StringBuilder("{\"type\":\"integer\",\"description\":\"");
        for (int i = 0; i < 70000; i++) schema.append('a');
        schema.append("\"}");
        assertTrue(SchemaCompiler.compile(schema.toString()).isValid(1));
    }

    @Test
    void strictFormatIsPassedThrough() {
        SchemaCompiler.Validator validator = SchemaCompiler.compile(
                "{\"type\":\"string\",\"format\":\"email\"}");
        assertTrue(validator.isValid("not-an-email", false));
        assertFalse(validator.isValid("not-an-email", true));
    }
}
