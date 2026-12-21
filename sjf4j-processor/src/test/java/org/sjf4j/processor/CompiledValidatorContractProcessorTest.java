package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.net.URLClassLoader;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Annotation processing contract: a fallback-disabled validator must be fully compiled. */
class CompiledValidatorContractProcessorTest {

    private static final String MODEL =
            "package fixture; public final class Model { "
                    + "public String getName() { return \"ok\"; } }";

    @Test
    void compilesRequiredOnlyObjectWithoutProperties() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                "{\"type\":\"object\",\"required\":[\"name\"]}") + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void missingRequiredOnFinalPojoCompilesToReject() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                "{\"type\":\"object\",\"required\":[\"missing\"]}") + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains(".isValid("), generated);
        assertTrue(generated.contains("return false;"), generated);
    }

    @Test
    void typeLessMissingRequiredStillAcceptsNull() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                "{\"required\":[\"missing\"]}") + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains(".isValid("), generated);
        // Applicability can be expressed as a positive non-null guard.
        // Verify the contract instead of requiring a particular branch polarity.
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> model = loader.loadClass("fixture.Model");
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", model);
            assertEquals(Boolean.TRUE, valid.invoke(validator, (Object) null));
            assertEquals(Boolean.FALSE, valid.invoke(validator, model.getConstructor().newInstance()));
        }
    }

    @Test
    void jojoUsesContextAwareMemberAccess() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                "{\"type\":\"object\",\"required\":[\"b\"],"
                                + "\"properties\":{\"b\":{\"type\":\"string\",\"minLength\":2}},"
                                + "\"additionalProperties\":false}") + ") "
                        + "class Variant extends org.sjf4j.JsonObject {} "
                        + "boolean valid(Variant value); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".containsKey(\"b\")"), generated);
        assertTrue(generated.contains("NodeWalker.accessForValueRawInObject("), generated);
        assertTrue(generated.contains(".size()"), generated);
        assertFalse(generated.contains(".keySet()"), generated);
        assertFalse(generated.contains("Nodes.getInObject("), generated);
    }

    @Test
    void annotatedPojoAndJojoUseRuntimePropertyStrategyDirectly() throws Exception {
        String schema = "{\"type\":\"object\",\"required\":[\"first_name\"],"
                + "\"properties\":{\"first_name\":{\"const\":\"ok\"}},\"additionalProperties\":false}";
        for (String strategy : new String[]{"FIELD_ONLY", "FIELD_BEAN", "BEAN_ONLY", "BEAN_FIELD"}) {
            for (boolean jojo : new boolean[]{false, true}) {
                boolean fieldFirst = strategy.startsWith("FIELD");
                String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                        + "import org.sjf4j.annotation.node.*; "
                        + "@CompiledValidator(fallback=false) public interface Check { "
                        + "@NodeObject(propertyStrategy=PropertyStrategy." + strategy
                        + ", naming=NamingStrategy.SNAKE_CASE) public final class Model "
                        + (jojo ? "extends org.sjf4j.JsonObject " : "")
                        + "{ public String firstName = \"ok\"; "
                        + "public String getFirstName() { return \"bad\"; } "
                        + "@NodeIgnore public String ignored = \"ignored\"; "
                        + "@NodeIgnore public String getIgnored() { return \"ignored\"; } } "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                        + ") boolean valid(Model value); }";
                NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                        Map.of("fixture/Check.java", source), CodegenProcessor.class);
                assertTrue(result.success, result.diagnostics());
                String generated = result.generatedSource("fixture/Check_Impl.java");
                assertTrue(generated.contains(fieldFirst ? ".firstName" : ".getFirstName()"), generated);
                assertFalse(generated.contains("missingDeclaredProperties("), generated);
                assertFalse(generated.contains("NodeWalker.accessForValueRawInObject(value, \"first_name\""), generated);
                try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                    Class<?> model = loader.loadClass("fixture.Check$Model");
                    Class<?> impl = loader.loadClass("fixture.Check_Impl");
                    Object check = impl.getConstructor().newInstance();
                    Object value = model.getConstructor().newInstance();
                    var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
                    var valid = impl.getMethod("valid", model);
                    assertEquals(fieldFirst, plan.isValid(value), strategy);
                    assertEquals(plan.isValid(value), valid.invoke(check, value), strategy);
                    if (jojo) {
                        ((org.sjf4j.JsonObject) value).put("extra", true);
                        assertFalse(plan.isValid(value));
                        assertEquals(false, valid.invoke(check, value), generated);
                    }
                }
            }
        }
    }

    @Test
    void inaccessibleSelectedFieldKeepsDynamicValidation() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"const\":\"ok\"}}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.annotation.node.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@NodeObject(propertyStrategy=PropertyStrategy.FIELD_ONLY) public final class Model { "
                + "private String name = \"ok\"; public String getName() { return \"bad\"; } } "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains(".getName()"), generated);
        assertTrue(generated.contains("NodeWalker.accessForValueRawInObject("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> model = loader.loadClass("fixture.Check$Model");
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object value = model.getConstructor().newInstance();
            assertTrue(org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(value));
            assertEquals(true, impl.getMethod("valid", model).invoke(impl.getConstructor().newInstance(), value));
        }
    }

    @Test
    void ignoredOverrideDoesNotExposeParentGetter() throws Exception {
        String schema = "{\"type\":\"object\",\"additionalProperties\":false}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.annotation.node.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public class Base { public String getName() { return \"base\"; } } "
                + "public final class Model extends Base { @Override @NodeIgnore "
                + "public String getName() { return \"ignored\"; } } "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("missingDeclaredProperties("), generated);
        assertFalse(generated.contains(".getName()"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> model = loader.loadClass("fixture.Check$Model");
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object value = model.getConstructor().newInstance();
            assertTrue(org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(value));
            assertEquals(true, impl.getMethod("valid", model).invoke(impl.getConstructor().newInstance(), value));
        }
    }

    @Test
    void finalJojoUsesDeclaredMembersAndKeepsDynamicKeys() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"when\":{\"type\":\"integer\",\"minimum\":1000},\"extra\":{\"type\":\"string\"}}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.annotation.node.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Model extends org.sjf4j.JsonObject { "
                + "public String getName() { return \"ok\"; } "
                + "@NodeProperty(valueFormat=\"epochMillis\") public java.time.Instant when = java.time.Instant.ofEpochMilli(2000); } "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".getName()"), generated);
        assertTrue(generated.contains(".when"), generated);
        assertFalse(generated.contains(".containsKey(\"name\")"), generated);
        assertFalse(generated.contains(".containsKey(\"when\")"), generated);
        assertFalse(generated.contains(".containsKey(\"extra\")"), generated);
        assertTrue(generated.contains(".present)"), generated);
        assertFalse(generated.contains("missingDeclaredProperties("), generated);
        assertFalse(generated.contains("NodeWalker.accessForValueRawInObject(value, \"extra\","), generated);
        assertTrue(generated.contains("readDynamicMember"), generated);
        assertTrue(generated.contains("InternalAccess.dynamicMembers(value)"), generated);
        assertFalse(generated.contains(".isValid("), generated);
    }


    @Test
    void finalJojoProjectsDeclaredNullsWithoutMissingSet() throws Exception {
        String[] schemas = {
                "{\"properties\":{\"x\":{\"type\":\"string\"},\"y\":{\"type\":[\"string\",\"null\"]}},\"maxProperties\":1}",
                "{\"properties\":{\"x\":{\"type\":\"string\"}},\"required\":[\"x\"]}",
                "{\"properties\":{\"x\":{\"type\":\"string\"}},\"dependentRequired\":{\"x\":[\"extra\"]}}",
                "{\"properties\":{\"x\":{\"type\":\"string\"},\"y\":{}},\"additionalProperties\":false}",
                "{\"patternProperties\":{\"^x$\":{\"type\":\"string\"}}}",
                "{\"properties\":{\"x\":{\"type\":\"string\"}},\"propertyNames\":{\"not\":{\"const\":\"x\"}}}",
                "{\"properties\":{\"z\":{\"type\":\"string\"}}}"
        };
        StringBuilder source = new StringBuilder("package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Model extends org.sjf4j.JsonObject { public String x; public String y; "
                + "public java.util.Optional<String> z; } ");
        for (int i = 0; i < schemas.length; i++) {
            source.append("@ValidJsonSchema(").append(org.sjf4j.processor.code.JavaWriter.stringLiteral(schemas[i]))
                    .append(") boolean valid").append(i).append("(Model value); ");
        }
        source.append("}");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source.toString()), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("missingDeclaredProperties("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            Class<?> model = loader.loadClass("fixture.Check$Model");
            for (int i = 0; i < schemas.length; i++) {
                var plan = org.sjf4j.schema.JsonSchema.fromJson(schemas[i]).formulate();
                var valid = impl.getMethod("valid" + i, model);
                for (String x : new String[]{null, "ok"}) {
                    for (String y : new String[]{null, "ok"}) {
                        for (Object z : new Object[]{null, java.util.Optional.empty(), java.util.Optional.of("ok")}) {
                            for (int extras = 0; extras < 2; extras++) {
                                org.sjf4j.JsonObject value = (org.sjf4j.JsonObject) model.getConstructor().newInstance();
                                model.getField("x").set(value, x);
                                model.getField("y").set(value, y);
                                model.getField("z").set(value, z);
                                if (extras != 0) value.put("extra", null);
                                assertEquals(plan.isValid(value), valid.invoke(check, value), schemas[i]);
                            }
                        }
                    }
                }
            }
        }
    }


    @Test
    void closedFinalJojoChecksOnlyDynamicKeysWhenAllDeclaredNamesAreCovered() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\"},"
                + "\"y\":{},\"cloud\":{}},\"additionalProperties\":false}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Model extends org.sjf4j.JsonObject { public String x; public String y; } "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Model value); "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                + "void requireValid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("InternalAccess.dynamicMembers("), code);
        assertFalse(code.contains("value.keySet()"), code);
        var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            Class<?> model = loader.loadClass("fixture.Check$Model");
            var valid = impl.getMethod("valid", model);
            var require = impl.getMethod("requireValid", model);
            for (String x : new String[]{null, "ok"}) {
                for (String y : new String[]{null, "ok"}) {
                    for (int extra = 0; extra < 4; extra++) {
                        org.sjf4j.JsonObject value = (org.sjf4j.JsonObject) model.getConstructor().newInstance();
                        model.getField("x").set(value, x);
                        model.getField("y").set(value, y);
                        if (extra == 1 || extra == 2) value.put("cloud", null);
                        if (extra == 2) value.put("unexpected", null);
                        if (extra == 3) org.sjf4j.InternalAccess.dynamicMembers(value, new java.util.LinkedHashMap<>());
                        boolean expected = extra != 2;
                        assertEquals(expected, plan.isValid(value));
                        assertEquals(expected, valid.invoke(check, value));
                        if (expected) {
                            require.invoke(check, value);
                        } else {
                            var ex = assertThrows(java.lang.reflect.InvocationTargetException.class,
                                    () -> require.invoke(check, value));
                            var failure = assertInstanceOf(org.sjf4j.schema.ValidationException.class, ex.getCause());
                            assertEquals("additionalProperties", failure.getResult().getErrors().get(0).getKeyword());
                        }
                    }
                }
            }
        }
    }

    @Test
    void closedJojoSplitsCoverageOnlyClosureButRetainsValueAndCustomScans() throws Exception {
        String covered = "{\"properties\":{\"x\":{},\"y\":{}},\"additionalProperties\":false}";
        String uncovered = "{\"properties\":{\"x\":{}},\"additionalProperties\":false}";
        String coverageOnly = "{\"properties\":{\"x\":{}},"
                + "\"patternProperties\":{\"^y\":true},\"additionalProperties\":false}";
        // A variable selector with a value assertion cannot be reduced to
        // named field checks, unlike a finite exact-name pattern.
        String pattern = "{\"properties\":{\"x\":{},\"y\":{}},"
                + "\"patternProperties\":{\"^x\":{\"minLength\":2}},\"additionalProperties\":false}";
        String[] schemas = {uncovered, coverageOnly, pattern, covered};
        for (int i = 0; i < schemas.length; i++) {
            boolean split = i < 2;
            String override = i == 3 ? "public java.util.Set<String> keySet() { return super.keySet(); } " : "";
            String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + "public final class Model extends org.sjf4j.JsonObject { public String x; public String y; "
                    + override + "} @ValidJsonSchema("
                    + org.sjf4j.processor.code.JavaWriter.stringLiteral(schemas[i]) + ") boolean valid(Model value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                    Map.of("fixture/Check.java", source), CodegenProcessor.class);
            assertTrue(result.success, result.diagnostics());
            String code = result.generatedSource("fixture/Check_Impl.java");
            assertEquals(split, code.contains("InternalAccess.dynamicMembers("), code);
            assertEquals(!split, code.contains("value.keySet()"), code);
            var plan = org.sjf4j.schema.JsonSchema.fromJson(schemas[i]).formulate();
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Check_Impl");
                Object check = impl.getConstructor().newInstance();
                Class<?> model = loader.loadClass("fixture.Check$Model");
                var valid = impl.getMethod("valid", model);
                for (String x : new String[]{null, "x", "ok"}) {
                    for (String y : new String[]{null, "ok"}) {
                        org.sjf4j.JsonObject value = (org.sjf4j.JsonObject) model.getConstructor().newInstance();
                        model.getField("x").set(value, x);
                        model.getField("y").set(value, y);
                        assertEquals(plan.isValid(value), valid.invoke(check, value));
                        // Verify a matching, null-valued dynamic member as
                        // well as an unknown one; physical null is a key.
                        value.put("y-extra", null);
                        assertEquals(plan.isValid(value), valid.invoke(check, value));
                        value.put("extra", null);
                        assertEquals(false, valid.invoke(check, value));
                    }
                }
            }
        }
    }

    @Test
    void pureCoveragePatternsShortCircuitWithoutSkippingValueChecks() throws Exception {
        String pure = "{\"type\":\"object\",\"properties\":{\"name\":true},"
                + "\"patternProperties\":{\"^n\":true,\"^x-\":true},\"additionalProperties\":false}";
        String mixed = pure.replace("\"^x-\":true", "\"^x\":{\"type\":\"string\",\"minLength\":2}");
        String overlap = "{\"type\":\"object\",\"properties\":{\"name\":true},"
                + "\"patternProperties\":{\"^n\":true,\"name\":{\"type\":\"string\",\"minLength\":2}},"
                + "\"additionalProperties\":false}";
        for (String schema : new String[]{pure, mixed, overlap}) {
            String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                    + ") boolean valid(Map<String,Object> value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                    Map.of("fixture/Check.java", source), CodegenProcessor.class);
            assertTrue(result.success, result.diagnostics());
            String code = result.generatedSource("fixture/Check_Impl.java");
            if (schema == pure) {
                assertTrue(code.lines().anyMatch(line -> line.contains("boolean covered") && line.contains(".find(")
                        && line.contains(" || ")), code);
            } else {
                assertTrue(code.lines().anyMatch(line -> line.contains("if (!covered") && line.contains(".find(")), code);
                assertTrue(code.lines().anyMatch(line -> line.contains("if (PROPERTY_PATTERN") && line.contains(".find(")), code);
            }
            var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Check_Impl");
                Object check = impl.getConstructor().newInstance();
                var valid = impl.getMethod("valid", Map.class);
                for (String name : new String[]{"name", "n-extra", "x-extra", "unknown"}) {
                    for (Object value : new Object[]{null, "x", "ok", 12}) {
                        Map<String, Object> input = new java.util.LinkedHashMap<>();
                        input.put(name, value);
                        assertEquals(plan.isValid(input), valid.invoke(check, input), schema + " " + input);
                    }
                }
                assertEquals(true, valid.invoke(check, Map.of()));
            }
        }
    }

    @Test
    void dictionaryNameAndValueChecksShareOneTraversal() throws Exception {
        String schema = "{\"type\":\"object\",\"propertyNames\":{\"minLength\":2},"
                + "\"properties\":{\"fixed\":{\"minLength\":1}},"
                + "\"patternProperties\":{\"^x\":{\"minLength\":2}},"
                + "\"additionalProperties\":{\"maxLength\":4}}";
        for (String type : new String[]{"Map<String,String>", "Map<String,Object>"}) {
            String annotation = "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") ";
            String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + annotation + "boolean valid(" + type + " value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                    Map.of("fixture/Check.java", source), CodegenProcessor.class);
            assertTrue(result.success, result.diagnostics());
            String code = result.generatedSource("fixture/Check_Impl.java");
            long scans = code.lines().filter(line -> line.contains("for (")
                    && (line.contains(".keySet()") || line.contains("keySetInObject(") || line.contains(".entrySet()"))).count();
            assertEquals(1, scans, code);
            if (type.equals("Map<String,String>")) {
                assertTrue(code.contains(".entrySet()"), code);
                assertTrue(code.contains(".getValue()"), code);
            }
            var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Check_Impl");
                Object check = impl.getConstructor().newInstance();
                var valid = impl.getMethod("valid", Map.class);
                for (String name : new String[]{"fixed", "xx", "x", "p", "other"}) {
                    for (String value : new String[]{null, "", "a", "ok", "longer"}) {
                        Map<String, Object> input = new java.util.LinkedHashMap<>();
                        input.put("fixed", "ok");
                        input.put(name, value);
                        assertEquals(plan.isValid(input), valid.invoke(check, input), type + " " + input);
                    }
                }
                assertEquals(true, valid.invoke(check, Map.of()));
            }
        }
    }

    @Test
    void diagnosticDictionaryKeepsPropertyNamesFirst() throws Exception {
        String schema = "{\"type\":\"object\",\"propertyNames\":{\"minLength\":2},"
                + "\"additionalProperties\":{\"type\":\"string\",\"minLength\":2}}";
        String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") void requireValid(Map<String,String> value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(code.contains(".entrySet()"), code);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            var require = impl.getMethod("requireValid", Map.class);
            Map<String, String> input = new java.util.LinkedHashMap<>();
            input.put("valid-name", "x");
            input.put("a", "ok");
            var ex = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> require.invoke(check, input));
            var failure = assertInstanceOf(org.sjf4j.schema.ValidationException.class, ex.getCause());
            assertEquals("propertyNames", failure.getResult().getErrors().get(0).getKeyword());
        }
    }

    @Test
    void customRegexEngineStillEvaluatesCoveredNames() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":true},"
                + "\"patternProperties\":{\"^n\":true},\"additionalProperties\":false}";
        String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                + "import org.sjf4j.regex.*; import org.sjf4j.schema.Ecma262RegexEngine; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "java.util.concurrent.atomic.AtomicInteger CALLS = new java.util.concurrent.atomic.AtomicInteger(); "
                + "RegexEngine ENGINE = (expression, flags) -> { "
                + "Regex r = Ecma262RegexEngine.DEFAULT.create(expression, flags); "
                + "return new Regex() { public String expression() { return r.expression(); } "
                + "public boolean matches(String s) { return r.matches(s); } "
                + "public boolean find(String s) { CALLS.incrementAndGet(); return r.find(s); } }; }; "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") boolean valid(Map<String,Object> value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(code.lines().anyMatch(line -> line.contains("boolean covered") && line.contains(".find(")), code);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Class<?> api = loader.loadClass("fixture.Check");
            Object check = impl.getConstructor().newInstance();
            var valid = impl.getMethod("valid", Map.class);
            var calls = (java.util.concurrent.atomic.AtomicInteger) api.getField("CALLS").get(null);
            calls.set(0);
            assertEquals(true, valid.invoke(check, Map.of("name", "ok")));
            assertEquals(1, calls.get());
        }
    }

    @Test
    void dependentRequiredCompilesWithoutSchemaPlan() throws Exception {
        String schema = "{\"type\":\"object\",\"dependentRequired\":{\"a\":[\"b\",\"c\"]}}";
        String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Map<String,Object> value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("containsInObject("), generated);
        assertFalse(generated.contains("keySetInObject"), generated);
        assertFalse(generated.contains(".isValid("), generated);
    }

    @Test
    void dependentRequiredOnFinalPojoCompilesToConstantReject() throws Exception {
        String schema = "{\"type\":\"object\",\"dependentRequired\":{\"name\":[\"missing\"]}}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertTrue(result.generatedSource("fixture/Check_Impl.java").contains("return false;"));
    }

    @Test
    void directlyCompilesExplicitOlderDrafts() throws Exception {
        for (String dialect : new String[]{
                "http://json-schema.org/draft-07/schema#",
                "https://json-schema.org/draft/2019-09/schema"}) {
            String schema = "{\"$schema\":\"" + dialect + "\",\"type\":\"object\"}";
            String source = "package fixture; import java.util.*; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                    + "boolean valid(Map<String,Object> value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Check.java", source), CodegenProcessor.class);
            assertTrue(result.success, dialect + ": " + result.diagnostics());
            assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
        }
    }

    @Test
    void nestedDraft2019UsesItsOwnDialect() throws Exception {
        String schema = "{\"$defs\":{\"nested\":{\"$schema\":"
                + "\"https://json-schema.org/draft/2019-09/schema\",\"type\":\"string\"}},"
                + "\"$ref\":\"#/$defs/nested\"}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void staticNamedAnchorCompilesDirectly() throws Exception {
        String schema = "{\"$defs\":{\"word\":{\"$anchor\":\"word\",\"minLength\":2}},"
                + "\"properties\":{\"name\":{\"$ref\":\"#word\"}}}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void nestedDefsPointerCompilesDirectly() throws Exception {
        String schema = "{\"$defs\":{\"group\":{\"$defs\":{\"word\":{\"minLength\":2}}}},"
                + "\"properties\":{\"name\":{\"$ref\":\"#/$defs/group/$defs/word\"}}}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void embeddedIdAnchorResolvesThroughCanonicalResource() throws Exception {
        String schema = "{\"$defs\":{\"nested\":{\"$id\":\"nested.json\","
                + "\"$anchor\":\"inner\",\"minLength\":2}},"
                + "\"properties\":{\"name\":{\"$ref\":\"nested.json#inner\"}}}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }

    @Test
    void recursiveRefWithUnevaluatedRequiresFallback() throws Exception {
        String schema = "{\"$schema\":\"https://json-schema.org/draft/2019-09/schema\","
                + "\"$recursiveAnchor\":true,\"$recursiveRef\":\"#\","
                + "\"unevaluatedProperties\":false}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                + "boolean valid(Object value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("$recursiveRef + unevaluatedProperties"),
                result.diagnostics());
    }

    @Test
    void legacyPatternSchemaDependenciesWithUnevaluatedRequireFallback() throws Exception {
        String schema = "{\"$schema\":\"https://json-schema.org/draft/2019-09/schema\","
                + "\"properties\":{\"a\":true},"
                + "\"dependencies\":{\"a\":{\"patternProperties\":{\"^b\":true}}},"
                + "\"unevaluatedProperties\":false}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("dependencies + unevaluatedProperties"),
                result.diagnostics());
    }

    @Test
    void rejectsUnsupportedSchemaWhenFallbackDisabled() throws Exception {
        String schema = "{\"type\":\"object\",\"allOf\":[{\"anyOf\":[{\"properties\":{\"name\":true}},{\"properties\":{\"other\":true}}]}],"
                + "\"unevaluatedProperties\":false}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("allOf + unevaluatedProperties"), result.diagnostics());
    }


    @Test
    void neutralApplicatorCompilesRegardlessOfJavaShape() throws Exception {
        // Schema semantics, not a Java parameter's static shape, decide fallback.
        String schema = "{\"allOf\":[true],\"unevaluatedItems\":false}";
        for (String type : new String[]{"String", "int", "Model"}) {
            String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                    + "@CompiledValidator(fallback=false) public interface Check { "
                    + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                    + ") boolean valid(" + type + " value); }";
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Model.java", MODEL, "fixture/Check.java", source),
                    CodegenProcessor.class);
            assertTrue(result.success, type + "\n" + result.diagnostics());
            assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
        }
    }


    @Test
    void acceptsCoverageNeutralRequireValidWithoutFallback() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                "{\"allOf\":[true],\"unevaluatedProperties\":false}") + ") "
                        + "void requireValid(Model value); }");
        assertTrue(result.success, result.diagnostics());
        assertFalse(result.generatedSource("fixture/Check_Impl.java").contains(".isValid("));
    }


    @Test
    void rejectsResultWithoutExplicitFallback() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral("true") + ") "
                        + "org.sjf4j.schema.ValidationResult validate(Model value); }");
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("ValidationResult methods require @CompiledValidator(fallback=true)"),
                result.diagnostics());
    }

    @Test
    void allowsResultWithExplicitFallback() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=true) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral("true") + ") "
                        + "org.sjf4j.schema.ValidationResult validate(Model value); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains(".validate("), generated);
        // Inline schemas need no resource loader, even on the runtime fallback path.
        assertFalse(generated.contains("SchemaLoader.Local("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> model = loader.loadClass("fixture.Model");
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            org.sjf4j.schema.ValidationResult validated =
                    (org.sjf4j.schema.ValidationResult) impl.getMethod("validate", model)
                            .invoke(validator, model.getConstructor().newInstance());
            assertTrue(validated.isValid());
        }
    }

    @Test
    void resourceFallbackRetainsDefiningLoader(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory)
            throws Exception {
        java.nio.file.Path schema = directory.resolve("schema.json");
        java.nio.file.Files.writeString(schema, "true");
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=true) public interface Check { "
                        + "@ValidJsonSchema(ref=" + org.sjf4j.processor.code.JavaWriter.stringLiteral(
                                schema.toUri().toString()) + ") "
                        + "org.sjf4j.schema.ValidationResult validate(Model value); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        // Resource-backed schemas must still use the generated validator's
        // defining loader rather than SchemaLoader's parent loader.
        assertTrue(generated.contains(".class.getClassLoader()"), generated);
        assertTrue(generated.contains("SchemaLoader.Local("), generated);
        assertTrue(generated.contains("REGISTRY.resolve(") && generated.contains(", loader)"), generated);
        assertFalse(generated.contains("loader.load("), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> model = loader.loadClass("fixture.Model");
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            org.sjf4j.schema.ValidationResult validated =
                    (org.sjf4j.schema.ValidationResult) impl.getMethod("validate", model)
                            .invoke(validator, model.getConstructor().newInstance());
            assertTrue(validated.isValid());
        }
    }

    @Test
    void defaultFallbackRejectsUnsupportedChecks() throws Exception {
        String schema = "{\"anyOf\":[true,{\"properties\":{\"name\":true}}],\"unevaluatedProperties\":false}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value); }");
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("anyOf + unevaluatedProperties"), result.diagnostics());
    }


    @Test
    void allowsStrictFormatParameterOnFullyDirectMethod() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=false) public interface Check { "
                        + "@ValidJsonSchema(\"{\\\"type\\\":\\\"object\\\","
                        + "\\\"properties\\\":{\\\"name\\\":{\\\"type\\\":\\\"string\\\","
                        + "\\\"minLength\\\":2}}}\") "
                        + "boolean valid(Model value, boolean strict); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("boolean strict"), generated);
        assertTrue(generated.contains(".codePointCount("), generated);
        assertFalse(generated.contains("SchemaFallbacks.SchemaPlan.ROOT.isValid"), generated);
    }

    @Test
    void rejectsBoxedStrictFormatParameter() throws Exception {
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator public interface Check { "
                        + "@ValidJsonSchema(\"true\") "
                        + "boolean valid(Model value, Boolean strict); }");
        assertFalse(result.success);
        assertTrue(result.diagnostics().contains("optional primitive boolean"), result.diagnostics());
    }

    @Test
    void creekPhaseGeneratesDirectChecksAndOnlyLocalizedItemFallback() throws Exception {
        String model = "package fixture; import java.util.*; import java.math.*; "
                + "public final class Model { public enum Kind { THIS, THAT } "
                + "public BigDecimal getDecimal() { return BigDecimal.ONE; } "
                + "public Kind getAnEnum() { return Kind.THIS; } "
                + "public String getName() { return \"good\"; } "
                + "public List<String> getList() { return List.of(\"ok\"); } "
                + "public List<Object> getPolymorphicTypes() { return List.of(\"A\"); } }";
        String schema = "{"
                + "\"$schema\":\"https://json-schema.org/draft/2020-12/schema\","
                + "\"title\":\"Creek phase\", \"type\":\"object\", \"additionalProperties\":false,"
                + "\"required\":[\"decimal\",\"name\",\"list\",\"polymorphicTypes\"],"
                + "\"properties\":{"
                + "\"decimal\":{\"type\":\"number\",\"exclusiveMinimum\":0},"
                + "\"anEnum\":{\"type\":\"string\",\"enum\":[\"THIS\",\"THAT\"]},"
                + "\"name\":{\"type\":\"string\",\"minLength\":2},"
                + "\"list\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}},"
                + "\"polymorphicTypes\":{\"type\":\"array\",\"minItems\":1,"
                + "\"items\":{\"oneOf\":[{\"type\":\"string\",\"enum\":[\"A\"]},"
                + "{\"type\":\"number\",\"minimum\":1}]}}}}";
        String validator = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=true) public interface Check { "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") boolean valid(Model value, boolean strictFormat); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", model,
                "fixture/Check.java", validator), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("Numbers.compare"), generated);
        assertTrue(generated.contains("codePointCount"), generated);
        assertTrue(generated.contains("for (") && generated.contains(".size()"), generated);
        assertTrue(generated.contains("private static boolean _matchesSchema"), generated);
        assertTrue(generated.contains("matchCount"), generated);
        assertFalse(generated.contains("_ITEM.isValid("), generated);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
    }

    @Test
    void generatesNativeTypedOperationsAndNodesOnlyForObjectProperties() throws Exception {
        String model = "package fixture; import java.math.BigDecimal; import java.util.List; "
                + "public final class Model { "
                + "public String getText() { return \"aa\"; } "
                + "public BigDecimal getDecimal() { return BigDecimal.ONE; } "
                + "public List<String> getWords() { return List.of(\"aa\"); } "
                + "public Object getUnknown() { return \"aa\"; } }";
        String schema = "{\"type\":\"object\",\"properties\":{"
                + "\"text\":{\"type\":\"string\",\"minLength\":2},"
                + "\"decimal\":{\"type\":\"number\",\"minimum\":1},"
                + "\"words\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":2}},"
                + "\"unknown\":{\"type\":\"string\",\"maxLength\":4}}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema)
                + ") boolean valid(Model value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", model, "fixture/Check.java", source),
                CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");

        assertTrue(generated.contains("getText()") && generated.contains(".codePointCount("), generated);
        assertTrue(generated.contains("getDecimal()") && generated.contains("Numbers.compare("), generated);
        assertTrue(generated.contains("for (") && generated.contains(" item"), generated);
        assertFalse(generated.contains("instanceof String"), generated);
        assertFalse(generated.contains("instanceof Number"), generated);
        assertTrue(generated.contains("Nodes.toString("), generated);
        assertFalse(generated.contains("org.sjf4j.Nodes.toNumber("), generated);
        assertFalse(generated.contains(".ROOT.isValid("), generated);
    }

    @Test
    void annotatedStrictFormatMethodResolvesBothReflectionParameters() throws Exception {
        String schema = "{\"type\":\"object\",\"properties\":{\"name\":{\"format\":\"email\"}}}";
        NavigatorTestCompiler.Result result = compile(
                "@CompiledValidator(fallback=true) public interface Check { "
                        + "@ValidJsonSchema(" + org.sjf4j.processor.code.JavaWriter.stringLiteral(schema) + ") "
                        + "boolean valid(Model value, boolean strictFormat); }");
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        // The format keyword now compiles independently; the method keeps
        // the strictFormat parameter without installing a reflection fallback.
        assertTrue(generated.contains("public boolean valid(Model value, boolean strictFormat)"), generated);
        assertTrue(generated.contains("FormatValidator.of(\"email\")"), generated);
        assertFalse(generated.contains("getMethod(\"valid\""), generated);
    }

    @Test
    void inheritedGenericFallbackUsesErasedDeclarationForAnnotationLookup() throws Exception {
        String base = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "public interface Base<T> { "
                + "@ValidJsonSchema(\"{\\\"type\\\":\\\"string\\\"}\") "
                + "org.sjf4j.schema.ValidationResult validate(T value, boolean strictFormat); "
                + "org.sjf4j.schema.ValidationResult check("
                + "@ValidJsonSchema(\"{\\\"minLength\\\":2}\") T value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                "fixture/Base.java", base,
                "fixture/Check.java", "package fixture; import org.sjf4j.annotation.schema.*; "
                        + "@CompiledValidator(fallback=true) public interface Check extends Base<String> {}"),
                CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(generated.contains("getMethod(\"validate\", Object.class, boolean.class)")
                || generated.contains("getMethod(\"validate\", java.lang.Object.class, boolean.class)"), generated);
        assertTrue(generated.contains("getMethod(\"check\", Object.class)")
                || generated.contains("getMethod(\"check\", java.lang.Object.class)"), generated);
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object validator = impl.getConstructor().newInstance();
            org.sjf4j.schema.ValidationResult valid =
                    (org.sjf4j.schema.ValidationResult) impl.getMethod("validate", String.class, boolean.class)
                            .invoke(validator, "ok", false);
            assertTrue(valid.isValid());
            org.sjf4j.schema.ValidationResult invalid =
                    (org.sjf4j.schema.ValidationResult) impl.getMethod("check", String.class)
                            .invoke(validator, "x");
            assertFalse(invalid.isValid());
        }
    }

    private static NavigatorTestCompiler.Result compile(String source) throws Exception {
        return NavigatorTestCompiler.compile(Map.of(
                "fixture/Model.java", MODEL,
                "fixture/Check.java", "package fixture; "
                        + "import org.sjf4j.annotation.schema.*; " + source),
                CodegenProcessor.class);
    }
}
