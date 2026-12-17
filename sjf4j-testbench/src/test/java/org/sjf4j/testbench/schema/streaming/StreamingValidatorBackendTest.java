package org.sjf4j.testbench.schema.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.ValidationException;
import org.sjf4j.schema.ValidationResult;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class StreamingValidatorBackendTest {
    private static final String DIRECT = """
            {"type":"object","$ref":"#/$defs/base",
             "$defs":{"base":{"required":["id"],"properties":{"id":{"type":"integer","minimum":9223372036854775808}}}},
             "allOf":[{"required":["name","amount"],"properties":{
               "name":{"type":"string","minLength":2},
               "amount":{"type":"number","minimum":1.00000000000000001}}}],
             "unevaluatedProperties":false}
            """;
    private static final String RECURSIVE = """
            {"type":"object","properties":{"next":{"$ref":"#"},"id":{"type":"integer"}},
             "required":["id"],"additionalProperties":false}
            """;
    private static final String CONTAINS = """
            {"prefixItems":[true],"contains":{"type":"string"},
             "minContains":1,"maxContains":2,"unevaluatedItems":false}
            """;
    private static final String HYBRID = """
            {"type":"array","items":{"type":"object","required":["values","end"],
             "properties":{"values":{"type":"array","uniqueItems":true},
                           "end":{"const":true}},"additionalProperties":false}}
            """;
    private static final String DYNAMIC = """
            {"items":{"anyOf":[
                {"properties":{"a":{"type":"integer"}},"required":["a"]},
                {"properties":{"b":{"type":"string"}},"required":["b"]}],
                "unevaluatedProperties":false}}
            """;

    public interface Direct {
        @ValidJsonSchema(DIRECT) boolean text(@Input String input);
        @ValidJsonSchema(DIRECT) boolean bytes(@Input byte[] input);
        @ValidJsonSchema(DIRECT) void reader(Reader input);
        @ValidJsonSchema(DIRECT) boolean stream(InputStream input);
        @ValidJsonSchema(RECURSIVE) boolean recursive(@Input String input);
        @ValidJsonSchema(CONTAINS) boolean contains(@Input String input);
        @ValidJsonSchema("{\"type\":\"string\",\"format\":\"date\"}")
        boolean format(@Input String input, boolean strictFormat);
        @ValidJsonSchema("{\"enum\":[null,false,true,\"ok\",1.00000000000000001,9223372036854775808]}")
        boolean literal(@Input String input);
        @ValidJsonSchema("true") boolean any(@Input String input);
    }

    public interface Hybrid {
        @ValidJsonSchema(HYBRID) boolean local(@Input String input);
        @ValidJsonSchema(HYBRID) void requireLocal(InputStream input);
        @ValidJsonSchema(DYNAMIC) boolean dynamic(@Input byte[] input);
        @ValidJsonSchema(DYNAMIC) ValidationResult result(Reader input);
    }

    @CompiledValidator(backend = Backend.JACKSON2) public interface Jackson2Direct extends Direct {}
    @CompiledValidator(backend = Backend.JACKSON3) public interface Jackson3Direct extends Direct {}
    @CompiledValidator(backend = Backend.GSON) public interface GsonDirect extends Direct {}
    @CompiledValidator(backend = Backend.FASTJSON2) public interface Fastjson2Direct extends Direct {}
    @CompiledValidator(backend = Backend.JSONP) public interface JsonpDirect extends Direct {}
    @CompiledValidator(backend = Backend.SIMPLE) public interface SimpleDirect extends Direct {}

    @CompiledValidator(backend = Backend.JACKSON2, fallback = true) public interface Jackson2Hybrid extends Hybrid {}
    @CompiledValidator(backend = Backend.JACKSON3, fallback = true) public interface Jackson3Hybrid extends Hybrid {}
    @CompiledValidator(backend = Backend.GSON, fallback = true) public interface GsonHybrid extends Hybrid {}
    @CompiledValidator(backend = Backend.FASTJSON2, fallback = true) public interface Fastjson2Hybrid extends Hybrid {}
    @CompiledValidator(backend = Backend.JSONP, fallback = true) public interface JsonpHybrid extends Hybrid {}
    @CompiledValidator(backend = Backend.SIMPLE, fallback = true) public interface SimpleHybrid extends Hybrid {}

    @Test
    void directValidationAcrossBackends() {
        for (Class<? extends Direct> type : List.of(Jackson2Direct.class, Jackson3Direct.class,
                GsonDirect.class, Fastjson2Direct.class, JsonpDirect.class, SimpleDirect.class)) {
            String backend = type.getSimpleName();
            Direct validator = CompiledInstances.create(type);
            String valid = "{\"name\":\"a😀\",\"amount\":1.00000000000000001,\"id\":9223372036854775808}";
            checkInputKinds(validator, valid, true, backend);
            checkInputKinds(validator, valid.replace("1.00000000000000001", "1.0"), false, backend);
            checkInputKinds(validator, valid.replace("9223372036854775808", "9223372036854775807"), false, backend);
            checkInputKinds(validator, valid.replace("a😀", "😀"), false, backend);
            checkInputKinds(validator, valid.replace("\"id\":", "\"extra\":0,\"id\":"), false, backend);
            checkInputKinds(validator, "null", false, backend);
            checkInputKinds(validator, "{}", false, backend);
            assertTrue(validator.recursive("{\"id\":1,\"next\":{\"id\":2,\"next\":{\"id\":3}}}"), backend);
            assertFalse(validator.recursive("{\"id\":1,\"next\":{\"id\":2.5}}"), backend);
            assertTrue(validator.contains("[0,\"a\",\"b\"]"), backend);
            assertFalse(validator.contains("[0,1,\"a\"]"), backend);
            assertFalse(validator.contains("[0,\"a\",\"b\",\"c\"]"), backend);
            assertTrue(validator.format("\"invalid\"", false), backend);
            assertFalse(validator.format("\"invalid\"", true), backend);
            assertTrue(validator.format("\"2024-02-29\"", true), backend);
            for (String literal : List.of("null", "false", "true", "\"o\\u006b\"", "1.000000000000000010",
                    "9223372036854775808")) {
                assertTrue(validator.literal(literal), backend + " / " + literal);
            }
            for (String literal : List.of("\"false\"", "[]", "1.0", "9223372036854775809")) {
                assertFalse(validator.literal(literal), backend + " / " + literal);
            }
            assertTrue(validator.any("null"), backend);
        }
    }

    private static void checkInputKinds(Direct validator, String input, boolean expected, String backend) {
        byte[] bytes = input.getBytes(UTF_8);
        String label = backend + " / " + input;
        assertEquals(expected, validator.text(input), label);
        assertEquals(expected, validator.bytes(bytes), label);
        assertEquals(expected, validator.stream(new ByteArrayInputStream(bytes)), label);
        if (expected) assertDoesNotThrow(() -> validator.reader(new StringReader(input)), label);
        else assertThrows(ValidationException.class, () -> validator.reader(new StringReader(input)), label);
    }

    @Test
    void fallbackValidationAcrossBackends() {
        for (Class<? extends Hybrid> type : List.of(Jackson2Hybrid.class, Jackson3Hybrid.class,
                GsonHybrid.class, Fastjson2Hybrid.class, JsonpHybrid.class, SimpleHybrid.class)) {
            String backend = type.getSimpleName();
            Hybrid validator = CompiledInstances.create(type);
            String valid = "[{\"values\":[1,1.00000000000000001],\"end\":true},"
                    + "{\"values\":[{\"n\":1},{\"n\":2}],\"end\":true}]";
            String repeated = valid.replace("1.00000000000000001", "1.0");
            String invalidSibling = valid.replace("\"end\":true", "\"end\":false");
            assertTrue(validator.local(valid), backend);
            assertFalse(validator.local(repeated), backend);
            assertFalse(validator.local(invalidSibling), backend);
            assertDoesNotThrow(() -> validator.requireLocal(new ByteArrayInputStream(valid.getBytes(UTF_8))), backend);
            assertThrows(ValidationException.class,
                    () -> validator.requireLocal(new ByteArrayInputStream(repeated.getBytes(UTF_8))), backend);
            String dynamicValid = "[{\"a\":1},{\"b\":\"x\"},{\"a\":2,\"b\":\"y\"}]";
            String dynamicInvalid = "[{\"a\":1},{\"a\":2,\"b\":0}]";
            assertTrue(validator.dynamic(dynamicValid.getBytes(UTF_8)), backend);
            assertFalse(validator.dynamic(dynamicInvalid.getBytes(UTF_8)), backend);
            assertTrue(validator.result(new StringReader(dynamicValid)).isValid(), backend);
            ValidationResult result = validator.result(new StringReader(dynamicInvalid));
            assertFalse(result.isValid(), backend);
            assertFalse(result.getErrors().isEmpty(), backend);
        }
    }
}
