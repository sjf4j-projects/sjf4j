package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Generated predicates for simple string/number/object/type keyword families. */
class CompiledValidatorRemainingKeywordsProcessorTest {
    private static NavigatorTestCompiler.Result compile(String schema, String javaType) throws Exception {
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Validator { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean validate(" + javaType + " value); }";
        return NavigatorTestCompiler.compile(Map.of("fixture/Validator.java", source),
                CodegenProcessor.class);
    }

    @Test
    void literalAndAnnotationTextDoNotChangeVocabularyEligibility() throws Exception {
        for (String schema : new String[]{
                "{\"const\":\"$vocabulary\"}",
                "{\"enum\":[\"format-assertion\",\"$vocabulary\"]}",
                "{\"type\":\"integer\",\"default\":{\"$schema\":\"https://example.test/ignored\","
                        + "\"$vocabulary\":{},\"$ref\":\"classpath:/ignored.json\"}}",
                "{\"type\":\"integer\",\"x-annotation\":{\"$ref\":\"classpath:/ignored.json\"}}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertTrue(result.success, schema + "\n" + result.diagnostics());
            assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains("SchemaPlan"));
        }
    }

    @Test
    void declaredVocabularyAndActiveContentStillRequireFallback() throws Exception {
        String vocabulary = "{\"$vocabulary\":{},\"type\":\"integer\"}";
        NavigatorTestCompiler.Result declared = compile(vocabulary, "Object");
        assertFalse(declared.success, declared.diagnostics());
        assertTrue(declared.diagnostics().contains("$vocabulary"), declared.diagnostics());

        String draft7 = "{\"$schema\":\"http://json-schema.org/draft-07/schema#\","
                + "\"contentEncoding\":\"base64\"}";
        NavigatorTestCompiler.Result content = compile(draft7, "Object");
        assertFalse(content.success, content.diagnostics());
        assertTrue(content.diagnostics().contains("contentEncoding"), content.diagnostics());

        NavigatorTestCompiler.Result annotation = compile(
                "{\"contentEncoding\":\"base64\"}", "Object");
        assertTrue(annotation.success, annotation.diagnostics());
    }

