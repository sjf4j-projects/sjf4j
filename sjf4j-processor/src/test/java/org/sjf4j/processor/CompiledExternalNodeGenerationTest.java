package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ExternalNode carries no compile-time Object/Array/Value shape guarantee. */
class CompiledExternalNodeGenerationTest {

    @Test
    void externalNodeBaseAndConcreteTypesGenerateDynamicObntTraversal() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Root.java",
                "package fixture; public record Root("
                + "com.fasterxml.jackson.databind.JsonNode payload) {}");
        sources.put("fixture/Paths.java",
                "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$.payload.items[*].name\")"
                + "List<Object> typedPrefix(Root root);"
                + "@FindByPath(\"$.items[*].name\")"
                + "List<Object> jackson2(com.fasterxml.jackson.databind.JsonNode root);"
                + "@FindByPath(\"$.items[*].name\")"
                + "List<Object> jackson3(tools.jackson.databind.JsonNode root);"
                + "@FindByPath(\"$.items[*].name\")"
                + "List<Object> gson(com.google.gson.JsonElement root);"
                + "@FindByPath(\"$.items[*].name\")"
                + "List<Object> jsonp(jakarta.json.JsonValue root);"
                + "@FindByPath(\"$.items[*].name\")"
                + "List<Object> concrete(com.fasterxml.jackson.databind.node.ObjectNode root);"
                + "}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains(".payload()"), generated);
        assertTrue(generated.contains("JsonType.of("), generated);
        assertTrue(generated.contains("NodeWalker.getAccessInObject("), generated);
        assertTrue(generated.contains("NodeWalker.forEachArray("), generated);
        assertFalse(generated.contains(".find("), generated);
    }

    @Test
    void descendantSharesShapeAndFilterUsesQueryLocalAccess() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Paths.java",
                "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$..price\") List<Object> descendant(com.fasterxml.jackson.databind.JsonNode root);"
                + "@FindByPath(\"$.items[?(@.price > 10)].title\") "
                + "List<Object> filter(com.fasterxml.jackson.databind.JsonNode root);"
                + "}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertEquals(1, generated.split(java.util.regex.Pattern.quote("JsonType.of(current)"), -1).length - 1, generated);
        assertFalse(generated.contains("if (current != null)"), generated);
        assertTrue(generated.contains("PathSupport.value("), generated);
        assertTrue(generated.contains("else if ("), generated);
        assertFalse(generated.contains(".isObject() && !"), generated);
    }

    @Test
    void externalFilterEmitsCompiledPredicateWithoutFullPathEvaluation() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Paths.java",
                "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$.items[?(@.score > $.limit)].name\")"
                + "List<Object> filter(tools.jackson.databind.JsonNode root);"
                + "}");
        NavigatorTestCompiler.Result result =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());

        String generated = result.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains("FilterExpr.compare("), generated);
        assertTrue(generated.contains("FILTER_PATH"), generated);
        assertFalse(generated.contains(".evalTruth("), generated);
        assertTrue(generated.contains("NodeWalker.forEachArray("), generated);
        assertFalse(generated.contains(".find("), generated);
    }
    @Test
    void unsupportedWildcardFilterRequiresExplicitFallback() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Paths.java",
                "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$.items[?(@.scores[*])].name\")"
                + "List<Object> filter(java.util.Map<String,Object> root);"
                + "}");
        NavigatorTestCompiler.Result rejected =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(rejected.success);
        assertTrue(rejected.diagnostics().contains("cannot compile filter path selector"),
                rejected.diagnostics());

        sources.put("fixture/Paths.java",
                sources.get("fixture/Paths.java").replace("@CompiledNavigator public",
                        "@CompiledNavigator(fallback=true) public"));
        NavigatorTestCompiler.Result accepted =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(accepted.success, accepted.diagnostics());
        String generated = accepted.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains("FIND_FILTER"), generated);
        assertTrue(generated.contains(".evalTruth("), generated);
    }

    @Test
    void dynamicArrayLiteralRequiresExplicitFallback() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Paths.java",
                "package fixture; import java.util.List;"
                + "import org.sjf4j.annotation.path.*;"
                + "@CompiledNavigator public interface Paths {"
                + "@FindByPath(\"$.items[?(@.score in [@.low,@.high])].name\")"
                + "List<Object> filter(java.util.Map<String,Object> root);"
                + "}");
        NavigatorTestCompiler.Result strict =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(strict.success, strict.diagnostics());
        assertTrue(strict.diagnostics().contains("cannot compile filter dynamic array literal"),
                strict.diagnostics());

        sources.put("fixture/Paths.java", sources.get("fixture/Paths.java")
                .replace("@CompiledNavigator public", "@CompiledNavigator(fallback=true) public"));
        NavigatorTestCompiler.Result fallback =
                NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(fallback.success, fallback.diagnostics());
        String generated = fallback.generatedSource("fixture/Paths_Impl.java");
        assertTrue(generated.contains(".evalTruth("), generated);
        assertFalse(generated.contains(".find("), generated);
    }


    @Test
    void localExternalAdapterHandlesStaticGetAndPutWithoutRegistration() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Node.java",
                "package fixture; import java.util.*; "
                + "public final class Node { public final Map<String,Object> object = new HashMap<>(); "
                + "public final List<Object> array = new ArrayList<>(); public final boolean indexed; "
                + "public Node(boolean indexed) { this.indexed = indexed; } }");
        sources.put("fixture/Adapter.java",
                "package fixture; import org.sjf4j.JsonType; import org.sjf4j.external.ExternalNode; "
                + "public final class Adapter implements ExternalNode<Node> { "
                + "private final String prefix; public Adapter(String prefix) { this.prefix = prefix; } "
                + "public Class<Node> nodeType() { return Node.class; } "
                + "public JsonType jsonType(Node node) { return node.indexed ? JsonType.ARRAY : JsonType.OBJECT; } "
                + "public Object getInObject(Node node, String key) { return node.object.get(prefix + key); } "
                + "public boolean containsInObject(Node node, String key) { return node.object.containsKey(prefix + key); } "
                + "public Object putInObject(Node node, String key, Object value) { return node.object.put(prefix + key, value); } "
                + "public void getAccessInObject(Node node, String key, org.sjf4j.node.NodeWalker.Access out) { "
                + "out.node = node.object.get(prefix + key); out.present = node.object.containsKey(prefix + key); } "
                + "public void getAccessInArray(Node node, int idx, org.sjf4j.node.NodeWalker.Access out) { "
                + "int i = idx < 0 ? node.array.size() + idx : idx; if (i >= 0 && i < node.array.size()) { "
                + "out.node = node.array.get(i); out.present = true; } } "
                + "public void forEachObject(Node node, java.util.function.BiConsumer<String,Object> consumer) { "
                + "node.object.forEach((k,v) -> { if(k.startsWith(prefix)) consumer.accept(k.substring(prefix.length()),v); }); } "
                + "public void forEachArray(Node node, org.sjf4j.util.IdxConsumer<Object> consumer) { "
                + "for(int i=0;i<node.array.size();i++) consumer.accept(i,node.array.get(i)); } "
                + "public int sizeInArray(Node node) { return node.array.size(); } "
                + "public Object getInArray(Node node, int idx) { int i = idx < 0 ? node.array.size() + idx : idx; "
                + "return i < 0 || i >= node.array.size() ? null : node.array.get(i); } "
                + "public Object setInArray(Node node, int idx, Object value) { "
                + "return node.array.set(idx < 0 ? node.array.size() + idx : idx, value); } "
                + "public void addInArray(Node node, Object value) { node.array.add(value); } }");
        sources.put("fixture/Extensions.java",
                "package fixture; import org.sjf4j.external.ExternalNode; "
                + "public interface Extensions { ExternalNode<Node> ADAPTER = new Adapter(\"a:\"); }");
        sources.put("fixture/Paths.java",
                "package fixture; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Paths extends Extensions { "
                + "@GetByPath(\"$.name\") Object get(Node root); "
                + "@PutByPath(\"$.name\") Object put(Node root, Object value); "
                + "@GetByPath(\"$[-1]\") Object last(Node root); "
                + "@PutByPath(\"$[{index}]\") Object set(Node root, int index, Object value); "
                + "@PutByPath(\"$[+]\") void append(Node root, Object value); }");
        sources.put("fixture/Other.java",
                "package fixture; import org.sjf4j.annotation.path.*; import org.sjf4j.external.ExternalNode; "
                + "@CompiledNavigator public interface Other { ExternalNode<Node> ADAPTER = new Adapter(\"b:\"); "
                + "@GetByPath(\"$.name\") Object get(Node root); }");

        sources.put("fixture/Mapped.java",
                "package fixture; public final class Mapped { public String name; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.annotation.mapping.CompiledMapper; import java.util.List; "
                + "@CompiledMapper public interface Mapper extends Extensions { "
                + "Mapped map(Node source); List<String> list(Node source); }");
        sources.put("fixture/Finds.java",
                "package fixture; import java.util.List; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface Finds extends Extensions { "
                + "@FindByPath(\"$.name\") List<Object> name(Node root); "
                + "@FindByPath(\"$[-1]\") List<Object> last(Node root); "
                + "@FindByPath(\"$.*\") List<Object> wildcard(Node root); "
                + "@FindByPath(\"$[0:2]\") List<Object> slice(Node root); "
                + "@FindByPath(\"$[?(@ == 'one')]\") List<Object> filter(Node root); "
                + "@FindByPath(\"$[?(@.name == 'second')]\") List<Node> matching(List<Node> root); "
                + "@FindByPath(\"$[?(@.name)]\") List<Node> present(List<Node> root); "
                + "@FindByPath(\"$[?(@[-1] == 'three')]\") List<Node> indexed(List<Node> root); }");

        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Paths_Impl.java");
        String findSource = result.generatedSource("fixture/Finds_Impl.java");
        String mapperSource = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(mapperSource.contains("Extensions.ADAPTER.getInObject("), mapperSource);
        assertTrue(mapperSource.contains("Extensions.ADAPTER.sizeInArray("), mapperSource);
        assertTrue(mapperSource.contains("Extensions.ADAPTER.getInArray("), mapperSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.getAccessInObject("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.getAccessInArray("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.forEachObject("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.forEachArray("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.sizeInArray("), findSource);
        assertTrue(generated.contains("Extensions.ADAPTER.getInObject("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.putInObject("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.getInArray("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.setInArray("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.addInArray("), generated);
        assertFalse(generated.contains("NodeWalker."), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> node = loader.loadClass("fixture.Node");
            Class<?> paths = loader.loadClass("fixture.Paths_Impl");
            Object nav = paths.getConstructor().newInstance();
            Object other = loader.loadClass("fixture.Other_Impl").getConstructor().newInstance();
            Object object = node.getConstructor(boolean.class).newInstance(false);
            Object array = node.getConstructor(boolean.class).newInstance(true);
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(node));
            assertEquals(null, paths.getMethod("put", node, Object.class).invoke(nav, object, "first"));
            assertEquals("first", paths.getMethod("get", node).invoke(nav, object));
            assertEquals("first", paths.getMethod("put", node, Object.class).invoke(nav, object, "second"));
            assertEquals("second", paths.getMethod("get", node).invoke(nav, object));
            assertEquals(null, other.getClass().getMethod("get", node).invoke(other, object));
            assertEquals(null, paths.getMethod("last", node).invoke(nav, array));
            assertEquals(null, paths.getMethod("set", node, int.class, Object.class).invoke(nav, array, 0, "one"));
            paths.getMethod("append", node, Object.class).invoke(nav, array, "two");
            assertEquals("two", paths.getMethod("last", node).invoke(nav, array));
            assertEquals("two", paths.getMethod("set", node, int.class, Object.class).invoke(nav, array, -1, "three"));
            assertEquals("three", paths.getMethod("last", node).invoke(nav, array));

            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            Object mapperInstance = mapper.getConstructor().newInstance();
            Object mapped = mapper.getMethod("map", node).invoke(mapperInstance, object);
            assertEquals("second", mapped.getClass().getField("name").get(mapped));
            assertEquals(java.util.List.of("one", "three"), mapper.getMethod("list", node).invoke(mapperInstance, array));

            Class<?> finds = loader.loadClass("fixture.Finds_Impl");
            Object find = finds.getConstructor().newInstance();
            Object missing = node.getConstructor(boolean.class).newInstance(false);
            Object presentNull = node.getConstructor(boolean.class).newInstance(false);
            paths.getMethod("put", node, Object.class).invoke(nav, presentNull, (Object) null);
            assertEquals(java.util.List.of("second"), finds.getMethod("name", node).invoke(find, object));
            assertEquals(java.util.List.of(), finds.getMethod("name", node).invoke(find, missing));
            assertEquals(java.util.Collections.singletonList(null), finds.getMethod("name", node).invoke(find, presentNull));
            assertEquals(java.util.List.of("second"), finds.getMethod("wildcard", node).invoke(find, object));
            assertEquals(java.util.List.of("three"), finds.getMethod("last", node).invoke(find, array));
            assertEquals(java.util.List.of("one", "three"), finds.getMethod("slice", node).invoke(find, array));
            assertEquals(java.util.List.of("one", "three"), finds.getMethod("wildcard", node).invoke(find, array));
            assertEquals(java.util.List.of("one"), finds.getMethod("filter", node).invoke(find, array));
            java.util.List<?> nodes = java.util.List.of(object, missing, presentNull, array);
            assertEquals(java.util.List.of(object), finds.getMethod("matching", java.util.List.class).invoke(find, nodes));
            assertEquals(java.util.List.of(object, presentNull), finds.getMethod("present", java.util.List.class).invoke(find, nodes));
            assertEquals(java.util.List.of(array), finds.getMethod("indexed", java.util.List.class).invoke(find, nodes));
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(node));
        }
    }

    @Test
    void localExternalScalarConversionsUseOnlyTheDeclaredAdapter() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Scalar.java",
                "package fixture; public record Scalar(Object value) {}");
        sources.put("fixture/Scalars.java",
                "package fixture; import org.sjf4j.JsonType; import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Scalars { "
                + "ExternalNode<Scalar> ADAPTER = new ExternalNode<Scalar>() { "
                + "public Class<Scalar> nodeType() { return Scalar.class; } "
                + "public JsonType jsonType(Scalar n) { return JsonType.of(n.value()); } "
                + "public String toString(Scalar n) { return (String)n.value(); } "
                + "public Number toNumber(Scalar n) { return (Number)n.value(); } "
                + "public Boolean toBoolean(Scalar n) { return (Boolean)n.value(); } "
                + "public Object createValueNode(Object value) { return new Scalar(value); } }; "
                + "String text(Scalar source); Integer number(Scalar source); Boolean flag(Scalar source); "
                + "Scalar fromText(String source); Scalar fromNumber(Integer source); Scalar fromFlag(boolean source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Scalars_Impl.java");
        assertTrue(generated.contains("Scalars.ADAPTER.jsonType("), generated);
        assertTrue(generated.contains("Scalars.ADAPTER.createValueNode("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> scalar = loader.loadClass("fixture.Scalar");
            Class<?> mapper = loader.loadClass("fixture.Scalars_Impl");
            Object instance = mapper.getConstructor().newInstance();
            java.lang.reflect.Constructor<?> constructor = scalar.getConstructor(Object.class);
            assertEquals("text", mapper.getMethod("text", scalar).invoke(instance, constructor.newInstance("text")));
            assertEquals(42, mapper.getMethod("number", scalar).invoke(instance, constructor.newInstance(42L)));
            assertEquals(true, mapper.getMethod("flag", scalar).invoke(instance, constructor.newInstance(true)));
            assertEquals(null, mapper.getMethod("text", scalar).invoke(instance, constructor.newInstance((Object) null)));
            assertEquals(null, mapper.getMethod("text", scalar).invoke(instance, (Object) null));
            assertEquals(constructor.newInstance("hello"), mapper.getMethod("fromText", String.class).invoke(instance, "hello"));
            assertEquals(constructor.newInstance(42), mapper.getMethod("fromNumber", Integer.class).invoke(instance, 42));
            assertEquals(constructor.newInstance(true), mapper.getMethod("fromFlag", boolean.class).invoke(instance, true));
            assertEquals(null, mapper.getMethod("fromText", String.class).invoke(instance, (Object) null));
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(scalar));
        }
    }
}
