package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.exception.RegexRejectedException;
import org.sjf4j.regex.Regex;
import org.sjf4j.regex.RegexEngine;
import org.sjf4j.schema.ValidationResult;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorRegexEngineTest {
    static final class CountingEngine implements RegexEngine {
        final AtomicInteger compilations = new AtomicInteger();

        @Override
        public Regex create(String expression, int flags) {
            compilations.incrementAndGet();
            // Intentionally invalid in the JDK; the user engine defines its meaning.
            Regex delegate = RegexEngine.JDK_ENGINE.create(
                    "*custom\\s".equals(expression) ? "a" : expression, flags);
            return new Regex() {
                @Override public String expression() { return expression; }
                @Override
                public boolean matches(String input) {
                    throw new AssertionError("Schema uses find");
                }

                @Override
                public boolean find(String input) {
                    if ("reject".equals(input)) throw new RegexRejectedException("budget exceeded");
                    return delegate.find(input);
                }
            };
        }
    }

    private static final String STRING = "{\"type\":\"string\",\"pattern\":\"*custom\\\\s\"}";
    private static final String OBJECT =
            "{\"patternProperties\":{\"*custom\\\\s\":{\"pattern\":\"*custom\\\\s\"}},\"additionalProperties\":false}";
    private static final String REF = "{\"$ref\":\"https://example.test/custom\"}";
    private static final String EXTERNAL =
            "{\"https://example.test/custom\":{\"pattern\":\"*custom\\\\s\"}}";

    @CompiledValidator
    public interface Direct {
        CountingEngine CUSTOM = new CountingEngine();

        @ValidJsonSchema(STRING)
        boolean string(String value);

        @ValidJsonSchema(OBJECT)
        boolean object(Object value);

        @ValidJsonSchema(value = REF, externalSchemas = EXTERNAL)
        boolean external(Object value);
    }

    @CompiledValidator(fallback = true)
    public interface Fallback {
        CountingEngine CUSTOM = new CountingEngine();

        @ValidJsonSchema(value = REF, externalSchemas = EXTERNAL)
        ValidationResult validate(Object value);
    }

    @CompiledValidator(fallback = true)
    public interface Default {
        @ValidJsonSchema("{\"pattern\":\"\\\\p{Letter}\\\\s\"}")
        boolean direct(String value);

        @ValidJsonSchema("{\"pattern\":\"\\\\p{Letter}\\\\s\"}")
        ValidationResult fallback(String value);
    }

    @CompiledValidator(fallback = true)
    public interface Formats {
        CountingEngine CUSTOM = new CountingEngine();

        @ValidJsonSchema("{\"type\":\"string\",\"format\":\"regex\"}")
        boolean direct(String value, boolean strictFormat);

        @ValidJsonSchema("{\"type\":\"string\",\"format\":\"regex\"}")
        ValidationResult fallback(String value, boolean strictFormat);
    }

    @Test
    void formatRegexUsesInterfaceEngineInDirectAndFallback() {
        Formats validator = CompiledInstances.create(Formats.class);
        assertEquals(0, Formats.CUSTOM.compilations.get());
        assertTrue(validator.direct("[", false));
        assertTrue(validator.fallback("[", false).isValid());
        assertEquals(0, Formats.CUSTOM.compilations.get());
        assertTrue(validator.direct("*custom\\s", true));
        assertTrue(validator.fallback("*custom\\s", true).isValid());
        assertFalse(validator.direct("[", true));
        assertFalse(validator.fallback("[", true).isValid());
        assertEquals(4, Formats.CUSTOM.compilations.get());
    }

    @Test
    void defaultEngineNormalizesBothDirectAndFallback() {
        Default validator = CompiledInstances.create(Default.class);
        assertTrue(validator.direct("a\u00a0"));
        assertFalse(validator.direct("a"));
        assertTrue(validator.fallback("a\u00a0").isValid());
        assertFalse(validator.fallback("a").isValid());
    }

    @Test
    void customEngineCompilesDirectPredicatesOnce() {
        Direct validator = CompiledInstances.create(Direct.class);
        int initialized = Direct.CUSTOM.compilations.get();
        assertEquals(4, initialized);
        for (int i = 0; i < 2; i++) {
            assertTrue(validator.string("bar"));
            assertFalse(validator.string("xyz"));
            assertTrue(validator.object(Map.of("cat", "bar")));
            assertFalse(validator.object(Map.of("cat", "xyz")));
            assertFalse(validator.object(Map.of("xyz", "bar")));
            assertTrue(validator.external("bar"));
            assertFalse(validator.external("xyz"));
        }
        assertThrows(RegexRejectedException.class, () -> validator.string("reject"));
        assertEquals(initialized, Direct.CUSTOM.compilations.get());
    }

    @Test
    void fallbackUsesInterfaceEngineForExternalReferences() {
        Fallback validator = CompiledInstances.create(Fallback.class);
        assertTrue(validator.validate("bar").isValid());
        int initialized = Fallback.CUSTOM.compilations.get();
        assertEquals(1, initialized);
        assertFalse(validator.validate("xyz").isValid());
        assertThrows(RegexRejectedException.class, () -> validator.validate("reject"));
        assertEquals(initialized, Fallback.CUSTOM.compilations.get());
    }
}
