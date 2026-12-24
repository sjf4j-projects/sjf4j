package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Generated-source regressions for the analyze/compile/emit split.
 * These tests compile real validator interfaces rather than inspecting
 * implementation details of the processor.
 */
class CompiledValidatorArchitectureTest {
    private static final String MODEL =
            "package fixture; import java.util.List; "
                    + "public final class Model { "
                    + "public String getName() { return \"good\"; } "
                    + "public List<Object> getItems() { return List.of(\"A\"); } }";

    private static final String MIXED =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"name\":{\"type\":\"string\",\"minLength\":2},"
                    + "\"items\":{\"type\":\"array\",\"minItems\":1,"
                    + "\"items\":{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"number\"}]}}}}";

    @Test
    void scalarSiblingsUseOriginalPlanAcrossReferencesAndEscapedLocations() throws Exception {
        String schema = "{\"$id\":\"https://example.org/root\",\"type\":\"object\","
                + "\"$defs\":{\"part\":{\"type\":\"string\",\"maxLength\":4}},"
                + "\"properties\":{\"a/b~ %\":{\"$ref\":\"#/$defs/part\",\"minLength\":3,"
                + "\"allOf\":[{\"pattern\":\"^a\"}]}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(output.contains(".ROOT.isValid("), output);
        org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Object.class);
            for (Object input : new Object[]{"abc", "abcd", "ab", "abcde", "bbb", 1}) {
                Map<String, Object> instance = Map.of("a/b~ %", input);
                assertEquals(runtime.isValid(instance), valid.invoke(check, instance), input.toString());
            }
        }
    }

    @Test
    void structuralChildrenKeepPlannedResourceAndPatternIdentity() throws Exception {
        String schema = "{\"$id\":\"https://example.org/structural\",\"type\":\"object\","
                + "\"required\":[\"a/b~ %\"],"
                + "\"properties\":{\"a/b~ %\":{\"$id\":\"child\","
                + "\"$defs\":{\"value\":{\"type\":\"integer\",\"minimum\":1}},"
                + "\"prefixItems\":[{\"$ref\":\"#/$defs/value\"}],\"items\":false}},"
                + "\"patternProperties\":{\"^x/.*$\":{\"$id\":\"pattern\",\"type\":\"string\"}},"
                + "\"dependentRequired\":{\"x/a\":[\"a/b~ %\"]},"
                + "\"dependentSchemas\":{\"x/a\":{\"minProperties\":2}},\"additionalProperties\":false}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("SchemaPlan"), generated);
        org.sjf4j.schema.SchemaPlan runtime = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Object.class);
            for (Object value : new Object[]{null, Map.of(), Map.of("a/b~ %", java.util.List.of(2)),
                    Map.of("a/b~ %", java.util.List.of(0)), Map.of("a/b~ %", java.util.List.of(1, 2)),
                    Map.of("a/b~ %", java.util.List.of(1), "x/a", "ok"),
                    Map.of("a/b~ %", java.util.List.of(1), "x/a", 1),
                    Map.of("a/b~ %", java.util.List.of(1), "unknown", true)}) {
                assertEquals(runtime.isValid(value), valid.invoke(check, value), String.valueOf(value));
            }
        }
    }

    @Test
    void dynamicObjectReusesAccessAndResolvedKinds() throws Exception {
        String schema = "{\"type\":\"object\",\"required\":[\"id\"],\"properties\":{"
                + "\"id\":{\"type\":\"string\",\"minLength\":1},"
                + "\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"age\":{\"type\":\"integer\",\"minimum\":18}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(output.contains("keySetInObject("), output);
        assertEquals(1, occurrences(output, "NodeWalker.containsInObject("), output);
        assertEquals(2, occurrences(output, ".present) {"), output);
        assertEquals(3, occurrences(output, "NodeWalker.accessForValueRawInObject("), output);
        assertFalse(output.contains("scalarValueInObject("), output);
        assertEquals(1, occurrences(output, "new NodeWalker.Access()"), output);
        assertEquals(1, occurrences(output, "JsonType.of("), output);
        assertEquals(3, occurrences(output, ".kind;"), output);
        assertEquals(1, occurrences(output, "Nodes.toNumber("), output);
    }

    @Test
    void optionalDynamicMemberDistinguishesMissingFromNullAndAvoidsDuplicateLookup() throws Exception {
        String schema = "{\"properties\":{\"name\":{\"type\":\"string\"},\"forbidden\":false}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Check_Impl.java");
        assertEquals(1, occurrences(output, "NodeWalker.containsInObject("), output);
        assertEquals(1, occurrences(output, "NodeWalker.accessForValueRawInObject("), output);
        assertEquals(1, occurrences(output, ".present) {"), output);
        assertTrue(output.contains("containsInObject(value, \"forbidden\")"), output);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Object.class);
            assertEquals(true, valid.invoke(check, Map.of()));
            assertEquals(false, valid.invoke(check, java.util.Collections.singletonMap("name", null)));
            assertEquals(false, valid.invoke(check, Map.of("name", java.util.Optional.empty())));
            assertEquals(false, valid.invoke(check, java.util.Collections.singletonMap("forbidden", null)));
            int[] nameLookups = new int[2];
            Map<String, Object> counted = new java.util.HashMap<String, Object>() {
                @Override public Object get(Object key) {
                    if ("name".equals(key)) nameLookups[0]++;
                    return super.get(key);
                }
                @Override public boolean containsKey(Object key) {
                    if ("name".equals(key)) nameLookups[1]++;
                    return super.containsKey(key);
                }
            };
            counted.put("name", "ok");
            assertEquals(true, valid.invoke(check, counted));
            assertArrayEquals(new int[]{1, 0}, nameLookups);
        }
    }

    @Test
    void applicatorHelpersBorrowCallerAccess() throws Exception {
        String schema = "{\"type\":\"array\",\"items\":{\"oneOf\":["
                + "{\"type\":\"object\",\"required\":[\"a\"],\"properties\":{\"a\":{\"type\":\"string\"}}},"
                + "{\"type\":\"object\",\"required\":[\"b\"],\"properties\":{\"b\":{\"type\":\"number\"}}}]}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String output = result.generatedSource("fixture/Check_Impl.java");
        assertEquals(1, occurrences(output, "new NodeWalker.Access()"), output);
        assertEquals(2, occurrences(output, "NodeWalker.accessForValueRawInObject("), output);
        assertTrue(occurrences(output, "NodeWalker.Access ") >= 3, output);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Object.class);
            assertEquals(true, valid.invoke(check, java.util.List.of(Map.of("a", "x"), Map.of("b", 1))));
            assertEquals(false, valid.invoke(check, java.util.List.of(Map.of("a", "x", "b", 1))));
            assertEquals(false, valid.invoke(check, java.util.List.of(Map.of("b", "x"))));
        }
    }

    @Test
    void closedRequiredObjectUsesCardinalityButOptionalAndPatternScopesKeepTraversal() throws Exception {
        String closed = "{\"type\":\"object\",\"required\":[\"a\",\"b\"],"
                + "\"properties\":{\"a\":true,\"b\":true},\"additionalProperties\":false}";
        String optional = closed.replace("\"required\":[\"a\",\"b\"]", "\"required\":[\"a\"]");
        String pattern = closed.replace("\"additionalProperties\":false",
                "\"patternProperties\":{\"^x\":true},\"additionalProperties\":false");
        for (String schema : new String[]{closed, optional, pattern}) {
            String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                    + "boolean valid(Object value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                    Map.of("fixture/Check.java", validator), CodegenProcessor.class);
            assertTrue(result.success, result.diagnostics());
            String output = result.generatedSource("fixture/Check_Impl.java");
            if (schema.equals(closed)) {
                assertTrue(output.contains("NodeWalker.sizeInObject(value)"), output);
                assertTrue(output.contains("> 2"), output);
                assertFalse(output.contains("keySetInObject("), output);
            } else {
                assertTrue(output.contains("keySetInObject("), output);
            }
        }
    }

    @Test
    void staticProjectionEmitsFieldAndGetterReads() throws Exception {
        String model = "package fixture; public final class Model { "
                + "public String name = \"good\"; "
                + "public String getCode() { return \"ok\"; } }";
        String schema = "{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"code\":{\"type\":\"string\",\"minLength\":2}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = compile(model, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".name"), generated);
        assertTrue(generated.contains(".getCode()"), generated);
        assertFalse(generated.contains("SchemaPlan"), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> modelType = loader.loadClass("fixture.Model");
            Class<?> checkType = loader.loadClass("fixture.Check_Impl");
            Object value = modelType.getConstructor().newInstance();
            Object check = checkType.getConstructor().newInstance();
            assertEquals(true, checkType.getMethod("valid", modelType).invoke(check, value));
            modelType.getField("name").set(value, "x");
            assertEquals(false, checkType.getMethod("valid", modelType).invoke(check, value));
        }
    }

    @Test
    void sharesOnePlanAndOneItemFragmentAcrossBooleanAndDiagnosticMethods() throws Exception {
        // A type annotation has the same binding expression for every method.
        String model = "package fixture; import java.util.List; "
                + "import org.sjf4j.annotation.schema.ValidJsonSchema; "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(MIXED) + ") "
                + "public final class Model { "
                + "public String getName() { return \"good\"; } "
                + "public List<Object> getItems() { return List.of(\"A\"); } }";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.schema.ValidationResult; "
                + "@CompiledValidator(fallback=true) public interface Check { "
                + "boolean first(Model value); "
                + "boolean second(Model value, boolean strictFormat); "
                + "void requireValid(Model value); "
                + "ValidationResult validate(Model value); }";

        NavigatorTestCompiler.Result result = compile(model, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");

        assertFalse(generated.contains("private static final class SchemaPlan"), generated);
        assertFalse(generated.contains("private static final class PLAN"), generated);
        // Both boolean methods now compile the overlapping oneOf branches.
        assertTrue(generated.contains("private static boolean _matchesSchema"), generated);
        assertTrue(generated.contains("matchCount"), generated);
        assertFalse(generated.contains(" SUBSCHEMA"), generated);
        assertFalse(generated.contains(".isValid("), generated);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
        assertFalse(generated.contains(".ROOT.requireValid("), generated);
        assertTrue(generated.contains(".ROOT_") && generated.contains(".validate("), generated);
        assertTrue(generated.contains("REGISTRY = new org.sjf4j.schema.SchemaRegistry("), generated);
        assertTrue(generated.contains("ROOT_PLAN = _loadPlan();"), generated);
        assertTrue(generated.contains("private static org.sjf4j.schema.SchemaPlan _loadPlan()"), generated);
        assertFalse(generated.contains("REGISTRY_PLAN"), generated);
        assertFalse(generated.contains("_load_PLAN"), generated);
        assertTrue(generated.contains(".codePointCount("), generated);
        assertTrue(generated.contains(".size()"), generated);
    }

    @Test
    void requireValidUsesDirectGuardsAndOnlyLoadsDiagnosticsOnFailure() throws Exception {
        String schema = MIXED;
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "void requireValid(Model value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".codePointCount("), generated);
        assertTrue(generated.contains("ValidationException.failure("), generated);
        assertFalse(generated.contains(".ROOT.validate("), generated);
        assertFalse(generated.contains("private static final class SchemaPlan"), generated);
        assertFalse(generated.contains(".ROOT.requireValid("), generated);
        // Unsupported assertions are forbidden by fallback=false.
        // Direct failures create diagnostics without loading SchemaPlan.
    }

    @Test
    void compilesSharedResourceForDifferentParameterTypesWithoutFallback() throws Exception {
        String ref = "@ValidJsonSchema(ref = \"classpath:/schema/compiled-validator-shared-fallback.json\") ";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=true) public interface Check { "
                + ref + "boolean first(Model value); "
                + ref + "boolean second(Model value, boolean strictFormat); "
                + ref + "void requireValid(Model value); "
                + ref + "boolean otherType(String value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        // Type:object rejects the String-typed input directly, independently
        // of the sibling object keywords; no runtime SchemaPlan is needed.
        assertFalse(generated.contains("private static final class SchemaPlan"), generated);
        assertFalse(generated.contains("new SchemaRegistry()"), generated);
        assertFalse(generated.contains(" SUBSCHEMA"), generated);
        assertTrue(generated.contains("matchCount"), generated);
        assertFalse(generated.contains("SchemaFallbacks.SchemaPlan.ROOT.validate("), generated);
        assertFalse(generated.contains("SchemaFallbacks.SchemaPlan.ROOT.isValid("), generated);
    }

    @Test
    void doesNotEmitPlansForFullyCompiledMethods() throws Exception {
        String direct = "{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"type\":\"string\",\"minLength\":2}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(direct) + ") "
                + "boolean first(Model value); "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(direct) + ") "
                + "boolean second(Model value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("private static final class SchemaPlan"), generated);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
        assertEquals(2, occurrences(generated, "codePointCount("), generated);
    }

    @Test
    void separateBindingsCompileIndependentPatterns() throws Exception {
        String one = "{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"type\":\"string\",\"pattern\":\"^a\"}}}";
        String two = "{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"type\":\"string\",\"pattern\":\"^b\"}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=true) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(one) + ") "
                + "boolean email(Model value); "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(two) + ") "
                + "boolean uuid(Model value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertEquals(2, occurrences(generated, "private static final Regex"), generated);
        assertEquals(2, occurrences(generated, ".find("), generated);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
    }

    @Test
    void compilesPreviouslyMixedOneOfWithoutFallback() throws Exception {
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(MIXED) + ") "
                + "boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("matchCount"), generated);
        assertFalse(generated.contains(".isValid("), generated);
    }

    @Test
    void staticallyTypedPropertyCodecsAvoidRawShapeDispatch() throws Exception {
        String model = "package fixture; import java.time.*; "
                + "import org.sjf4j.annotation.node.NodeProperty; "
                + "public final class Model { "
                + "@NodeProperty(valueFormat=\"epochMillis\") public Instant when; "
                + "@NodeProperty(valuePattern=\"yyyy/MM/dd\") public LocalDate day; "
                + "}";
        String schema = "{\"type\":\"object\",\"properties\":{"
                + "\"when\":{\"type\":\"number\",\"minimum\":1000},"
                + "\"day\":{\"type\":\"string\",\"minLength\":6}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = compile(model, validator);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("rawValue"), generated);
        assertFalse(generated.contains("TypeRegistry.requireRegisteredPojoInfo("), generated);
        assertTrue(generated.contains(".valueToRaw("), generated);
        assertTrue(generated.contains(".withPattern("), generated);
        // The scalar-specific checks must not reclassify raw values at runtime.
        assertFalse(generated.contains("JsonType.rawOf("), generated);
        assertFalse(generated.contains("Nodes.toNumber("), generated);
        assertFalse(generated.contains("Nodes.toString("), generated);
    }

    private static NavigatorTestCompiler.Result compile(String model, String validator) throws Exception {
        return NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", model, "fixture/Check.java", validator),
                CodegenProcessor.class);
    }

    private static int occurrences(String source, String fragment) {
        int count = 0;
        for (int pos = 0; (pos = source.indexOf(fragment, pos)) >= 0; pos += fragment.length()) {
            count++;
        }
        return count;
    }
    @Test
    void scopedIdCompilesWithCanonicalResourceIndex() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{"
                + "\"name\":{\"$ref\":\"#/$defs/inner\"}},"
                + "\"$defs\":{\"word\":{\"type\":\"string\",\"minLength\":2},"
                + "\"inner\":{\"$id\":\"nested/inner\","
                + "\"$ref\":\"#/$defs/word\","
                + "\"$defs\":{\"word\":{\"type\":\"string\",\"minLength\":4}}}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = compile(MODEL, validator);
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void incompleteInheritedBindingDelegatesEntireMethod() throws Exception {
        String parent = "{\"type\":\"object\",\"properties\":{\"name\":{\"minLength\":2}}}";
        String child = "{\"type\":\"object\",\"properties\":{\"items\":{\"type\":\"array\","
                + "\"items\":{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}},"
                + "\"anyOf\":[{\"properties\":{\"name\":{\"type\":\"string\"}}},{\"properties\":{\"other\":true}}],"
                + "\"unevaluatedProperties\":false}}}}";
        String base = "package fixture; import org.sjf4j.annotation.schema.ValidJsonSchema; "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(parent) + ") public class Base { "
                + "public String getName() { return \"good\"; } }";
        String model = "package fixture; import java.util.List; "
                + "import org.sjf4j.annotation.schema.ValidJsonSchema; "
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(child) + ") "
                + "public final class Model extends Base { "
                + "public List<Object> getItems() { return List.of(); } }";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=true) public interface Check { "
                + "boolean valid(Model value); void requireValid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Base.java", base, "fixture/Model.java", model, "fixture/Check.java", validator),
                CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".ROOT_"), generated);
        assertEquals(2, occurrences(generated, ".isValid("), generated);
        assertEquals(2, occurrences(generated, ".requireValid("), generated);
        assertFalse(generated.contains("codePointCount("), generated);
        assertFalse(generated.contains("SUBSCHEMA"), generated);
    }

}

