package org.sjf4j.compiler;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.Backend;
import org.sjf4j.NodeConfig;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.ValidationException;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ValidatorCompilerTest {
    private static final String SCHEMA = "{\"type\":\"object\",\"required\":[\"id\"],"
            + "\"properties\":{\"id\":{\"type\":\"integer\",\"minimum\":2}},"
            + "\"additionalProperties\":false}";

    @Test
    void nodeOperationsAreCompiledIndependently() {
        DynamicValidator validator = DynamicCompiler.compileValidator(SCHEMA);
        assertTrue(validator.isValid(java.util.Collections.singletonMap("id", 2)));
        assertFalse(validator.isValid(java.util.Collections.singletonMap("id", 1)));
        assertEquals(1, validator.getClass().getInterfaces()[0].getDeclaredMethods().length);
        assertThrows(UnsupportedOperationException.class,
                () -> validator.requireValid(java.util.Collections.singletonMap("id", 2)));

        DynamicValidator require = DynamicCompiler.compileRequireValidator(SCHEMA);
        assertDoesNotThrow(() -> require.requireValid(java.util.Collections.singletonMap("id", 2)));
        assertThrows(ValidationException.class,
                () -> require.requireValid(java.util.Collections.singletonMap("id", 1)));
        assertEquals(1, require.getClass().getInterfaces()[0].getDeclaredMethods().length);
        assertThrows(UnsupportedOperationException.class,
                () -> require.isValid(java.util.Collections.singletonMap("id", 2)));
        assertThrows(UnsupportedOperationException.class,
                () -> require.isValid(java.util.Collections.singletonMap("id", 2)));
    }

    @Test
    void streamingOperationsSupportAllSerializedInputs() throws NoSuchMethodException {
        DynamicStreamingValidator validator = DynamicCompiler.compileStreamingValidator(SCHEMA, Backend.SIMPLE);
        String valid = "{\"id\":2}";
        byte[] bytes = valid.getBytes(UTF_8);
        assertTrue(validator.isValid(valid));
        assertTrue(validator.isValid(bytes));
        assertTrue(validator.isValid(new StringReader(valid)));
        assertTrue(validator.isValid(new ByteArrayInputStream(bytes)));

        String invalid = "{\"id\":1}";
        assertFalse(validator.isValid(invalid));
        assertFalse(validator.isValid(invalid.getBytes(UTF_8)));
        assertFalse(validator.isValid(new StringReader(invalid)));
        assertFalse(validator.isValid(new ByteArrayInputStream(invalid.getBytes(UTF_8))));
        Class<?> declaration = validator.getClass().getInterfaces()[0];
        assertEquals(2, declaration.getDeclaredMethods().length);
        assertEquals(1, java.util.Arrays.stream(declaration.getDeclaredMethods())
                .filter(method -> java.lang.reflect.Modifier.isAbstract(method.getModifiers()))
                .count());
        assertNotNull(declaration.getDeclaredMethod("isValid", StreamingParser.class, boolean.class)
                .getAnnotation(ValidJsonSchema.class));
        assertThrows(UnsupportedOperationException.class, () -> validator.requireValid(valid));
    }

    @Test
    void streamingRequireOperationIsGeneratedSeparately() {
        DynamicStreamingValidator validator =
                DynamicCompiler.compileStreamingRequireValidator(SCHEMA, Backend.SIMPLE);
        String valid = "{\"id\":2}";
        assertDoesNotThrow(() -> validator.requireValid(valid));
        assertDoesNotThrow(() -> validator.requireValid(valid.getBytes(UTF_8)));
        assertDoesNotThrow(() -> validator.requireValid(new StringReader(valid)));
        assertDoesNotThrow(() -> validator.requireValid(new ByteArrayInputStream(valid.getBytes(UTF_8))));

        String invalid = "{\"id\":1}";
        assertThrows(ValidationException.class, () -> validator.requireValid(invalid));
        assertThrows(ValidationException.class, () -> validator.requireValid(invalid.getBytes(UTF_8)));
        assertThrows(ValidationException.class, () -> validator.requireValid(new StringReader(invalid)));
        assertThrows(ValidationException.class,
                () -> validator.requireValid(new ByteArrayInputStream(invalid.getBytes(UTF_8))));
        assertThrows(UnsupportedOperationException.class, () -> validator.isValid(valid));
    }

    @Test
    void streamingValidatorsShareBackendBindersAcrossClassLoaders() throws NoSuchMethodException {
        DynamicStreamingValidator first = DynamicCompiler.compileStreamingValidator(SCHEMA, Backend.JACKSON2);
        DynamicStreamingValidator second = DynamicCompiler.compileStreamingValidator(SCHEMA, Backend.JACKSON2);

        assertNotSame(first.getClass().getClassLoader(), second.getClass().getClassLoader());
        assertSame(((DynamicStreamingValidator.IsValid) first).inputBinder(),
                ((DynamicStreamingValidator.IsValid) second).inputBinder());
        assertSame(NodeConfig.EXACT_NUMBERS, ((DynamicStreamingValidator.IsValid) first).inputBinder().config());

        Class<?> firstApi = first.getClass().getInterfaces()[0];
        Class<?> secondApi = second.getClass().getInterfaces()[0];
        String firstRef = firstApi.getDeclaredMethod("isValid", StreamingParser.class, boolean.class)
                .getAnnotation(ValidJsonSchema.class).ref();
        String secondRef = secondApi.getDeclaredMethod("isValid", StreamingParser.class, boolean.class)
                .getAnnotation(ValidJsonSchema.class).ref();
        assertNotEquals(firstRef, secondRef);
        assertEquals("org.sjf4j.compiler.generated", firstApi.getPackage().getName());
        assertEquals("org.sjf4j.compiler.generated", secondApi.getPackage().getName());
        assertTrue(validatorClassName(first).startsWith("org.sjf4j.compiler.generated.Validator_"));
        assertTrue(validatorClassName(second).startsWith("org.sjf4j.compiler.generated.Validator_"));
        assertTrue(firstRef.startsWith("classpath:/META-INF/sjf4j/validators/"), firstRef);
        assertTrue(secondRef.startsWith("classpath:/META-INF/sjf4j/validators/"), secondRef);
        assertTrue(firstRef.endsWith("/schema.json"), firstRef);
        assertTrue(secondRef.endsWith("/schema.json"), secondRef);
        assertNotNull(firstApi.getClassLoader().getResourceAsStream(firstRef.substring("classpath:/".length())));
        assertNotNull(secondApi.getClassLoader().getResourceAsStream(secondRef.substring("classpath:/".length())));
    }

    private static String validatorClassName(DynamicStreamingValidator validator) {
        return validator.getClass().getName();
    }

    @Test
    void generatedParserEntryPointUsesExternalBindingsDuringFallback() throws Exception {
        String schema = "{\"$ref\":\"https://example.test/evaluated\"}";
        String external = "{\"https://example.test/evaluated\":{"
                + "\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                + "\"unevaluatedProperties\":false}}";
        DynamicStreamingValidator validator = DynamicCompiler.compileStreamingRequireValidator(
                schema, external, SchemaDialect.DRAFT_2020_12, Backend.SIMPLE, true);
        Method parserEntry = validator.getClass().getMethod(
                "requireValid", StreamingParser.class, boolean.class);
        Method declaration = validator.getClass().getInterfaces()[0].getMethod(
                "requireValid", StreamingParser.class, boolean.class);
        ValidJsonSchema annotation = declaration.getAnnotation(ValidJsonSchema.class);
        assertTrue(annotation.ref().startsWith("classpath:/META-INF/sjf4j/validators/"), annotation.ref());
        assertTrue(annotation.externalSchemasRef().startsWith(
                "classpath:/META-INF/sjf4j/validators/"), annotation.externalSchemasRef());
        ClassLoader loader = validator.getClass().getClassLoader();
        assertNotNull(loader.getResourceAsStream(annotation.ref().substring("classpath:/".length())));
        assertNotNull(loader.getResourceAsStream(annotation.externalSchemasRef().substring("classpath:/".length())));

        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS)
                .createParser("{\"a\":1}".getBytes(UTF_8))) {
            assertDoesNotThrow(() -> parserEntry.invoke(validator, parser, false));
        }

        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS)
                .createParser("{\"c\":1}".getBytes(UTF_8))) {
            InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                    () -> parserEntry.invoke(validator, parser, false));
            assertInstanceOf(ValidationException.class, failure.getCause());
        }
    }

    @Test
    void sharedStreamingParserRetainsExternalBindingsInFallback() {
        String schema = "{\"$ref\":\"https://example.test/evaluated\"}";
        String external = "{\"https://example.test/evaluated\":{"
                + "\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                + "\"unevaluatedProperties\":false}}";
        DynamicStreamingValidator validator = DynamicCompiler.compileStreamingRequireValidator(
                schema, external, SchemaDialect.DRAFT_2020_12, Backend.SIMPLE, true);

        assertDoesNotThrow(() -> validator.requireValid(new StringReader("{\"a\":1}")));
        assertThrows(ValidationException.class, () -> validator.requireValid("{\"c\":1}".getBytes(UTF_8)));
    }
}
