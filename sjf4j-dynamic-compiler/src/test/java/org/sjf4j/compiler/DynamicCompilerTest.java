package org.sjf4j.compiler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import org.sjf4j.annotation.Backend;
import org.sjf4j.compiler.validator.DynamicStreamingValidator;
import org.sjf4j.compiler.validator.DynamicValidator;
import org.sjf4j.schema.ValidationException;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaDialect;
import org.sjf4j.schema.SchemaRegistry;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DynamicCompilerTest {

    private static TestValidator compile(String schema) {
        return new TestValidator(schema, "", SchemaDialect.DRAFT_2020_12, false);
    }

    private static TestValidator compile(String schema, SchemaDialect dialect) {
        return new TestValidator(schema, "", dialect, false);
    }

    private static TestValidator compile(String schema, String externalSchemas, boolean fallback) {
        return new TestValidator(schema, externalSchemas, SchemaDialect.DRAFT_2020_12, fallback);
    }

    private static TestValidator compile(String schema, String externalSchemas,
                                         SchemaDialect dialect, boolean fallback) {
        return new TestValidator(schema, externalSchemas, dialect, fallback);
    }

    /** Test adapter that compiles each operation through its independent public API. */
    private static final class TestValidator {
        private final String schema;
        private final String externalSchemas;
        private final SchemaDialect dialect;
        private final boolean fallback;
        private final DynamicValidator validator;
        private DynamicValidator requiring;

        TestValidator(String schema, String externalSchemas, SchemaDialect dialect, boolean fallback) {
            this.schema = schema;
            this.externalSchemas = externalSchemas;
            this.dialect = dialect;
            this.fallback = fallback;
            this.validator = DynamicCompiler.compileValidator(schema, externalSchemas, dialect, fallback);
        }

        boolean isValid(Object value) { return validator.isValid(value); }
        boolean isValid(Object value, boolean strictFormat) { return validator.isValid(value, strictFormat); }

        void requireValid(Object value) { requireValidator().requireValid(value); }
        void requireValid(Object value, boolean strictFormat) {
            requireValidator().requireValid(value, strictFormat);
        }

        DynamicValidator node() { return validator; }

        private DynamicValidator requireValidator() {
            if (requiring == null) {
                requiring = DynamicCompiler.compileRequireValidator(
                        schema, externalSchemas, dialect, fallback);
            }
            return requiring;
        }
    }

    @Test
    void directValidation() {
        assertTrue(JavaSourceCompiler.isAvailable());
        TestValidator validator = compile(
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
        assertTrue(compile("true").isValid(null));
        TestValidator reject = compile("false");
        assertFalse(reject.isValid(null));
        assertThrows(ValidationException.class, () -> reject.requireValid(null));
    }

    @Test
    void externalResourcesAreIsolated() {
        String schema = "{\"$ref\":\"https://example.test/common\"}";
        TestValidator strings = compile(schema,
                "{\"https://example.test/common\":{\"type\":\"string\"}}", false);
        TestValidator integers = compile(schema,
                "{\"https://example.test/common\":{\"type\":\"integer\"}}", false);
        assertTrue(strings.isValid("abc"));
        assertFalse(strings.isValid(3));
        assertTrue(integers.isValid(3));
        assertFalse(integers.isValid("abc"));
        assertNotSame(strings.node().getClass().getClassLoader(), integers.node().getClass().getClassLoader());
    }

    @Test
    void explicitFallbackRetainsResources() {
        String schema = "{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                + "\"unevaluatedProperties\":false}";
        assertThrows(CompilationException.class, () -> compile(schema));
        TestValidator validator = compile(schema, "", true);
        assertTrue(validator.isValid(Collections.singletonMap("a", 1)));
        assertFalse(validator.isValid(Collections.singletonMap("c", 1)));
        assertDoesNotThrow(() -> validator.requireValid(Collections.singletonMap("a", 1)));
        assertThrows(ValidationException.class, () -> validator.requireValid(Collections.singletonMap("c", 1)));
    }

    @Test
    void diagnosticsAndLargeResource() {
        assertThrows(CompilationException.class, () -> compile("{broken"));
        StringBuilder schema = new StringBuilder("{\"type\":\"integer\",\"description\":\"");
        for (int i = 0; i < 70000; i++) schema.append('a');
        schema.append("\"}");
        assertTrue(compile(schema.toString()).isValid(1));

        StringBuilder fallbackSchema = new StringBuilder(
                "{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                        + "\"unevaluatedProperties\":false,\"description\":\"");
        for (int i = 0; i < 70000; i++) fallbackSchema.append('b');
        fallbackSchema.append("\"}");
        DynamicValidator fallback = DynamicCompiler.compileValidator(
                fallbackSchema.toString(), "", SchemaDialect.DRAFT_2020_12, true);
        assertTrue(fallback.isValid(Collections.singletonMap("a", 1)));
    }

    @Test
    void fusedOptionalMembersAndSingletonTypesMatchRuntime() {
        String schema = "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\",\"minLength\":1},"
                + "\"n\":{\"type\":\"integer\",\"minimum\":18,\"maximum\":9223372036854775807},"
                + "\"union\":{\"type\":[\"string\",\"null\"],\"minLength\":2},"
                + "\"prohibited\":false}}";
        SchemaPlan runtime = JsonSchema.fromJson(schema).formulate();
        TestValidator compiled = compile(schema);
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
        TestValidator compiled = compile(schema);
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
        TestValidator optionalCheck = compile(optional);
        assertFalse(optionalCheck.isValid(value));
        value.remove("extra");
        assertTrue(optionalCheck.isValid(value));
    }

    @Test
    void defaultDialectAndExplicitSchemaOverride() {
        String schema = "{\"type\":\"array\",\"prefixItems\":[false]}";
        for (SchemaDialect dialect : SchemaDialect.values()) {
            TestValidator validator = compile(schema, dialect);
            Object value = Collections.singletonList(1);
            boolean expected = dialect != SchemaDialect.DRAFT_2020_12;
            assertEquals(expected, JsonSchema.fromJson(schema).formulate(new SchemaRegistry(dialect)).isValid(value));
            assertEquals(expected, validator.isValid(value));
            if (expected) assertDoesNotThrow(() -> validator.requireValid(value));
            else assertThrows(ValidationException.class, () -> validator.requireValid(value));
        }
        assertFalse(compile(schema).isValid(Collections.singletonList(1)));
        String explicit = "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + schema.substring(1);
        assertFalse(compile(explicit, SchemaDialect.DRAFT_07)
                .isValid(Collections.singletonList(1)));
    }

    @Test
    void defaultDialectReachesExternalDocumentsAndRuntimeFallback() {
        String schema = "{\"$ref\":\"https://example.test/common\"}";
        String external = "{\"https://example.test/common\":{\"type\":\"array\",\"prefixItems\":[false]}}";
        assertTrue(compile(schema, external, SchemaDialect.DRAFT_2019_09, false)
                .isValid(Collections.singletonList(1)));
        assertFalse(compile(schema, external, SchemaDialect.DRAFT_2020_12, false)
                .isValid(Collections.singletonList(1)));

        String fallback = "{\"anyOf\":[{\"properties\":{\"a\":{\"prefixItems\":[false]}}},"
                + "{\"properties\":{\"b\":true}}],\"unevaluatedProperties\":false}";
        assertThrows(CompilationException.class,
                () -> compile(fallback, SchemaDialect.DRAFT_2019_09));
        TestValidator validator = compile(fallback, "", SchemaDialect.DRAFT_2019_09, true);
        Object value = Collections.singletonMap("a", Collections.singletonList(1));
        assertTrue(validator.isValid(value));
        assertDoesNotThrow(() -> validator.requireValid(value));
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void exportsDynamicJavaSources(@TempDir Path directory) throws Exception {
        String property = "sjf4j.compiler.sourceDir";
        String previous = System.getProperty(property);
        Path sourceDir = previous == null || previous.trim().isEmpty()
                ? directory : java.nio.file.Paths.get(previous);
        try {
            if (previous == null || previous.trim().isEmpty()) {
                System.setProperty(property, sourceDir.toString());
            }
            TestValidator direct = compile("{\"type\":\"integer\"}");
            TestValidator fallback = compile(
                    "{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}],"
                            + "\"unevaluatedProperties\":false}", "", true);
            assertTrue(direct.isValid(1));
            assertTrue(fallback.isValid(Collections.singletonMap("a", 1)));
            for (TestValidator validator : new TestValidator[]{direct, fallback}) {
                Class<?> implementation = validator.node().getClass();
                Class<?> declaration = implementation.getInterfaces()[0];
                assertEquals("org.sjf4j.compiler.generated", declaration.getPackage().getName());
                assertTrue(implementation.getName().startsWith(
                        "org.sjf4j.compiler.generated.Validator_"), implementation.getName());
                Path input = directory.resolve(declaration.getName().replace('.', '/') + ".java");
                Path generated = directory.resolve(implementation.getName().replace('.', '/') + ".java");
                String original = new String(Files.readAllBytes(input), StandardCharsets.UTF_8);
                String output = new String(Files.readAllBytes(generated), StandardCharsets.UTF_8);
                assertTrue(original.contains("import org.sjf4j.annotation.schema.CompiledValidator;"), original);
                assertTrue(original.contains("@CompiledValidator("), original);
                assertFalse(original.contains("@org.sjf4j.annotation.schema.CompiledValidator"), original);
                assertTrue(output.contains("boolean isValid("));
                assertFalse(output.contains("void requireValid("));
                assertEquals(validator == fallback,
                        output.contains(".ROOT_") && output.contains(".isValid("), output);
                assertFalse(Files.exists(directory.resolve(
                        implementation.getName().replace('.', '/') + ".class")));
            }

            DynamicStreamingValidator streaming = DynamicCompiler.compileStreamingValidator(
                    "{\"type\":\"string\",\"format\":\"email\"}", Backend.SIMPLE);
            DynamicStreamingValidator streamingRequire = DynamicCompiler.compileStreamingRequireValidator(
                    "{\"type\":\"string\",\"format\":\"email\"}", Backend.SIMPLE);
            assertTrue(streaming.isValid("\"not-an-email\"", false));
            assertFalse(streaming.isValid("\"not-an-email\"", true));
            assertThrows(ValidationException.class, () -> streamingRequire.requireValid("\"not-an-email\"", true));
            for (DynamicStreamingValidator validator : new DynamicStreamingValidator[]{streaming, streamingRequire}) {
                Class<?> implementation = validator.getClass();
                String source = new String(Files.readAllBytes(directory.resolve(
                        implementation.getName().replace('.', '/') + ".java")), StandardCharsets.UTF_8);
                String operation = validator == streaming ? "isValid" : "requireValid";
                assertEquals(1, Arrays.stream(source.split("\n"))
                        .filter(line -> line.contains("parser.beginDocument();")).count(), source);
                assertEquals(0, Arrays.stream(source.split("\n"))
                        .filter(line -> line.contains("this." + operation + "(parser, _strictFormat)")).count(), source);
                assertFalse(source.contains("createParser("), source);
                assertFalse(source.contains("inputBinder"), source);
            }

            Class<?> streamingApi = streaming.getClass().getInterfaces()[0];
            String streamingDeclaration = new String(Files.readAllBytes(directory.resolve(
                    streamingApi.getName().replace('.', '/') + ".java")), StandardCharsets.UTF_8);
            assertTrue(streamingDeclaration.contains("import org.sjf4j.annotation.schema.CompiledValidator;"),
                    streamingDeclaration);
            assertTrue(streamingDeclaration.contains("import org.sjf4j.annotation.schema.ValidJsonSchema;"),
                    streamingDeclaration);
            assertTrue(streamingDeclaration.contains("import org.sjf4j.binding.StreamingParser;"),
                    streamingDeclaration);
            assertTrue(streamingDeclaration.contains("import org.sjf4j.compiler.validator.DynamicStreamingValidator;"),
                    streamingDeclaration);
            assertTrue(streamingDeclaration.contains("@CompiledValidator("), streamingDeclaration);
            assertTrue(streamingDeclaration.contains("@ValidJsonSchema("), streamingDeclaration);
            assertFalse(streamingDeclaration.contains("org.sjf4j.binding.StreamingParser parser"),
                    streamingDeclaration);
            assertFalse(streamingDeclaration.contains("@org.sjf4j.annotation.schema."), streamingDeclaration);

            String broken = "package fixture; public class Broken {";
            assertThrows(CompilationException.class, () -> JavaSourceCompiler.compile(
                    "fixture.Broken", broken, Collections.emptyMap()));
            assertEquals(broken, new String(Files.readAllBytes(
                    directory.resolve("fixture/Broken.java")), StandardCharsets.UTF_8));

            System.clearProperty(property);
            TestValidator disabled = compile("true");
            assertTrue(disabled.isValid(null));
            assertFalse(Files.exists(directory.resolve(
                    disabled.node().getClass().getName().replace('.', '/') + ".java")));
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void printsGeneratedStreamingValidatorSources(@TempDir Path directory) throws Exception {
        String property = "sjf4j.compiler.sourceDir";
        String previous = System.getProperty(property);
        try {
            System.setProperty(property, directory.toString());

            String schema = "{\"anyOf\":[{\"properties\":{\"a\":true}},"
                    + "{\"properties\":{\"b\":true}}],"
                    + "\"unevaluatedProperties\":false}";
            DynamicStreamingValidator validator = DynamicCompiler.compileStreamingValidator(
                    schema, "", SchemaDialect.DRAFT_2019_09, Backend.JACKSON2, true);
            assertTrue(validator.isValid("{\"a\":1}", false));
            assertFalse(validator.isValid("{\"c\":1}", false));

            Class<?> implementation = validator.getClass();
            Class<?> declaration = implementation.getInterfaces()[0];
            assertEquals("org.sjf4j.compiler.generated", declaration.getPackage().getName());
            assertTrue(implementation.getName().startsWith(
                    "org.sjf4j.compiler.generated.Validator_"), implementation.getName());
            Path interfaceSource = directory.resolve(declaration.getName().replace('.', '/') + ".java");
            Path implementationSource = directory.resolve(implementation.getName().replace('.', '/') + ".java");

            String api = new String(Files.readAllBytes(interfaceSource), StandardCharsets.UTF_8);
            String impl = new String(Files.readAllBytes(implementationSource), StandardCharsets.UTF_8);
            assertTrue(api.contains("package org.sjf4j.compiler.generated;"), api);
            assertTrue(api.contains("classpath:/META-INF/sjf4j/validators/"), api);
            assertTrue(api.contains("schema.json"), api);
            assertTrue(api.contains("BINDER = ") && api.contains(";\n\n    @Override default"), api);
            assertTrue(api.contains("inputBinder() { return BINDER; }\n\n    @ValidJsonSchema"), api);
            assertTrue(impl.contains("SchemaLoader.Local("), impl);
            assertTrue(impl.contains("Fallback.class.getClassLoader()"), impl);
            assertTrue(impl.contains("loader.load("), impl);
            assertFalse(impl.contains("StringBuilder schema0"), impl);
            System.out.println("\n===== Generated Validator Interface: " + interfaceSource + " =====");
            System.out.println(api);
            System.out.println("\n===== Generated Validator Implementation: " + implementationSource + " =====");
            System.out.println(impl);
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    @Test
    void strictFormatIsPassedThrough() {
        TestValidator validator = compile(
                "{\"type\":\"string\",\"format\":\"email\"}");
        assertTrue(validator.isValid("not-an-email", false));
        assertFalse(validator.isValid("not-an-email", true));
        assertDoesNotThrow(() -> validator.requireValid("not-an-email"));
        assertThrows(ValidationException.class, () -> validator.requireValid("not-an-email", true));
    }
}
