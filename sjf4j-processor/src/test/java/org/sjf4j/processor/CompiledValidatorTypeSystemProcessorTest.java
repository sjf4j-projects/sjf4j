package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorTypeSystemProcessorTest {

    private static String method(String name, String type, String schema) {
        return "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "boolean " + name + "(" + type + " value); ";
    }



    @Test
    void homogeneousListUsesIndexedAccessOnlyForRandomAccess() throws Exception {
        String schema = "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":2}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("valid", "java.util.List<String>", schema)
                + method("set", "java.util.Set<String>", schema)
                + "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + "void requireValid(java.util.List<String> value); }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("instanceof RandomAccess") || code.contains("instanceof java.util.RandomAccess"), code);
        assertTrue(code.contains("value.get("), code);
        assertEquals(1, code.split("instanceof (?:java\\.util\\.)?RandomAccess", -1).length - 1, code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            var valid = impl.getMethod("valid", List.class);
            var require = impl.getMethod("requireValid", List.class);
            var set = impl.getMethod("set", Set.class);
            var plan = org.sjf4j.schema.JsonSchema.fromJson(schema).formulate();
            for (List<String> values : List.of(List.<String>of(), List.of("ok", "yes"),
                    List.of("ok", "x"), java.util.Arrays.asList("ok", null))) {
                for (List<String> input : List.of(new java.util.ArrayList<>(values),
                        new java.util.LinkedList<>(values), values)) {
                    assertEquals(plan.isValid(input), valid.invoke(check, input));
                }
            }
            // Probe which access path is executed, not just the generated text.
            int[] indexed = {0};
            int[] sequential = {0};
            List<String> random = new java.util.ArrayList<String>(List.of("ok", "yes")) {
                @Override public String get(int index) { indexed[0]++; return super.get(index); }
            };
            List<String> linked = new java.util.LinkedList<String>(List.of("ok", "yes")) {
                @Override public String get(int index) { fail("Sequential list must not use indexed access"); return super.get(index); }
                @Override public java.util.Iterator<String> iterator() { sequential[0]++; return super.iterator(); }
            };
            assertEquals(true, valid.invoke(check, random));
            assertEquals(2, indexed[0]);
            assertEquals(true, valid.invoke(check, linked));
            assertEquals(1, sequential[0]);
            assertEquals(false, valid.invoke(check, new Object[]{null}));
            assertEquals(true, set.invoke(check, Set.of("ok", "yes")));
            assertEquals(false, set.invoke(check, Set.of("ok", "x")));
            for (List<String> input : List.of(new java.util.ArrayList<>(List.of("ok", "x")),
                    new java.util.LinkedList<>(List.of("ok", "x")))) {
                var ex = assertThrows(java.lang.reflect.InvocationTargetException.class,
                        () -> require.invoke(check, input));
                var failure = assertInstanceOf(org.sjf4j.schema.ValidationException.class, ex.getCause());
                assertEquals("/1", failure.getResult().getLastError().getInstancePs().rootedPointerExpr());
            }
        }
    }

    @Test
    void typedStringEnumUsesDirectEqualityAndSwitch() throws Exception {
        // Aa and BB share a Java hash code; a correct switch must still check equality.
        String wide = "{\"type\":\"string\",\"enum\":[\"Aa\",\"BB\",\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"]}";
        String small = "{\"enum\":[\"yes\",\"no\"]}";
        String array = "{\"type\":\"array\",\"items\":" + wide + "}";
        String mixed = "{\"enum\":[\"Aa\",null,1]}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("wide", "String", wide) + method("small", "String", small)
                + method("items", "java.util.List<String>", array)
                + method("raw", "Object", wide) + method("mixed", "String", mixed) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("case \"Aa\":"), code);
        assertTrue(code.contains("\"yes\".equals("), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            var w = impl.getMethod("wide", String.class);
            var s = impl.getMethod("small", String.class);
            var r = impl.getMethod("raw", Object.class);
            var m = impl.getMethod("mixed", String.class);
            var items = impl.getMethod("items", List.class);
            var plan = org.sjf4j.schema.JsonSchema.fromJson(wide).formulate();
            for (String value : new String[]{null, "Aa", "BB", "a", "f", "not-member", ""}) {
                assertEquals(plan.isValid(value), w.invoke(check, value));
                assertEquals(plan.isValid(value), r.invoke(check, value));
            }
            assertEquals(false, r.invoke(check, 1));
            assertEquals(true, s.invoke(check, "yes"));
            assertEquals(false, s.invoke(check, new Object[]{null}));
            assertEquals(true, m.invoke(check, new Object[]{null}));
            assertEquals(false, m.invoke(check, "1"));
            assertEquals(true, items.invoke(check, List.of("Aa", "BB", "f")));
            assertEquals(false, items.invoke(check, List.of("Aa", "unknown")));
            assertEquals(false, items.invoke(check, java.util.Arrays.asList("Aa", null)));
        }
    }

    @Test
    void stringDiscriminatorPreservesMissingAndOverlappingBranches() throws Exception {
        String branches = java.util.stream.IntStream.range(0, 3)
                .mapToObj(i -> "{\"type\":\"object\",\"properties\":{\"tag\":{\"const\":\"t" + i
                        + "\"},\"n\":{\"const\":" + i + "}}}")
                .collect(java.util.stream.Collectors.joining(","));
        String any = "{\"anyOf\":[" + branches + "]}";
        String one = "{\"oneOf\":[" + branches + "]}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("any", "Object", any) + method("one", "Object", one) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("switch (discriminator"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method a = impl.getMethod("any", Object.class);
            java.lang.reflect.Method o = impl.getMethod("one", Object.class);
            Map<String, Object> explicitNull = new java.util.HashMap<>();
            explicitNull.put("tag", null);
            for (Object input : List.of(Map.of("tag", "t2", "n", 2), Map.of("n", 1))) {
                assertEquals(true, a.invoke(check, input));
                assertEquals(true, o.invoke(check, input));
            }
            for (Object input : List.of(Map.of("tag", "t2", "n", 1), Map.of("tag", "unknown"),
                    Map.of("tag", 2), explicitNull, List.of())) {
                assertEquals(false, a.invoke(check, input));
                assertEquals(false, o.invoke(check, input));
            }
            assertEquals(true, a.invoke(check, Map.of()));
            assertEquals(false, o.invoke(check, Map.of()));
        }
    }

    @Test
    void discriminatorSpecializationDoesNotChangeSharedReferences() throws Exception {
        String defs = java.util.stream.IntStream.range(0, 3)
                .mapToObj(i -> "\"b" + i + "\":{\"type\":\"object\",\"properties\":{\"tag\":{\"const\":\"t"
                        + i + "\"},\"n\":{\"const\":" + i + "}}}")
                .collect(java.util.stream.Collectors.joining(","));
        String refs = java.util.stream.IntStream.range(0, 3)
                .mapToObj(i -> "{\"$ref\":\"#/definitions/b" + i + "\"}")
                .collect(java.util.stream.Collectors.joining(","));
        String schema = "{\"definitions\":{" + defs + "},\"allOf\":[{\"anyOf\":[" + refs
                + "]},{\"$ref\":\"#/definitions/b0\"}]}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("valid", "Object", schema) + method("typed", "Bean", schema)
                + " public static final class Bean { public String tag; public int n; } }";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Object.class);
            assertEquals(true, valid.invoke(check, Map.of("tag", "t0", "n", 0)));
            assertEquals(false, valid.invoke(check, Map.of("tag", "t1", "n", 1)));
            assertEquals(false, valid.invoke(check, Map.of("tag", "t0", "n", 1)));
            Class<?> bean = loader.loadClass("fixture.Check$Bean");
            Object value = bean.getConstructor().newInstance();
            java.lang.reflect.Method typed = impl.getMethod("typed", bean);
            bean.getField("tag").set(value, "t0");
            assertEquals(true, typed.invoke(check, value));
            bean.getField("tag").set(value, "t1");
            bean.getField("n").setInt(value, 1);
            assertEquals(false, typed.invoke(check, value));
        }
    }



    @Test
    void equivalentSelectedBranchesSharePredicateWithoutCollapsingMissingTagMatches() throws Exception {
        String branches = java.util.stream.IntStream.range(0, 3)
                .mapToObj(i -> "{\"type\":\"object\",\"properties\":{\"tag\":{\"type\":\"string\",\"const\":\"t" + i
                        + "\"},\"versions\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"enum\":[\""
                        + (i == 2 ? "different" : "same") + "\"]}}}}")
                .collect(java.util.stream.Collectors.joining(","));
        String any = "{\"anyOf\":[" + branches + "]}";
        String one = "{\"oneOf\":[" + branches + "]}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Model extends org.sjf4j.JsonObject { public String tag; public java.util.List<String> versions; } "
                + method("any", "Model", any) + method("one", "Model", one) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(java.util.regex.Pattern.compile("case \"t0\":\\s+case \"t1\":").matcher(code).find(), code);
        var anyPlan = org.sjf4j.schema.JsonSchema.fromJson(any).formulate();
        var onePlan = org.sjf4j.schema.JsonSchema.fromJson(one).formulate();
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            Class<?> model = loader.loadClass("fixture.Check$Model");
            var a = impl.getMethod("any", model);
            var o = impl.getMethod("one", model);
            for (String tag : new String[]{null, "t0", "t1", "t2", "unknown"}) {
                for (java.util.List<String> versions : java.util.Arrays.<java.util.List<String>>asList(null,
                        java.util.List.of(), java.util.List.of("same"), java.util.List.of("different"),
                        java.util.List.of("unknown"), java.util.Arrays.asList((String) null))) {
                    org.sjf4j.JsonObject value = (org.sjf4j.JsonObject) model.getConstructor().newInstance();
                    model.getField("tag").set(value, tag);
                    model.getField("versions").set(value, versions);
                    assertEquals(anyPlan.isValid(value), a.invoke(check, value));
                    assertEquals(onePlan.isValid(value), o.invoke(check, value));
                }
            }
        }
    }

    @Test
    void jojoDiscriminatorPreservesMissingAndDynamicKeys() throws Exception {
        String branches = java.util.stream.IntStream.range(0, 3)
                .mapToObj(i -> "{\"type\":\"object\",\"properties\":{\"tag\":{\"const\":\"t" + i
                        + "\"},\"n\":{\"const\":" + i + "},\"extra\":{}},"
                        + "\"required\":[\"extra\"],\"additionalProperties\":false}")
                .collect(java.util.stream.Collectors.joining(","));
        String any = "{\"anyOf\":[" + branches + "]}";
        String one = "{\"oneOf\":[" + branches + "]}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Model extends org.sjf4j.JsonObject { public String tag; public Integer n; } "
                + method("any", "Model", any) + method("one", "Model", one) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("switch (discriminator"), code);
        assertTrue(code.contains("value.tag"), code);
        var anyPlan = org.sjf4j.schema.JsonSchema.fromJson(any).formulate();
        var onePlan = org.sjf4j.schema.JsonSchema.fromJson(one).formulate();
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            Class<?> model = loader.loadClass("fixture.Check$Model");
            var a = impl.getMethod("any", model);
            var o = impl.getMethod("one", model);
            for (String tag : new String[]{null, "t0", "t1", "t2", "unknown"}) {
                for (Integer n : new Integer[]{null, 0, 1, 2, 3}) {
                    for (int extras = 0; extras < 3; extras++) {
                        org.sjf4j.JsonObject value = (org.sjf4j.JsonObject) model.getConstructor().newInstance();
                        model.getField("tag").set(value, tag);
                        model.getField("n").set(value, n);
                        if (extras != 0) value.put("extra", null);
                        if (extras == 2) value.put("unknown", true);
                        assertEquals(anyPlan.isValid(value), a.invoke(check, value));
                        assertEquals(onePlan.isValid(value), o.invoke(check, value));
                    }
                }
            }
        }
    }

    @Test
    void nestedObjectPropertiesRetainTheirJavaProjection() throws Exception {
        String schema = """
                {"type":"object","properties":{
                  "child":{"type":"object","properties":{"name":{"type":"string","minLength":2}}},
                  "other":{"$ref":"#/$defs/child"},
                  "json":{"type":"object","required":["name"]}
                },"$defs":{"child":{"type":"object","properties":{"name":{"type":"string","minLength":2}}}}}
                """;
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "public final class Child { public String name = \"ok\"; } "
                + "public final class Parent { public Child child = new Child(); "
                + "public Child getOther() { return child; } "
                + "public org.sjf4j.JsonObject json = org.sjf4j.JsonObject.of(\"name\", \"ok\"); } "
                + method("typed", "Parent", schema)
                + method("raw", "java.util.Map<String,Object>", schema)
                + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("Child child = value.child;"), code);
        assertTrue(code.contains("Child other = value.getOther();"), code);
        assertFalse(code.contains("SchemaPlan"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            Class<?> parent = loader.loadClass("fixture.Check$Parent");
            Object bean = parent.getConstructor().newInstance();
            java.lang.reflect.Method typed = impl.getMethod("typed", parent);
            java.lang.reflect.Method raw = impl.getMethod("raw", Map.class);
            assertEquals(true, typed.invoke(check, bean));
            assertEquals(true, raw.invoke(check, Map.of("child", Map.of("name", "ok"),
                    "other", Map.of("name", "ok"), "json", Map.of("name", "ok"))));
            Object child = parent.getField("child").get(bean);
            child.getClass().getField("name").set(child, "x");
            assertEquals(false, typed.invoke(check, bean));
            assertEquals(false, raw.invoke(check, Map.of("child", Map.of("name", "x"))));
            parent.getField("child").set(bean, null);
            // Neither child nor other is required. Their physically null Java members are absent.
            assertEquals(true, org.sjf4j.schema.JsonSchema.fromJson(schema).formulate().isValid(bean));
            assertEquals(true, typed.invoke(check, bean));
            assertEquals(false, raw.invoke(check, java.util.Collections.singletonMap("child", null)));
        }
    }

    @Test
    void wideNestedObjectsUseIndependentPredicates() throws Exception {
        String properties = java.util.stream.IntStream.range(0, 8)
                .mapToObj(i -> "\"p" + i + "\":{\"type\":\"string\",\"minLength\":2}")
                .collect(java.util.stream.Collectors.joining(","));
        String child = "{\"type\":\"object\",\"properties\":{" + properties + "}}";
        String schema = "{\"type\":\"object\",\"properties\":{\"child\":" + child
                + ",\"items\":{\"type\":\"array\",\"items\":" + child + "}}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("valid", "java.util.Map<String,Object>", schema) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("private static boolean _matchesSchema"), code);
        assertFalse(code.contains("SchemaPlan"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", Map.class);
            assertEquals(true, valid.invoke(check, Map.of()));
            assertEquals(true, valid.invoke(check, Map.of("child", Map.of("p7", "ok"),
                    "items", List.of(Map.of("p0", "ok")))));
            assertEquals(false, valid.invoke(check, Map.of("child", Map.of("p7", "x"))));
            assertEquals(false, valid.invoke(check, Map.of("items", List.of(Map.of("p0", "x")))));
            assertEquals(false, valid.invoke(check, Map.of("child", "wrong shape")));
        }
    }

    @Test
    void collectionChildrenUseSharedReadableTypes() throws Exception {
        String strings = "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":2}}";
        String numbers = "{\"type\":\"array\",\"items\":{\"type\":\"integer\",\"minimum\":2}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("upper", "java.util.List<? extends String>", strings)
                + method("lower", "java.util.List<? super String>", strings)
                + method("numbers", "java.util.Set<? extends Integer>", numbers)
                + method("concrete", "java.util.ArrayList<String>", strings)
                + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(code.contains("SchemaPlan"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            assertEquals(true, impl.getMethod("upper", List.class).invoke(check, List.of("ok")));
            assertEquals(false, impl.getMethod("upper", List.class).invoke(check, List.of("x")));
            assertEquals(true, impl.getMethod("lower", List.class).invoke(check, List.of("ok")));
            assertEquals(false, impl.getMethod("lower", List.class).invoke(check, List.of(3)));
            assertEquals(true, impl.getMethod("numbers", Set.class).invoke(check, Set.of(3)));
            assertEquals(false, impl.getMethod("numbers", Set.class).invoke(check, Set.of(1)));
            assertEquals(true, impl.getMethod("concrete", java.util.ArrayList.class)
                    .invoke(check, new java.util.ArrayList<>(List.of("ok"))));
            assertEquals(false, impl.getMethod("concrete", java.util.ArrayList.class)
                    .invoke(check, new java.util.ArrayList<>(List.of("x"))));
        }
    }

    @Test
    void collectionDeclarationUsesActualRuntimeShape() throws Exception {
        String schema = "{\"type\":\"array\",\"items\":{\"type\":\"string\",\"minLength\":2}}";
        String source = "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + method("valid", "java.util.Collection<String>", schema) + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Check_Impl.java");
        assertFalse(generated.contains("SchemaPlan"), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", java.util.Collection.class);
            assertEquals(true, valid.invoke(check, List.of("ok")));
            assertEquals(false, valid.invoke(check, List.of("x")));
            assertEquals(false, valid.invoke(check, new java.util.ArrayDeque<>(List.of("ok"))));
        }
    }

    @Test
    void localExternalAdapterTakesPrecedenceOverBuiltinUuidProjection() throws Exception {
        String source = "package fixture; import java.util.UUID; "
                + "import org.sjf4j.JsonType; import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=false) public interface Check { "
                + "ExternalNode<UUID,Object> ADAPTER = new ExternalNode<UUID,Object>() { "
                + "public Class<UUID> nodeType() { return UUID.class; } "
                + "public Class<Object> childType() { return Object.class; } "
                + "public JsonType jsonType(UUID node) { return JsonType.NUMBER; } "
                + "public Number toNumber(UUID node) { return node.getLeastSignificantBits(); } }; "
                + method("valid", "UUID", "{\"type\":\"integer\",\"minimum\":2}") + "}";
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(
                Map.of("fixture/Check.java", source), CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Check_Impl.java");
        assertTrue(code.contains("ADAPTER.toNumber("), code);
        assertFalse(code.contains("SchemaPlan"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Check_Impl");
            Object check = impl.getConstructor().newInstance();
            assertEquals(true, impl.getMethod("valid", UUID.class).invoke(check, new UUID(0, 3)));
            assertEquals(false, impl.getMethod("valid", UUID.class).invoke(check, new UUID(0, 1)));
            assertEquals(false, impl.getMethod("valid", UUID.class).invoke(check, (Object) null));
        }
    }
}
