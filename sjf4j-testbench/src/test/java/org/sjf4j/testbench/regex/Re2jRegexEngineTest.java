package org.sjf4j.testbench.regex;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.annotation.path.CompiledNavigator;
import org.sjf4j.annotation.path.FindByPath;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.regex.RegexGuard;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.PlanningOptions;
import org.sjf4j.schema.SchemaException;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;
import org.sjf4j.schema.ValidationResult;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class Re2jRegexEngineTest {
    private static final RegexEngine ENGINE = new Re2jRegexEngine();
    private static final String PATH = "$[?@.name =~ /^a/i].name";
    private static final String MATCH = "$[?match(@.name, @.pattern)].name";
    private static final String SEARCH = "$[?search(@.name, @.pattern)].name";
    private static final String SCHEMA = "{\"patternProperties\":{\"^x\":{\"pattern\":\"(a+)+\"}},\"additionalProperties\":false}";

    @CompiledNavigator
    public interface Navigator {
        RegexEngine ENGINE = new Re2jRegexEngine();

        @FindByPath(PATH)
        List<Object> operator(JsonArray root);

        @FindByPath(MATCH)
        List<Object> match(JsonArray root);

        @FindByPath(SEARCH)
        List<Object> search(JsonArray root);
    }

    @CompiledValidator(fallback = true)
    public interface Validator {
        RegexEngine ENGINE = new Re2jRegexEngine();

        @ValidJsonSchema(SCHEMA)
        boolean direct(Object value);

        @ValidJsonSchema(SCHEMA)
        ValidationResult fallback(Object value);
    }

    @Test
    void flagsAndMatchOperations() {
        Regex regex = ENGINE.create("ab", Pattern.CASE_INSENSITIVE);
        assertEquals("ab", regex.expression());
        assertTrue(regex.matches("AB"));
        assertFalse(regex.matches("xAB"));
        assertTrue(regex.find("xAB"));
        assertTrue(ENGINE.create("^ab$", Pattern.MULTILINE).find("x\nab\ny"));
        assertTrue(ENGINE.create("a.b", Pattern.DOTALL).matches("a\nb"));
        assertThrows(RegexCompileException.class,
                () -> ENGINE.create("a", Pattern.UNICODE_CASE));
        assertThrows(RegexCompileException.class,
                () -> ENGINE.create("a", Pattern.LITERAL));
    }

    @Test
    void runtimeAndCompiledNavigation() {
        JsonArray input = JsonArray.of(
                JsonObject.of("name", "Alice", "pattern", "A.*"),
                JsonObject.of("name", "bar", "pattern", "a"),
                JsonObject.of("name", "Bob", "pattern", "(?=B)"));
        Navigator navigator = CompiledInstances.create(Navigator.class);
        assertEquals(List.of("Alice"), JsonPath.parse(PATH, ENGINE).find(input, Object.class));
        assertEquals(List.of("Alice"), navigator.operator(input));
        assertEquals(List.of("Alice"), JsonPath.parse(MATCH, ENGINE).find(input, Object.class));
        assertEquals(List.of("Alice"), navigator.match(input));
        assertEquals(List.of("Alice", "bar"), JsonPath.parse(SEARCH, ENGINE).find(input, Object.class));
        assertEquals(List.of("Alice", "bar"), navigator.search(input));
    }

    @Test
    void runtimeAndCompiledValidationUseCustomEngine() {
        SchemaRegistry registry = new SchemaRegistry(
                PlanningOptions.builder().regexEngine(ENGINE).build());
        SchemaPlan plan = JsonSchema.fromJson(SCHEMA).formulate(registry);
        Validator validator = CompiledInstances.create(Validator.class);
        Map<String, Object> valid = Map.of("x", "bar");
        Map<String, Object> invalid = Map.of("x", "xyz");
        Map<String, Object> unknown = Map.of("y", "bar");
        for (Map<String, Object> value : List.of(valid, invalid, unknown)) {
            boolean expected = value == valid;
            assertEquals(expected, plan.isValid(value));
            assertEquals(expected, validator.direct(value));
            assertEquals(expected, validator.fallback(value).isValid());
        }
    }

    @Test
    void unsupportedSyntaxAndOptionalGuard() {
        for (String expression : List.of("[", "(?=a)", "(a)\\1")) {
            RegexCompileException e = assertThrows(RegexCompileException.class,
                    () -> ENGINE.create(expression));
            assertInstanceOf(com.google.re2j.PatternSyntaxException.class, e.getCause());
        }
        SchemaRegistry registry = new SchemaRegistry(
                PlanningOptions.builder().regexEngine(ENGINE).build());
        assertThrows(SchemaException.class, () -> JsonSchema.fromJson(
                "{\"pattern\":\"(?=a)\"}").formulate(registry));
        assertTrue(ENGINE.create("(a+)+").matches("aaa"));
        assertThrows(RegexRejectedException.class,
                () -> ENGINE.guardedBy(RegexGuard.DEFAULT).create("(a+)+"));
    }
}
