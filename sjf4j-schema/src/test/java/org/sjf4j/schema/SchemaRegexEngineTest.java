package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.RegexCompileException;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.regex.RegexGuard;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SchemaRegexEngineTest {

    private static SchemaRegistry registry(RegexEngine engine) {
        return new SchemaRegistry(PlanningOptions.builder().regexEngine(engine).build());
    }

    private static Regex translated(String expression, String replacement, int flags) {
        Regex delegate = RegexEngine.JDK_ENGINE.create(replacement, flags);
        return new Regex() {
            @Override public String expression() { return expression; }
            @Override public boolean matches(String input) { return delegate.matches(input); }
            @Override public boolean find(String input) { return delegate.find(input); }
        };
    }

    @Test
    void defaultEngineAndNullRejection() {
        assertSame(Ecma262RegexEngine.DEFAULT, PlanningOptions.DEFAULT.getRegexEngine());
        assertThrows(NullPointerException.class, () -> PlanningOptions.builder().regexEngine(null));
    }

    @Test
    void patternAndPatternPropertiesUseFindAndCompileOnlyDuringPlanning() {
        List<String> compiled = new ArrayList<>();
        RegexEngine engine = (expression, flags) -> {
            assertEquals(0, flags);
            compiled.add(expression);
            return translated(expression, expression.equals("custom") ? "a" : expression, flags);
        };
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"patternProperties\":{\"custom\":{\"pattern\":\"custom\"}},\"additionalProperties\":false}")
                .formulate(registry(engine));
        assertEquals(2, compiled.size());
        assertTrue(plan.isValid(Collections.singletonMap("cat", "bar")));
        assertFalse(plan.isValid(Collections.singletonMap("cat", "xyz")));
        assertFalse(plan.isValid(Collections.singletonMap("xyz", "bar")));
        assertTrue(plan.validate(Collections.singletonMap("cat", "bar")).isValid());
        assertEquals(2, compiled.size());
    }

    @Test
    void defaultEnginePreservesEcma262Normalization() {
        String expression = "\\p{Letter}\\s";
        Regex regex = Ecma262RegexEngine.DEFAULT.create(expression);
        assertEquals(expression, regex.expression());
        assertTrue(regex.matches("a\u00a0"));
        SchemaPlan patternProperties = JsonSchema.fromJson(
                "{\"patternProperties\":{\"\\\\s\":true}}").formulate();
        Evaluator.PropertiesEvaluator properties = (Evaluator.PropertiesEvaluator) patternProperties.evaluators()[0];
        assertTrue(properties.patternProperties().containsKey("\\s"));
        SchemaPlan plan = JsonSchema.fromJson("{\"pattern\":\"\\\\p{Letter}\\\\s\"}").formulate();
        assertTrue(plan.isValid("a\u00a0"));
        assertFalse(plan.isValid("a"));
        assertTrue(Ecma262RegexEngine.JDK_ENGINE.create("\\ca").matches("\u0001"));
        assertTrue(Ecma262RegexEngine.JDK_ENGINE.create("\\S").matches("a"));
        assertFalse(Ecma262RegexEngine.JDK_ENGINE.create("\\S").matches("\u00a0"));
    }

    @Test
    void formatRegexUsesSelectedEngineOnlyWhenAsserted() {
        List<String> expressions = new ArrayList<>();
        RegexEngine engine = (expression, flags) -> {
            assertEquals(0, flags);
            expressions.add(expression);
            if ("reject".equals(expression)) throw new RegexRejectedException("policy");
            if (!"*custom\\s".equals(expression)) throw new RegexCompileException("invalid");
            return new Regex() {
                @Override public String expression() { return expression; }
                @Override public boolean matches(String input) { throw new AssertionError("syntax only"); }
                @Override public boolean find(String input) { throw new AssertionError("syntax only"); }
            };
        };
        SchemaPlan plan = JsonSchema.fromJson("{\"format\":\"regex\"}").formulate(registry(engine));
        assertTrue(plan.isValid("invalid", false));
        assertTrue(expressions.isEmpty());
        assertTrue(plan.isValid("*custom\\s", true));
        assertFalse(plan.isValid("invalid", true));
        assertFalse(plan.validate("invalid", false, true).isValid());
        assertThrows(RegexRejectedException.class, () -> plan.isValid("reject", true));
        assertEquals(java.util.Arrays.asList("*custom\\s", "invalid", "invalid", "reject"), expressions);
        assertSame(FormatValidator.EMAIL, FormatValidator.of("email", engine));
        IllegalStateException unexpected = new IllegalStateException("engine bug");
        RegexEngine broken = (expression, flags) -> { throw unexpected; };
        assertSame(unexpected, assertThrows(IllegalStateException.class, () ->
                FormatValidator.of("regex", broken).validate("a")));
    }

    @Test
    void defaultRegexFormatPreservesEscapeChecksAndGuard() {
        assertFalse(FormatValidator.REGEX.validate("\\a"));
        assertThrows(RegexCompileException.class, () -> Ecma262RegexEngine.JDK_ENGINE.create("\\a"));
        assertThrows(SchemaException.class, () ->
                JsonSchema.fromJson("{\"pattern\":\"\\\\a\"}").formulate());
        assertTrue(FormatValidator.REGEX.validate("\\cA"));
        assertTrue(FormatValidator.REGEX.validate("\\p{Letter}"));
        assertFalse(FormatValidator.REGEX.validate("["));
        assertThrows(RegexRejectedException.class, () -> FormatValidator.REGEX.validate("(a+)+"));
        assertTrue(FormatValidator.of("regex", Ecma262RegexEngine.JDK_ENGINE).validate("(a+)+"));
        assertTrue(FormatValidator.of("regex", RegexEngine.JDK_ENGINE).validate("\\a"));
    }

    @Test
    void customEngineReceivesOriginalExpressions() {
        List<String> compiled = new ArrayList<>();
        RegexEngine engine = (expression, flags) -> {
            compiled.add(expression);
            return translated(expression, "a", flags);
        };
        SchemaPlan plan = JsonSchema.fromJson(
                "{\"patternProperties\":{\"\\\\p{Letter}\":{\"pattern\":\"\\\\s\"}},\"additionalProperties\":false}")
                .formulate(registry(engine));
        assertEquals(2, compiled.size());
        assertTrue(compiled.contains("\\p{Letter}"));
        assertTrue(compiled.contains("\\s"));
        assertTrue(plan.isValid(Collections.singletonMap("cat", "bar")));
        assertFalse(plan.isValid(Collections.singletonMap("cat", "xyz")));
    }

    @Test
    void guardReceivesOriginalExpressionBeforeNormalization() {
        List<String> checked = new ArrayList<>();
        RegexEngine guarded = Ecma262RegexEngine.JDK_ENGINE.guardedBy(
                (expression, flags) -> checked.add(expression));
        SchemaPlan plan = JsonSchema.fromJson("{\"pattern\":\"\\\\s\"}").formulate(registry(guarded));
        assertEquals(Collections.singletonList("\\s"), checked);
        assertTrue(plan.isValid("\u00a0"));
    }

    @Test
    void externalResourcesAreRecompiledWithTheResolvingRegistryEngine() {
        URI external = URI.create("https://example.test/regex");
        JsonSchema schema = JsonSchema.fromJson("{\"$defs\":{\"target\":{\"pattern\":\"original\"}}}");
        SchemaRegistry source = new SchemaRegistry();
        SchemaPlan original = source.register(external, schema);
        List<String> compiled = new ArrayList<>();
        SchemaRegistry local = registry((expression, flags) -> {
            compiled.add(expression);
            return translated(expression, "replacement", flags);
        });
        local.indexRegistry(source);
        URI target = URI.create(external + "#/$defs/target");
        SchemaPlan imported = local.resolve(target);
        assertNotSame(original, local.resolve(external));
        assertTrue(source.resolve(target).isValid("original"));
        assertFalse(imported.isValid("original"));
        assertTrue(imported.isValid("replacement"));
        SchemaPlan root = JsonSchema.fromJson("{\"$ref\":\"" + target + "\"}").formulate(local);
        assertTrue(root.isValid("replacement"));
        assertFalse(root.isValid("original"));
        assertEquals(Collections.singletonList("original"), compiled);
        assertSame(imported, local.resolve(target));
    }

    @Test
    void defaultGuardRejectsBothKeywordsAndCanBeDisabled() {
        for (String schema : new String[]{
                "{\"pattern\":\"(a+)+\"}",
                "{\"patternProperties\":{\"(a+)+\":true}}"
        }) {
            assertThrows(RegexRejectedException.class, () -> JsonSchema.fromJson(schema).formulate());
            assertDoesNotThrow(() -> JsonSchema.fromJson(schema)
                    .formulate(registry(Ecma262RegexEngine.JDK_ENGINE)));
        }
    }

    @Test
    void rejectionDoesNotBecomeAValidationMismatch() {
        SchemaRegistry guarded = registry(Ecma262RegexEngine.JDK_ENGINE.guardedBy(RegexGuard.DEFAULT));
        assertThrows(RegexRejectedException.class, () ->
                JsonSchema.fromJson("{\"pattern\":\"(a+)+\"}").formulate(guarded));
        assertThrows(RegexRejectedException.class, () ->
                JsonSchema.fromJson("{\"patternProperties\":{\"(a+)+\":true}}").formulate(guarded));

        RegexEngine limited = (expression, flags) -> new Regex() {
            @Override public String expression() { return expression; }
            @Override
            public boolean matches(String input) {
                throw new AssertionError("Schema uses find");
            }

            @Override
            public boolean find(String input) {
                throw new RegexRejectedException("budget exceeded");
            }
        };
        SchemaPlan plan = JsonSchema.fromJson("{\"not\":{\"pattern\":\"a\"}}").formulate(registry(limited));
        assertThrows(RegexRejectedException.class, () -> plan.isValid("a"));
        assertThrows(RegexRejectedException.class, () -> plan.validate("a"));
    }

    @Test
    void unexpectedEngineFailuresAreNotInvalidRegexErrors() {
        IllegalArgumentException unexpected = new IllegalArgumentException("engine bug");
        SchemaRegistry broken = registry((expression, flags) -> { throw unexpected; });
        assertSame(unexpected, assertThrows(IllegalArgumentException.class,
                () -> JsonSchema.fromJson("{\"pattern\":\"a\"}").formulate(broken)));
        assertSame(unexpected, assertThrows(IllegalArgumentException.class,
                () -> JsonSchema.fromJson("{\"patternProperties\":{\"a\":true}}").formulate(broken)));
    }

    @Test
    void invalidOrUnsupportedExpressionsRetainKeywordDiagnostics() {
        SchemaException failure = assertThrows(SchemaException.class, () ->
                JsonSchema.fromJson("{\"pattern\":\"[\"}").formulate());
        assertTrue(failure.getMessage().contains("keyword=/pattern"));
        SchemaRegistry unsupported = registry((expression, flags) -> {
            throw new RegexCompileException("unsupported");
        });
        failure = assertThrows(SchemaException.class, () ->
                JsonSchema.fromJson("{\"patternProperties\":{\"a\":true}}").formulate(unsupported));
        assertTrue(failure.getMessage().contains("keyword=/patternProperties/a"));
        assertInstanceOf(RegexCompileException.class, failure.getCause());
    }
}