    @Test
    void patternCreatesOneStaticRegexAndUsesFind() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "{\"type\":\"string\",\"pattern\":\"ab[0-9]+\"}", "String");
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(output.contains("private static final Regex"), output);
        assertTrue(output.contains("compileRegex("), output);
        assertTrue(output.contains(".find("), output);
        assertFalse(output.contains(".matcher("), output);
        assertFalse(output.contains(".isValid("), output);
    }

    @Test
    void multipleOfUsesStaticDecimalDivisor() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "{\"type\":\"number\",\"multipleOf\":0.1}", "java.math.BigDecimal");
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(output.contains("private static final BigDecimal"), output);
        assertTrue(output.contains("Numbers.isMultipleOf("), output);
        assertTrue(output.contains(", 0L)"), output);
        assertFalse(output.contains(".isValid("), output);
    }

    @Test
    void homogeneousBooleanItemsWithoutListFastPathDoNotMaintainAnIndex() throws Exception {
        for (String type : new String[]{"Object", "int[]", "java.util.Set<Integer>"}) {
            NavigatorTestCompiler.Result result = compile(
                    "{\"items\":{\"minimum\":1}}", type);
            assertTrue(result.success, result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains("int index"), output);
            assertFalse(output.contains("index++"), output);
        }
    }

    @Test
    void nativeArrayPrefixUsesDirectIndexAndSeparateSuffix() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "{\"prefixItems\":[{\"minimum\":1},true],\"items\":{\"minimum\":5}}", "int[]");
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(output.contains("value[0]"), output);
        assertTrue(output.contains(" = 2;"), output);
        assertFalse(output.contains("index == "), output);
    }

    @Test
    void uniqueItemsSpecializesOnlySafeNativeArrays() throws Exception {
        for (String type : new String[]{"int[]", "long[]", "byte[]", "short[]", "char[]", "boolean[]"}) {
            NavigatorTestCompiler.Result result = compile("{\"uniqueItems\":true}", type);
            assertTrue(result.success, result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains("Nodes.hasDuplicateInArray("), output);
            if ("boolean[]".equals(type)) {
                assertTrue(output.contains(".length > 2"), output);
            } else {
                assertTrue(output.contains("[] table = new "), output);
                assertTrue(output.contains("values.length <= 8"), output);
            }
        }
        for (String type : new String[]{"Object", "double[]", "float[]", "String[]", "java.util.List<Integer>"}) {
            NavigatorTestCompiler.Result result = compile("{\"uniqueItems\":true}", type);
            assertTrue(result.success, result.diagnostics());
            assertTrue(result.generatedSource("fixture/Validator_Impl.java").contains("Nodes.hasDuplicateInArray("),
                    type);
        }
    }

    @Test
    void arraySizeIsReadOnceAndSharedAcrossKeywords() throws Exception {
        String schema = "{\"minItems\":1,\"maxItems\":4,\"contains\":true,"
                + "\"minContains\":1,\"maxContains\":3,\"prefixItems\":[true,true],\"items\":false}";
        for (String type : new String[]{"Object", "int[]", "java.util.List<Integer>", "java.util.Set<Integer>"}) {
            NavigatorTestCompiler.Result result = compile(schema, type);
            assertTrue(result.success, result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            String read = "Object".equals(type) ? "Nodes.sizeInArray("
                    : "int[]".equals(type) ? ".length" : ".size()";
            assertEquals(1, output.split(java.util.regex.Pattern.quote(read), -1).length - 1, output);
            assertFalse(output.contains("int matches"), output);
        }
    }

    @Test
    void vacuousMinimumDoesNotReadSizeOrIntroduceTraversal() throws Exception {
        for (String type : new String[]{"Object", "int[]", "java.util.List<Integer>"}) {
            NavigatorTestCompiler.Result result = compile("{\"minItems\":0}", type);
            assertTrue(result.success, result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains("sizeInArray("), output);
            assertFalse(output.contains(".size()"), output);
            assertFalse(output.contains(".length"), output);
            assertFalse(output.contains("iteratorInArray("), output);
        }
    }

    @Test
    void objectSizeAndTypeUnionAreDirect() throws Exception {
        for (String schema : new String[]{
                "{\"type\":\"object\",\"minProperties\":1,\"maxProperties\":3}",
                "{\"minProperties\":1,\"maxProperties\":3}",
                "{\"type\":[\"object\",\"string\",\"null\"]}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "java.util.Map<String,Object>");
            assertTrue(result.success, schema + "\n" + result.diagnostics());
            assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains(".isValid("),
                    schema);
        }
    }

    @Test
    void isolatedUnevaluatedKeywordsCompileDirectly() throws Exception {
        for (String schema : new String[]{
                "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},\"unevaluatedProperties\":false}",
                "{\"patternProperties\":{\"^x\":true},\"unevaluatedProperties\":{\"type\":\"integer\"}}",
                "{\"prefixItems\":[{\"type\":\"integer\"}],\"unevaluatedItems\":false}",
                "{\"prefixItems\":[true],\"unevaluatedItems\":{\"type\":\"string\"}}",
                "{\"properties\":{\"name\":{\"type\":\"string\"}},\"additionalProperties\":false,\"unevaluatedProperties\":false}",
                "{\"properties\":{\"name\":true},\"additionalProperties\":true,\"unevaluatedProperties\":false}",
                "{\"patternProperties\":{\"^x\":true},\"additionalProperties\":{\"type\":\"integer\"},\"unevaluatedProperties\":false}",
                "{\"items\":{\"type\":\"integer\"},\"unevaluatedItems\":false}",
                "{\"prefixItems\":[{\"type\":\"string\"}],\"items\":{\"type\":\"integer\"},\"unevaluatedItems\":false}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertTrue(result.success, schema + "\\n" + result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains(".isValid("), schema + "\\n" + output);
            assertFalse(output.contains("SchemaPlan"), schema + "\\n" + output);
        }
    }

    @Test
    void simpleAllOfCoverageCompilesWithoutRuntimeTracking() throws Exception {
        for (String schema : new String[]{
                "{\"properties\":{\"foo\":{\"type\":\"string\"}},\"allOf\":[{\"properties\":{\"bar\":{\"type\":\"string\"}}}],\"unevaluatedProperties\":false}",
                "{\"properties\":{\"foo\":{\"type\":\"string\"}},\"allOf\":[{\"patternProperties\":{\"^bar\":{\"type\":\"string\"}}}],\"unevaluatedProperties\":false}",
                "{\"properties\":{\"foo\":{\"type\":\"string\"}},\"allOf\":[{\"additionalProperties\":true}],\"unevaluatedProperties\":false}",
                "{\"prefixItems\":[{\"type\":\"string\"}],\"allOf\":[{\"prefixItems\":[true,{\"type\":\"number\"}]}],\"unevaluatedItems\":false}",
                "{\"allOf\":[{\"prefixItems\":[{\"type\":\"string\"}],\"items\":true}],\"unevaluatedItems\":false}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertTrue(result.success, schema + "\n" + result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains(".isValid("), output);
            assertFalse(output.contains("SchemaPlan"), output);
        }
    }

    @Test
    void conditionalCoverageStillRequiresFallback() throws Exception {
        for (String schema : new String[]{
                "{\"anyOf\":[{\"properties\":{\"foo\":true}},{\"properties\":{\"bar\":true}}],\"unevaluatedProperties\":false}",
                "{\"allOf\":[{\"anyOf\":[{\"properties\":{\"foo\":true}},{\"properties\":{\"bar\":true}}]}],\"unevaluatedProperties\":false}",
                "{\"allOf\":[{\"contains\":{\"type\":\"string\"}}],\"unevaluatedItems\":false}",
                "{\"items\":false,\"allOf\":[{\"prefixItems\":[true]}],\"unevaluatedItems\":false}",
                "{\"allOf\":[{\"unevaluatedProperties\":true}],\"unevaluatedProperties\":false}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertFalse(result.success, schema + "\n" + result.diagnostics());
        }
    }

    @Test
    void coverageNeutralApplicatorsCompileWithoutFallback() throws Exception {
        for (String schema : new String[]{
                "{\"allOf\":[true],\"unevaluatedItems\":false}",
                "{\"properties\":{\"foo\":{\"type\":\"string\"}},\"allOf\":[true],\"unevaluatedProperties\":false}",
                "{\"prefixItems\":[{\"const\":\"foo\"}],\"not\":{\"not\":{\"prefixItems\":[true,{\"const\":\"bar\"}]}},\"unevaluatedItems\":false}",
                "{\"properties\":{\"foo\":{\"type\":\"string\"}},\"not\":{\"not\":{\"properties\":{\"bar\":{\"const\":\"bar\"}},\"required\":[\"bar\"]}},\"unevaluatedProperties\":false}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertTrue(result.success, schema + "\n" + result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains(".isValid("), schema + "\n" + output);
            assertFalse(output.contains("SchemaPlan"), schema + "\n" + output);
        }
    }

    @Test
    void cyclicSameInstanceCoverageRequiresFallback() throws Exception {
        String schema = "{\"$ref\":\"#/$defs/loop\","
                + "\"$defs\":{\"loop\":{\"$ref\":\"#/$defs/loop\"}},"
                + "\"unevaluatedProperties\":false}";
        NavigatorTestCompiler.Result result = compile(schema, "Object");
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("$ref + unevaluatedProperties"), result.diagnostics());
    }

    @Test
    void combinationsRequiringEvaluationTrackingReportExactReason() throws Exception {
        for (String[] input : new String[][]{
                {"{\"allOf\":[{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}]}],\"unevaluatedProperties\":false}",
                        "allOf + unevaluatedProperties"},
                {"{\"$ref\":\"#/$defs/A\",\"$defs\":{\"A\":{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}]}},\"unevaluatedProperties\":false}",
                        "$ref + unevaluatedProperties"},
                {"{\"contains\":{\"type\":\"integer\"},\"unevaluatedItems\":false}",
                        "contains + unevaluatedItems"},
                {"{\"properties\":{\"nested\":{\"unevaluatedProperties\":false}}}",
                        "properties + unevaluatedProperties"}
        }) {
            NavigatorTestCompiler.Result result = compile(input[0], "Object");
            assertFalse(result.success, input[0]);
            assertTrue(result.diagnostics().contains(input[1]), result.diagnostics());
            assertTrue(result.diagnostics().contains("fallback=false"), result.diagnostics());
        }
    }
    @Test
    void fallbackTrueDoesNotEmitWarning() throws Exception {
        String schema = "{\"allOf\":[{\"anyOf\":[{\"properties\":{\"a\":true}},{\"properties\":{\"b\":true}}]}],\"unevaluatedProperties\":false}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=true) public interface Validator { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean validate(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Validator.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.diagnostics().contains("runtime fallback"), result.diagnostics());
        assertFalse(result.diagnostics().contains("WARNING"), result.diagnostics());
    }

    @Test
    void nestedFallbackDiagnosticsIdentifyActualApplicatorAndLocation() throws Exception {
        for (String[] sample : new String[][]{
                {"{\"allOf\":[{\"unevaluatedProperties\":false}]}", "allOf + unevaluatedProperties", "#/allOf/0/unevaluatedProperties"},
                {"{\"anyOf\":[{\"unevaluatedItems\":false},true]}", "anyOf + unevaluatedItems", "#/anyOf/0/unevaluatedItems"},
                {"{\"oneOf\":[{\"unevaluatedProperties\":false},true]}", "oneOf + unevaluatedProperties", "#/oneOf/0/unevaluatedProperties"},
                {"{\"not\":{\"unevaluatedItems\":false}}", "not + unevaluatedItems", "#/not/unevaluatedItems"},
                {"{\"properties\":{\"child\":{\"unevaluatedProperties\":false}}}", "properties + unevaluatedProperties", "#/properties/child/unevaluatedProperties"}
        }) {
            NavigatorTestCompiler.Result result = compile(sample[0], "Object");
            assertFalse(result.success, sample[0]);
            assertTrue(result.diagnostics().contains(sample[1]), result.diagnostics());
            assertTrue(result.diagnostics().contains(sample[2]), result.diagnostics());
        }
    }

    @Test
    void referencedUnevaluatedExplainsReferenceScope() throws Exception {
        String schema = "{\"$defs\":{\"guard\":{\"unevaluatedProperties\":false}},"
                + "\"$ref\":\"#/$defs/guard\"}";
        NavigatorTestCompiler.Result result = compile(schema, "Object");
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("$ref + unevaluatedProperties"),
                result.diagnostics());
        assertTrue(result.diagnostics().contains("#/$defs/guard/unevaluatedProperties"),
                result.diagnostics());
    }

    @Test
    void staticDynamicReferencesCompileDirectly() throws Exception {
        for (String schema : new String[]{
                "{\"$defs\":{\"target\":{\"$anchor\":\"name\",\"type\":\"string\"}},\"$dynamicRef\":\"#name\"}",
                "{\"$defs\":{\"target\":{\"$dynamicAnchor\":\"name\",\"type\":\"string\"}},\"$dynamicRef\":\"#/$defs/target\"}",
                "{\"$defs\":{\"target\":{\"$anchor\":\"name\",\"$dynamicAnchor\":\"other\",\"type\":\"string\"}},\"$dynamicRef\":\"#name\"}",
                "{\"$defs\":{\"target\":true},\"$dynamicRef\":\"#/$defs/target\"}"
        }) {
            NavigatorTestCompiler.Result result = compile(schema, "Object");
            assertTrue(result.success, schema + "\\n" + result.diagnostics());
            String output = result.generatedSource("fixture/Validator_Impl.java");
            assertFalse(output.contains(".isValid("), output);
            assertFalse(output.contains("SchemaPlan"), output);
        }
    }

    @Test
    void escapedDynamicRefKeywordUsesParsedSchemaAnalysis() throws Exception {
        String plain = "{\"$defs\":{\"target\":{\"$anchor\":\"name\",\"type\":\"string\"}},"
                + "\"$dynamicRef\":\"#name\"}";
        // The JSON parser decodes the escaped dollar sign in the keyword.
        // Searching the raw document for the literal keyword misses this case.
        String escaped = plain.replace("$dynamicRef", "\\" + "u0024dynamicRef");
        assertFalse(escaped.contains("\"$dynamicRef\""));
        NavigatorTestCompiler.Result result = compile(escaped, "Object");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Validator_Impl.java");
        assertFalse(generated.contains(".isValid("), generated);
        assertFalse(generated.contains("SchemaPlan"), generated);
    }

    @Test
    void adjacentStaticAndDynamicReferencesAreNotCollapsed() throws Exception {
        String schema = "{\"$defs\":{\"a\":{\"$anchor\":\"value\",\"type\":\"string\"},"
                + "\"b\":{\"type\":\"number\"}},\"$ref\":\"#/$defs/b\","
                + "\"$dynamicRef\":\"#value\"}";
        NavigatorTestCompiler.Result result = compile(schema, "Object");
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("$ref + $dynamicRef"), result.diagnostics());
    }

    @Test
    void dynamicAnchorWithKnownScopeCompilesDirectly() throws Exception {
        String schema = "{\"$defs\":{\"value\":{\"$dynamicAnchor\":\"node\",\"type\":\"string\"}},"
                + "\"$dynamicRef\":\"#node\"}";
        NavigatorTestCompiler.Result result = compile(schema, "Object");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Validator_Impl.java").contains(".isValid("));
    }

}
