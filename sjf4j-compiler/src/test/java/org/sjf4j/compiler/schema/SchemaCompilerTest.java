package org.sjf4j.compiler.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.compiler.CompilationException;
import org.sjf4j.schema.ValidationException;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Optional;
import java.util.Map;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class SchemaCompilerTest {
    @Test
    void directValidation() {
        assertTrue(SchemaCompiler.isAvailable());
        DynamicValidator validator = SchemaCompiler.compile(
                "{\"type\":\"object\",\"required\":[\"age\"],\"properties\":{\"age\":{\"type\":\"integer\",\"minimum\":18}}}");
        assertTrue(validator.isValid(Collections.singletonMap("age", 18)));
        assertFalse(validator.isValid(Collections.singletonMap("age", 17)));
        assertFalse(validator.isValid(null));
        assertFalse(validator.isValid(Collections.emptyMap()));
        assertDoesNotThrow(() -> validator.requireValid(Collections.singletonMap("age", 18)));
        ValidationException failure = assertThrows(ValidationException.class,
                () -> validator.requireValid(Collections.singletonMap("age", 17)));
        assertEquals("minimum", failure.getResult().getErrors().get(0).getKeyword());
        assertThrows(ValidationException.class, () -> validator.requireValid(null));
        assertTrue(SchemaCompiler.compile("true").isValid(null));
        DynamicValidator reject = SchemaCompiler.compile("false");
        assertFalse(reject.isValid(null));
        assertThrows(ValidationException.class, () -> reject.requireValid(null));
    }

    @Test
    void externalResourcesAreIsolated() {
        String schema = "{\"$ref\":\"https://example.test/common\"}";
        DynamicValidator strings = SchemaCompiler.compile(schema,
                "{\"https://example.test/common\":{\"type\":\"string\"}}", false);
        DynamicValidator integers = SchemaCompiler.compile(schema,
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
        DynamicValidator validator = SchemaCompiler.compile(schema, "", true);
        assertTrue(validator.isValid(Collections.singletonMap("a", 1)));
        assertFalse(validator.isValid(Collections.singletonMap("c", 1)));
        assertDoesNotThrow(() -> validator.requireValid(Collections.singletonMap("a", 1)));
        assertThrows(ValidationException.class, () -> validator.requireValid(Collections.singletonMap("c", 1)));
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
    void fusedOptionalMembersAndSingletonTypesMatchRuntime() {
        String schema = "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\",\"minLength\":1},"
                + "\"n\":{\"type\":\"integer\",\"minimum\":18,\"maximum\":9223372036854775807},"
                + "\"union\":{\"type\":[\"string\",\"null\"],\"minLength\":2},"
                + "\"prohibited\":false}}";
        SchemaPlan runtime = JsonSchema.fromJson(schema).formulate();
        DynamicValidator compiled = SchemaCompiler.compile(schema);
        for (Object n : new Object[]{null, 17, 18, 18.5, new BigDecimal("18.0"),
                Long.MAX_VALUE, new BigInteger("9223372036854775808"), Optional.of(18), Optional.empty()}) {
            Map<String, Object> value = new java.util.LinkedHashMap<>();
            value.put("id", "ok");
            value.put("n", n);
            value.put("union", null);
            boolean valid = runtime.isValid(value, false);
            assertEquals(valid, compiled.isValid(value), String.valueOf(n));
            if (valid) assertDoesNotThrow(() -> compiled.requireValid(value));
            else assertThrows(ValidationException.class, () -> compiled.requireValid(value));
        }
        assertTrue(compiled.isValid(Collections.singletonMap("id", "ok")));
        assertFalse(compiled.isValid(Collections.emptyMap()));
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        value.put("id", "ok");
        value.put("union", "x");
        assertFalse(compiled.isValid(value));
        value.put("union", null);
        assertTrue(compiled.isValid(value));
        value.put("prohibited", null);
        assertFalse(compiled.isValid(value));
    }

    @Test
    void closedRequiredObjectCardinalityMatchesRuntime() {
        String schema = "{\"type\":\"object\",\"required\":[\"a\",\"b\"],"
                + "\"properties\":{\"a\":true,\"b\":true},\"additionalProperties\":false}";
        SchemaPlan runtime = JsonSchema.fromJson(schema).formulate();
        DynamicValidator compiled = SchemaCompiler.compile(schema);
        Map<String, Object> value = new java.util.LinkedHashMap<>();
        value.put("a", null);
        value.put("b", Optional.empty());
        assertTrue(compiled.isValid(value));
        assertDoesNotThrow(() -> compiled.requireValid(value));
        value.put("extra", null);
        assertEquals(runtime.isValid(value, false), compiled.isValid(value));
        ValidationException error = assertThrows(ValidationException.class, () -> compiled.requireValid(value));
        assertEquals("additionalProperties", error.getResult().getErrors().get(0).getKeyword());
        value.remove("b");
        assertFalse(compiled.isValid(value));
        assertEquals("required", assertThrows(ValidationException.class,
                () -> compiled.requireValid(value)).getResult().getErrors().get(0).getKeyword());
        String optional = schema.replace("\"required\":[\"a\",\"b\"]", "\"required\":[\"a\"]");
        DynamicValidator optionalCheck = SchemaCompiler.compile(optional);
        assertFalse(optionalCheck.isValid(value));
        value.remove("extra");
        assertTrue(optionalCheck.isValid(value));
    }

    @Test
    void strictFormatIsPassedThrough() {
        DynamicValidator validator = SchemaCompiler.compile(
                "{\"type\":\"string\",\"format\":\"email\"}");
        assertTrue(validator.isValid("not-an-email", false));
        assertFalse(validator.isValid("not-an-email", true));
        assertDoesNotThrow(() -> validator.requireValid("not-an-email"));
        assertThrows(ValidationException.class, () -> validator.requireValid("not-an-email", true));
    }
}
