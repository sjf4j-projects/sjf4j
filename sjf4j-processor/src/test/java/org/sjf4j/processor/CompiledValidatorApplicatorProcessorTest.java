package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Generated boolean predicate and fallback contract for allOf / anyOf / not. */
class CompiledValidatorApplicatorProcessorTest {
    private static NavigatorTestCompiler.Result compile(String schema, boolean fallback)
            throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Validator.java",
                "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=" + fallback + ") public interface Validator { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Integer value); }");
        return NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
    }

    @Test
    void combinationAndSiblingsProduceBooleanHelpersWithoutSchemaPlan() throws Exception {
        String schema = "{\"type\":\"integer\",\"minimum\":0,"
                + "\"allOf\":[{\"type\":\"integer\",\"maximum\":30}],"
                + "\"anyOf\":[{\"const\":1},{\"const\":2}],"
                + "\"not\":{\"const\":2}}";
        NavigatorTestCompiler.Result result = compile(schema, false);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(generated.contains("private static boolean _matchesSchema"), generated);
        assertTrue(generated.contains(" || "), generated);
        assertTrue(generated.contains("return false;"), generated);
        assertFalse(generated.contains(".isValid("), generated);
        assertFalse(generated.contains("SchemaPlan"), generated);
    }

    @Test
    void plannedReferencesAndAllApplicatorsShareOneSiblingScope() throws Exception {
        String schema = "{\"$id\":\"https://example.test/root.json\","
                + "\"$defs\":{\"target\":{\"type\":\"integer\",\"minimum\":0},"
                + "\"nested\":{\"$id\":\"child.json\",\"$defs\":{\"limit\":{\"maximum\":9}},"
                + "\"$ref\":\"#/$defs/limit\"}},"
                + "\"$ref\":\"#/$defs/target\",\"minimum\":1,"
                + "\"allOf\":[{\"$ref\":\"child.json\"}],"
                + "\"anyOf\":[{\"const\":1},{\"const\":3},{\"const\":5}],"
                + "\"oneOf\":[{\"minimum\":3},{\"maximum\":3}],"
                + "\"if\":{\"const\":5},\"then\":{\"not\":{\"const\":5}},"
                + "\"else\":{\"maximum\":8}}";
        NavigatorTestCompiler.Result result = compile(schema, false);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains("SchemaPlan"));
        org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Validator_Impl");
            Object validator = implementation.getDeclaredConstructor().newInstance();
            java.lang.reflect.Method valid = implementation.getMethod("valid", Integer.class);
            for (Integer value : new Integer[]{null, -1, 0, 1, 2, 3, 5, 9, 10}) {
                assertEquals(runtime.isValid(value), valid.invoke(validator, value), String.valueOf(value));
            }
            assertEquals(true, valid.invoke(validator, 1));
            assertEquals(false, valid.invoke(validator, 3));
            assertEquals(false, valid.invoke(validator, 5));
        }
    }

    @Test
    void draft7RefDiscardsSiblingApplicators() throws Exception {
        String schema = "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                + "\"definitions\":{\"target\":{\"type\":\"integer\"}},"
                + "\"$ref\":\"#/definitions/target\",\"not\":true,\"allOf\":[false]}";
        NavigatorTestCompiler.Result result = compile(schema, false);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains("SchemaPlan"));
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Validator_Impl");
            Object validator = implementation.getDeclaredConstructor().newInstance();
            assertEquals(true, implementation.getMethod("valid", Integer.class).invoke(validator, 1));
            assertEquals(false, implementation.getMethod("valid", Integer.class).invoke(validator, (Object) null));
        }
    }

    @Test
    void allOfRetainsConstantFalseAndFollowingAssertions() throws Exception {
        String schema = "{\"allOf\":[false,{\"type\":\"integer\",\"minimum\":1}]}";
        NavigatorTestCompiler.Result result = compile(schema, false);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Validator_Impl.java");
        // The assertion after the constant-false branch must remain in the
        // semantic tree for the diagnostic emitter.
        assertTrue(generated.contains("value < 1L"), generated);
        assertFalse(generated.contains("SchemaPlan"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Validator_Impl");
            Object validator = implementation.getDeclaredConstructor().newInstance();
            assertFalse((Boolean) implementation.getMethod("valid", Integer.class)
                    .invoke(validator, Integer.valueOf(2)));
        }
    }

    @Test
    void unknownBranchIsRejectedWhenFallbackDisabled() throws Exception {
        for (String schema : new String[]{
                "{\"allOf\":[{\"type\":\"integer\",\"unevaluatedItems\":false}]}",
                "{\"anyOf\":[{\"type\":\"integer\"},{\"type\":\"integer\",\"unevaluatedItems\":false}]}",
                "{\"not\":{\"type\":\"integer\",\"unevaluatedItems\":false}}",
                "{\"allOf\":[{\"contains\":{\"type\":\"integer\"}}],\"unevaluatedItems\":false}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, false);
            assertFalse(result.success, schema + "\n" + result.diagnostics());
            assertTrue(result.diagnostics().contains("requires runtime fallback"),
                    schema + "\n" + result.diagnostics());
        }
    }

    @Test
    void assertionOnlyAllOfHasNoEvaluatedCoverage() throws Exception {
        String schema = "{\"allOf\":[{\"type\":\"integer\"}],\"unevaluatedItems\":false}";
        NavigatorTestCompiler.Result result = compile(schema, false);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains("SchemaPlan"));
        org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> implementation = loader.loadClass("fixture.Validator_Impl");
            Object validator = implementation.getDeclaredConstructor().newInstance();
            java.lang.reflect.Method valid = implementation.getMethod("valid", Integer.class);
            for (Integer value : new Integer[]{null, -1, 0, 1}) {
                assertEquals(runtime.isValid(value), valid.invoke(validator, value), String.valueOf(value));
            }
        }
    }

    @Test
    void isolatedApplicatorsWorkWithTrueFalseSubschemas() throws Exception {
        for (String schema : new String[]{
                "{\"allOf\":[true,false]}",
                "{\"anyOf\":[false,{\"const\":1}]}",
                "{\"not\":false}",
                "{\"not\":true}",
                "{\"allOf\":[{\"oneOf\":[{\"const\":1},{\"const\":2}]},{\"not\":{\"const\":3}}]}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, false);
            assertTrue(result.success, schema + "\n" + result.diagnostics());
            assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains("SchemaPlan"),
                    schema);
        }
    }
}
