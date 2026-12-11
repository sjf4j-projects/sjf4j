package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.processor.code.JavaWriter;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledValidatorExternalNodeProcessorTest {
    private static Map<String, String> fixtures() {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; public final class Tree { public final Object raw; "
                + "public Tree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Holder.java",
                "package fixture; public final class Holder { public Tree tree; }");
        sources.put("fixture/Extensions.java",
                "package fixture; import java.util.*; import org.sjf4j.JsonType; "
                + "import org.sjf4j.external.ExternalNode; "
                + "public interface Extensions { ExternalNode<Tree,Tree> ADAPTER = new ExternalNode<Tree,Tree>() { "
                + "public Class<Tree> nodeType() { return Tree.class; } "
                + "public Class<Tree> childType() { return Tree.class; } "
                + "public JsonType jsonType(Tree node) { return JsonType.of(node.raw); } "
                + "public String toString(Tree node) { return (String) node.raw; } "
                + "public Number toNumber(Tree node) { return (Number) node.raw; } "
                + "public Boolean toBoolean(Tree node) { return (Boolean) node.raw; } "
                + "public int sizeInObject(Tree node) { return ((Map<?,?>)node.raw).size(); } "
                + "public boolean containsInObject(Tree node, String key) { return ((Map<?,?>)node.raw).containsKey(key); } "
                + "public Tree getInObject(Tree node, String key) { return (Tree)((Map<?,?>)node.raw).get(key); } "
                + "public Set<String> keySetInObject(Tree node) { return ((Map<String,Tree>)node.raw).keySet(); } "
                + "public int sizeInArray(Tree node) { return ((List<?>)node.raw).size(); } "
                + "public Iterator<Tree> iteratorInArray(Tree node) { return ((List<Tree>)node.raw).iterator(); } "
                + "}; }");
        return sources;
    }

    private static String method(String name, String type, String schema, boolean diagnostic) {
        return "@ValidJsonSchema(" + JavaWriter.stringLiteral(schema) + ") "
                + (diagnostic ? "void " : "boolean ") + name + "(" + type + " value); ";
    }

    private static NavigatorTestCompiler.Result compile(boolean fallback, String methods) throws Exception {
        Map<String, String> sources = fixtures();
        sources.put("fixture/Validator.java", "package fixture; import org.sjf4j.annotation.schema.*; "
                + "@CompiledValidator(fallback=" + fallback + ") public interface Validator extends Extensions { "
                + methods + "}");
        return NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
    }

    @Test
    void localAdapterValidatesNativeShapesWithoutRuntimeRegistration() throws Exception {
        String object = "{\"type\":\"object\",\"required\":[\"name\",\"nil\"],\"minProperties\":2,"
                + "\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2},\"nil\":{\"type\":\"null\"}},"
                + "\"patternProperties\":{\"^x\":{\"type\":\"integer\",\"minimum\":2}},"
                + "\"propertyNames\":{\"pattern\":\"^[a-z]+$\"},"
                + "\"dependentSchemas\":{\"name\":{\"required\":[\"nil\"]}},"
                + "\"additionalProperties\":false}";
        String array = "{\"type\":\"array\",\"minItems\":2,\"maxItems\":3,"
                + "\"prefixItems\":[{\"type\":\"integer\"}],"
                + "\"items\":{\"type\":[\"string\",\"null\"]},"
                + "\"contains\":{\"const\":\"ok\"}}";
        String scalar = "{\"enum\":[null,\"ok\",3,true]}";
        String holder = "{\"type\":\"object\",\"properties\":{\"tree\":{\"type\":\"string\",\"pattern\":\"^ok$\"}}}";
        String recursive = "{\"$ref\":\"#/$defs/node\",\"$defs\":{\"node\":{"
                + "\"type\":[\"object\",\"null\"],\"properties\":{\"next\":{\"$ref\":\"#/$defs/node\"}}}}}";
        NavigatorTestCompiler.Result result = compile(false,
                method("object", "Tree", object, false)
                + method("array", "Tree", array, false)
                + method("scalar", "Tree", scalar, false)
                + method("holder", "Holder", holder, false)
                + method("recursive", "Tree", recursive, false)
                + method("require", "Tree", object, true));
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Validator_Impl.java");
        for (String operation : Arrays.asList("jsonType", "toString", "toNumber", "toBoolean",
                "sizeInObject", "containsInObject", "getInObject", "keySetInObject",
                "sizeInArray", "iteratorInArray")) {
            assertTrue(code.contains("Extensions.ADAPTER." + operation + "("), code);
        }
        assertFalse(code.contains("SchemaPlan"), code);
        assertFalse(code.contains("accessForValueRawInObject("), code);
        assertFalse(code.contains("Nodes.iteratorInArray("), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Class<?> holderType = loader.loadClass("fixture.Holder");
            Class<?> validatorType = loader.loadClass("fixture.Validator_Impl");
            Object validator = validatorType.getConstructor().newInstance();
            Constructor<?> node = tree.getConstructor(Object.class);
            Object nil = node.newInstance((Object) null);
            Object ok = node.newInstance("ok");
            Object three = node.newInstance(new java.math.BigDecimal("3.0"));
            Object one = node.newInstance(1);
            assertNull(org.sjf4j.external.ExternalRegistry.resolve(tree));

            Map<String, Object> members = new LinkedHashMap<>();
            members.put("name", ok);
            members.put("nil", nil);
            members.put("x", three);
            Object objectNode = node.newInstance(members);
            java.lang.reflect.Method objectMethod = validatorType.getMethod("object", tree);
            assertEquals(true, objectMethod.invoke(validator, objectNode));
            members.put("nil", null);
            assertEquals(true, objectMethod.invoke(validator, objectNode));
            members.remove("nil");
            assertEquals(false, objectMethod.invoke(validator, objectNode));
            members.put("nil", nil);
            members.put("x", one);
            assertEquals(false, objectMethod.invoke(validator, objectNode));
            assertEquals(false, objectMethod.invoke(validator, nil));
            assertEquals(false, objectMethod.invoke(validator, (Object) null));
            InvocationTargetException error = assertThrows(InvocationTargetException.class,
                    () -> validatorType.getMethod("require", tree).invoke(validator, objectNode));
            assertTrue(error.getCause() instanceof org.sjf4j.schema.ValidationException);

            java.lang.reflect.Method arrayMethod = validatorType.getMethod("array", tree);
            assertEquals(true, arrayMethod.invoke(validator, node.newInstance(Arrays.asList(three, ok, nil))));
            assertEquals(true, arrayMethod.invoke(validator, node.newInstance(Arrays.asList(three, ok, null))));
            assertEquals(false, arrayMethod.invoke(validator, node.newInstance(Arrays.asList(three, nil))));
            assertEquals(false, arrayMethod.invoke(validator, node.newInstance(Arrays.asList(ok, ok))));

            java.lang.reflect.Method scalarMethod = validatorType.getMethod("scalar", tree);
            for (Object value : Arrays.asList(null, nil, ok, three, node.newInstance(true))) {
                assertEquals(true, scalarMethod.invoke(validator, value));
            }
            assertEquals(false, scalarMethod.invoke(validator, node.newInstance(false)));
            assertEquals(false, scalarMethod.invoke(validator, objectNode));

            Object holderValue = holderType.getConstructor().newInstance();
            holderType.getField("tree").set(holderValue, ok);
            assertEquals(true, validatorType.getMethod("holder", holderType).invoke(validator, holderValue));
            holderType.getField("tree").set(holderValue, one);
            assertEquals(false, validatorType.getMethod("holder", holderType).invoke(validator, holderValue));
            java.lang.reflect.Method recursiveMethod = validatorType.getMethod("recursive", tree);
            assertEquals(true, recursiveMethod.invoke(validator, node.newInstance(Map.of("next",
                    node.newInstance(Map.of("next", nil))))));
            assertEquals(false, recursiveMethod.invoke(validator, node.newInstance(Map.of("next", one))));
        }
    }

    @Test
    void arraySizeIsSharedForLocalExternalAdapter() throws Exception {
        String schema = "{\"minItems\":1,\"maxItems\":4,\"contains\":true,"
                + "\"minContains\":1,\"maxContains\":3,\"prefixItems\":[true,true],\"items\":false}";
        NavigatorTestCompiler.Result result = compile(false, method("validate", "Tree", schema, false));
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Validator_Impl.java");
        assertEquals(1, code.split(java.util.regex.Pattern.quote("Extensions.ADAPTER.sizeInArray("), -1).length - 1, code);
        assertFalse(code.contains("Nodes.sizeInArray("), code);
        assertFalse(code.contains("iteratorInArray("), code);
    }

    @Test
    void wrappedLocalAdapterKeepsItsDeclaredProjection() throws Exception {
        String schema = "{\"type\":[\"string\",\"null\"],\"minLength\":2}";
        NavigatorTestCompiler.Result result = compile(false,
                method("valid", "java.util.Optional<Tree>", schema, false));
        assertTrue(result.success, result.diagnostics());
        String code = result.generatedSource("fixture/Validator_Impl.java");
        assertTrue(code.contains("Extensions.ADAPTER.jsonType("), code);
        assertFalse(code.contains("SchemaPlan"), code);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Constructor<?> node = tree.getConstructor(Object.class);
            Class<?> impl = loader.loadClass("fixture.Validator_Impl");
            Object validator = impl.getConstructor().newInstance();
            java.lang.reflect.Method valid = impl.getMethod("valid", java.util.Optional.class);
            assertEquals(true, valid.invoke(validator, java.util.Optional.empty()));
            assertEquals(true, valid.invoke(validator, java.util.Optional.of(node.newInstance((Object) null))));
            assertEquals(true, valid.invoke(validator, java.util.Optional.of(node.newInstance("ok"))));
            assertEquals(false, valid.invoke(validator, java.util.Optional.of(node.newInstance("x"))));
            assertEquals(false, valid.invoke(validator, java.util.Optional.of(node.newInstance(3))));
        }
    }

    @Test
    void unsupportedLocalEqualityUsesExistingFallbackContract() throws Exception {
        String[] schemas = {
                "{\"uniqueItems\":true}",
                "{\"const\":{\"x\":1}}",
                "{\"enum\":[[1],null]}",
                "{\"properties\":{\"tree\":{\"uniqueItems\":true}}}"
        };
        for (int i = 0; i < schemas.length; i++) {
            String type = i == schemas.length - 1 ? "Holder" : "Tree";
            String declaration = method("validate", type, schemas[i], false);
            NavigatorTestCompiler.Result strict = compile(false, declaration);
            assertFalse(strict.success, strict.diagnostics());
            assertTrue(strict.diagnostics().contains("local ExternalNode"), strict.diagnostics());
            NavigatorTestCompiler.Result fallback = compile(true, declaration);
            assertTrue(fallback.success, fallback.diagnostics());
            String code = fallback.generatedSource("fixture/Validator_Impl.java");
            assertTrue(code.contains("SchemaPlan"), code);
            assertFalse(code.contains("Extensions.ADAPTER."), code);
        }
    }
}
