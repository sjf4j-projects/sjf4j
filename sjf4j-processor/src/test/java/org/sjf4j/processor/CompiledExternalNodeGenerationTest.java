package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
        assertTrue(generated.contains("NodeWalker.tryAccessForGetInObject("), generated);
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
        assertEquals(1, generated.split(java.util.regex.Pattern.quote("trav.bind(current)"), -1).length - 1, generated);
        assertTrue(generated.contains("trav.accessInObject("), generated);
        assertTrue(generated.contains("trav.forEachObject(this)"), generated);
        assertTrue(generated.contains("trav.forEachArray(this)"), generated);
        assertTrue(generated.contains("visit(child, frame.child())"), generated);
        assertTrue(generated.contains("frame = previous"), generated);
        assertFalse(generated.contains("(key, child) ->"), generated);
        assertFalse(generated.contains("(index, child) ->"), generated);
        assertFalse(generated.contains("JsonType.of(current)"), generated);
        assertFalse(generated.contains("if (current != null)"), generated);
        assertTrue(generated.contains("PathSupport.valueRaw("), generated);
        assertTrue(generated.contains("else if ("), generated);
        assertTrue(generated.contains("if (!shape.isObject() && !shape.isArray()) return;"), generated);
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
                + "public final class Adapter implements ExternalNode<Node, Object> { "
                + "private final String prefix; public Adapter(String prefix) { this.prefix = prefix; } "
                + "public Class<Node> nodeType() { return Node.class; } "
                + "public Class<Object> childType() { return Object.class; } "
                + "public JsonType jsonType(Node node) { return node.indexed ? JsonType.ARRAY : JsonType.OBJECT; } "
                + "public Object getInObject(Node node, String key) { return node.object.get(prefix + key); } "
                + "public boolean containsInObject(Node node, String key) { return node.object.containsKey(prefix + key); } "
                + "public Object putInObject(Node node, String key, Object value) { return node.object.put(prefix + key, value); } "
                + "public void forEachObject(Node node, java.util.function.BiConsumer<String,? super Object> consumer) { "
                + "node.object.forEach((k,v) -> { if(k.startsWith(prefix)) consumer.accept(k.substring(prefix.length()),v); }); } "
                + "public void forEachArray(Node node, org.sjf4j.util.IdxConsumer<? super Object> consumer) { "
                + "for(int i=0;i<node.array.size();i++) consumer.accept(i,node.array.get(i)); } "
                + "public int sizeInArray(Node node) { return node.array.size(); } "
                + "public Object getInArray(Node node, int idx) { int i = idx < 0 ? node.array.size() + idx : idx; "
                + "return i < 0 || i >= node.array.size() ? null : node.array.get(i); } "
                + "public Object setInArray(Node node, int idx, Object value) { "
                + "return node.array.set(idx < 0 ? node.array.size() + idx : idx, value); } "
                + "public void addInArray(Node node, Object value) { node.array.add(value); } }");
        sources.put("fixture/Extensions.java",
                "package fixture; import org.sjf4j.external.ExternalNode; "
                + "public interface Extensions { ExternalNode<Node, Object> ADAPTER = new Adapter(\"a:\"); }");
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
                + "@CompiledNavigator public interface Other { ExternalNode<Node, Object> ADAPTER = new Adapter(\"b:\"); "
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
        assertTrue(findSource.contains("Extensions.ADAPTER.getInObject("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.containsInObject("), findSource);
        assertTrue(findSource.contains("Extensions.ADAPTER.getInArray("), findSource);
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
            Object nullArray = node.getConstructor(boolean.class).newInstance(true);
            paths.getMethod("append", node, Object.class).invoke(nav, nullArray, (Object) null);
            assertEquals(java.util.Collections.singletonList(null), finds.getMethod("last", node).invoke(find, nullArray));
            assertEquals(java.util.List.of(), finds.getMethod("last", node).invoke(find, node.getConstructor(boolean.class).newInstance(true)));
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(node));
        }
    }

    @Test
    void localExternalChildTypePreservesStaticMultiStepAccess() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; import java.util.*; "
                + "public final class Tree { public final Map<String,Tree> fields = new HashMap<>(); "
                + "public final List<Tree> elements = new ArrayList<>(); public final boolean array; "
                + "public final boolean scalar; public final String text; "
                + "public Tree(boolean array) { this.array = array; this.scalar = false; this.text = null; } "
                + "public Tree(String text) { this.array = false; this.scalar = true; this.text = text; } }");
        sources.put("fixture/TreePaths.java",
                "package fixture; import java.util.List; import org.sjf4j.JsonType; "
                + "import org.sjf4j.external.ExternalNode; import org.sjf4j.annotation.path.*; "
                + "@CompiledNavigator public interface TreePaths { "
                + "ExternalNode<Tree,Tree> ADAPTER = new ExternalNode<Tree,Tree>() { "
                + "public Class<Tree> nodeType() { return Tree.class; } "
                + "public Class<Tree> childType() { return Tree.class; } "
                + "public JsonType jsonType(Tree node) { return node.scalar ? (node.text == null ? JsonType.NULL : JsonType.STRING) : node.array ? JsonType.ARRAY : JsonType.OBJECT; } "
                + "public String toString(Tree node) { return node.text; } "
                + "public Number toNumber(Tree node) { if (node.scalar && node.text == null) return null; throw new org.sjf4j.exception.NodeException(\"expected number\"); } "
                + "public Boolean toBoolean(Tree node) { if (node.scalar && node.text == null) return null; throw new org.sjf4j.exception.NodeException(\"expected boolean\"); } "
                + "public void forEachObject(Tree node, java.util.function.BiConsumer<String,? super Tree> consumer) { node.fields.forEach(consumer); } "
                + "public void forEachArray(Tree node, org.sjf4j.util.IdxConsumer<? super Tree> consumer) { for (int i=0;i<node.elements.size();i++) consumer.accept(i,node.elements.get(i)); } "
                + "public Tree getInObject(Tree node, String key) { return node.fields.get(key); } "
                + "public boolean containsInObject(Tree node, String key) { return node.fields.containsKey(key); } "
                + "public Tree putInObject(Tree node, String key, Object value) { return node.fields.put(key,(Tree)value); } "
                + "public int sizeInArray(Tree node) { return node.elements.size(); } "
                + "public Tree getInArray(Tree node,int index) { int i = index < 0 ? node.elements.size()+index : index; "
                + "return i < 0 || i >= node.elements.size() ? null : node.elements.get(i); } "
                + "public Tree setInArray(Tree node,int index,Object value) { "
                + "return node.elements.set(index < 0 ? node.elements.size()+index : index,(Tree)value); } "
                + "public void addInArray(Tree node,Object value) { node.elements.add((Tree)value); } "
                + "public Tree createObjectNode(Class<?> type) { return new Tree(false); } "
                + "public Tree createArrayNode(Class<?> type) { return new Tree(true); } }; "
                + "@EnsurePutByPath(\"$.detail.name\") Tree ensureDetail(Tree root, Tree value); "
                + "@EnsurePutByPath(\"$.items[+].name\") Tree ensureAppend(Tree root, Tree value); "
                + "@PutByPath(\"$.items\") Tree items(Tree root, Tree items); "
                + "@PutByPath(\"$.items[+]\") void append(Tree root, Tree value); "
                + "@PutByPath(\"$.items[-1]\") Tree replace(Tree root, Tree value); "
                + "@GetByPath(\"$.items[-1]\") Tree last(Tree root); "
                + "@PutIfParentPresentByPath(\"$.items[-1]\") Tree conditional(Tree root, Tree value); "
                + "@EnsurePutIfAbsentByPath(\"$.name\") Tree absent(Tree root, Tree value); "
                + "@FindByPath(\"$.items[-1]\") List<Tree> find(Tree root); "
                + "@PutByPath(\"$.detail\") Tree detail(Tree root,Tree value); "
                + "@PutByPath(\"$.name\") Tree name(Tree root,Tree value); "
                + "@FindByPath(\"$.items[*].detail.name\") List<Tree> wildcard(Tree root); "
                + "@FindByPath(\"$.items[0:1].detail.name\") List<Tree> slice(Tree root); "
                + "@FindByPath(\"$.items[?(@.detail.name == 'first')].detail.name\") List<Tree> filter(Tree root); "
                + "@FindByPath(\"$.items[?(@.detail.name == null)].detail.name\") List<Tree> nullFilter(Tree root); "
                + "@FindByPath(\"$..name\") List<Tree> descendants(Tree root); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/TreePaths_Impl.java");
        assertTrue(generated.contains("TreePaths.ADAPTER.getInObject("), generated);
        assertTrue(generated.contains("TreePaths.ADAPTER.getInArray("), generated);
        assertTrue(generated.contains("TreePaths.ADAPTER.addInArray("), generated);
        assertTrue(generated.contains("TreePaths.ADAPTER.setInArray("), generated);
        assertTrue(generated.contains("TreePaths.ADAPTER.sizeInArray("), generated);
        assertFalse(generated.contains("ADAPTER.accessForGetIn"), generated);
        assertFalse(generated.contains("NodeWalker.getIn"), generated);
        assertFalse(generated.contains("NodeWalker.accessForGetIn"), generated);
        assertFalse(generated.contains("NodeWalker.forEach"), generated);
        assertTrue(generated.contains("TreePaths.ADAPTER.toString("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Class<?> paths = loader.loadClass("fixture.TreePaths_Impl");
            Object nav = paths.getConstructor().newInstance();
            java.lang.reflect.Constructor<?> constructor = tree.getConstructor(boolean.class);
            Object root = constructor.newInstance(false);
            Object array = constructor.newInstance(true);
            Object leaf = constructor.newInstance(false);
            Object replacement = constructor.newInstance(false);
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(tree));
            assertEquals(null, paths.getMethod("items", tree, tree).invoke(nav, root, array));
            paths.getMethod("append", tree, tree).invoke(nav, root, leaf);
            assertEquals(leaf, paths.getMethod("last", tree).invoke(nav, root));
            assertEquals(java.util.List.of(leaf), paths.getMethod("find", tree).invoke(nav, root));
            assertEquals(leaf, paths.getMethod("replace", tree, tree).invoke(nav, root, replacement));
            assertEquals(replacement, paths.getMethod("last", tree).invoke(nav, root));
            paths.getMethod("replace", tree, tree).invoke(nav, root, (Object) null);
            assertEquals(java.util.Collections.singletonList(null), paths.getMethod("find", tree).invoke(nav, root));
            assertEquals(java.util.List.of(), paths.getMethod("find", tree).invoke(nav, constructor.newInstance(false)));

            Object first = tree.getConstructor(String.class).newInstance("first");
            Object nil = tree.getConstructor(String.class).newInstance((Object) null);
            assertEquals(null, paths.getMethod("last", tree).invoke(nav, first));
            Object wrongRoot = constructor.newInstance(false);
            paths.getMethod("items", tree, tree).invoke(nav, wrongRoot, first);
            assertEquals(null, paths.getMethod("last", tree).invoke(nav, wrongRoot));
            paths.getMethod("items", tree, tree).invoke(nav, wrongRoot, nil);
            assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> paths.getMethod("conditional", tree, tree).invoke(nav, wrongRoot, first));
            paths.getMethod("name", tree, tree).invoke(nav, wrongRoot, nil);
            assertEquals(nil, paths.getMethod("absent", tree, tree).invoke(nav, wrongRoot, first));
            assertEquals(nil, paths.getMethod("absent", tree, tree).invoke(nav, wrongRoot, nil));
            paths.getMethod("detail", tree, tree).invoke(nav, wrongRoot, nil);
            assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> paths.getMethod("ensureDetail", tree, tree).invoke(nav, wrongRoot, first));
            paths.getMethod("detail", tree, tree).invoke(nav, wrongRoot, (Object) null);
            paths.getMethod("ensureDetail", tree, tree).invoke(nav, wrongRoot, first);
            paths.getMethod("items", tree, tree).invoke(nav, wrongRoot, (Object) null);
            Object detail = ((Map<?,?>) tree.getField("fields").get(wrongRoot)).get("detail");
            assertEquals(first, ((Map<?,?>) tree.getField("fields").get(detail)).get("name"));
            paths.getMethod("ensureAppend", tree, tree).invoke(nav, wrongRoot, first);
            Object items = ((Map<?,?>) tree.getField("fields").get(wrongRoot)).get("items");
            Object appended = ((java.util.List<?>) tree.getField("elements").get(items)).get(0);
            assertEquals(first, ((Map<?,?>) tree.getField("fields").get(appended)).get("name"));
            Object firstDetail = constructor.newInstance(false);
            Object nilDetail = constructor.newInstance(false);
            Object missing = constructor.newInstance(false);
            paths.getMethod("name", tree, tree).invoke(nav, firstDetail, first);
            paths.getMethod("name", tree, tree).invoke(nav, nilDetail, nil);
            paths.getMethod("detail", tree, tree).invoke(nav, leaf, firstDetail);
            paths.getMethod("detail", tree, tree).invoke(nav, replacement, nilDetail);
            paths.getMethod("replace", tree, tree).invoke(nav, root, leaf);
            paths.getMethod("append", tree, tree).invoke(nav, root, replacement);
            paths.getMethod("append", tree, tree).invoke(nav, root, missing);
            assertEquals(java.util.List.of(first, nil), paths.getMethod("wildcard", tree).invoke(nav, root));
            assertEquals(java.util.List.of(first), paths.getMethod("slice", tree).invoke(nav, root));
            assertEquals(java.util.List.of(first), paths.getMethod("filter", tree).invoke(nav, root));
            assertEquals(java.util.List.of(nil), paths.getMethod("nullFilter", tree).invoke(nav, root));
            assertEquals(java.util.List.of(first, nil), paths.getMethod("descendants", tree).invoke(nav, root));
        }
    }

    @Test
    void localExternalConcreteChildUsesOrdinaryTypedMapping() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Document.java",
                "package fixture; public final class Document { public String text = \"hello\"; }");
        sources.put("fixture/Target.java",
                "package fixture; public final class Target { public String text; }");
        sources.put("fixture/Mapper.java",
                "package fixture; import org.sjf4j.JsonType; import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.annotation.mapping.CompiledMapper; "
                + "@CompiledMapper public interface Mapper { "
                + "ExternalNode<Document,String> ADAPTER = new ExternalNode<Document,String>() { "
                + "public Class<Document> nodeType() { return Document.class; } "
                + "public Class<String> childType() { return String.class; } "
                + "public JsonType jsonType(Document node) { return JsonType.OBJECT; } "
                + "public String getInObject(Document node,String key) { return key.equals(\"text\") ? node.text : null; } "
                + "public boolean containsInObject(Document node,String key) { return key.equals(\"text\"); } }; "
                + "Target map(Document source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("Mapper.ADAPTER.getInObject("), generated);
        assertFalse(generated.contains("NodeMapper.toString("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> document = loader.loadClass("fixture.Document");
            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            Object value = mapper.getMethod("map", document).invoke(mapper.getConstructor().newInstance(),
                    document.getConstructor().newInstance());
            assertEquals("hello", value.getClass().getField("text").get(value));
        }
    }

    @Test
    void localExternalScalarMappingUsesStrictExtractionAndNonNullFactories() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Scalar.java",
                "package fixture; public final class Scalar { public final Object raw; "
                + "public Scalar(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Extensions.java",
                "package fixture; import org.sjf4j.JsonType; import org.sjf4j.external.ExternalNode; "
                + "import org.sjf4j.exception.NodeException; "
                + "public interface Extensions { ExternalNode<Scalar,Object> ADAPTER = new ExternalNode<Scalar,Object>() { "
                + "public Class<Scalar> nodeType() { return Scalar.class; } "
                + "public Class<Object> childType() { return Object.class; } "
                + "public JsonType jsonType(Scalar node) { return JsonType.of(node.raw); } "
                + "public String toString(Scalar node) { if (node.raw == null || node.raw instanceof String) return (String) node.raw; throw new NodeException(\"expected string\"); } "
                + "public Number toNumber(Scalar node) { if (node.raw == null || node.raw instanceof Number) return (Number) node.raw; throw new NodeException(\"expected number\"); } "
                + "public Boolean toBoolean(Scalar node) { if (node.raw == null || node.raw instanceof Boolean) return (Boolean) node.raw; throw new NodeException(\"expected boolean\"); } "
                + "public Scalar createValueNode(Object value) { if (value == null) throw new AssertionError(\"null factory input\"); return new Scalar(value); } }; }");
        sources.put("fixture/Choice.java", "package fixture; public enum Choice { ONE, TWO }");
        sources.put("fixture/Strict.java",
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Strict extends Extensions { "
                + "String text(Scalar source); int integer(Scalar source); Boolean bool(Scalar source); "
                + "Character character(Scalar source); Choice choice(Scalar source); "
                + "Scalar fromString(String source); Scalar fromInt(int source); "
                + "Scalar fromCharacter(Character source); Scalar fromChoice(Choice source); "
                + "java.util.Optional<String> optionalText(java.util.Optional<Scalar> source); "
                + "java.util.Optional<Scalar> optionalFromString(java.util.Optional<String> source); }");
        sources.put("fixture/Lenient.java",
                "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Lenient extends Extensions { "
                + "@MappingOptions(dynamics=DynamicPolicy.LENIENT) Integer integer(Scalar source); "
                + "@MappingOptions(dynamics=DynamicPolicy.LENIENT) String text(Scalar source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String strictSource = result.generatedSource("fixture/Strict_Impl.java");
        assertTrue(strictSource.contains("Extensions.ADAPTER.toString("), strictSource);
        assertTrue(strictSource.contains("Extensions.ADAPTER.toNumber("), strictSource);
        assertTrue(strictSource.contains("Extensions.ADAPTER.toBoolean("), strictSource);
        assertTrue(strictSource.contains("Extensions.ADAPTER.createValueNode("), strictSource);
        assertFalse(strictSource.contains("ADAPTER.jsonType("), strictSource);
        String lenientSource = result.generatedSource("fixture/Lenient_Impl.java");
        assertTrue(lenientSource.contains("Extensions.ADAPTER.jsonType("), lenientSource);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> scalar = loader.loadClass("fixture.Scalar");
            Class<?> choice = loader.loadClass("fixture.Choice");
            Class<?> strict = loader.loadClass("fixture.Strict_Impl");
            Class<?> lenient = loader.loadClass("fixture.Lenient_Impl");
            Object mapper = strict.getConstructor().newInstance();
            Object coercer = lenient.getConstructor().newInstance();
            java.lang.reflect.Constructor<?> constructor = scalar.getConstructor(Object.class);
            Object text = constructor.newInstance("ONE");
            Object letter = constructor.newInstance("A");
            Object number = constructor.newInstance(42);
            Object bool = constructor.newInstance(true);
            Object nil = constructor.newInstance((Object) null);
            Object one = choice.getEnumConstants()[0];
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(scalar));
            assertEquals("ONE", strict.getMethod("text", scalar).invoke(mapper, text));
            assertEquals(42, strict.getMethod("integer", scalar).invoke(mapper, number));
            assertEquals(true, strict.getMethod("bool", scalar).invoke(mapper, bool));
            assertEquals('A', strict.getMethod("character", scalar).invoke(mapper, letter));
            assertEquals(one, strict.getMethod("choice", scalar).invoke(mapper, text));
            assertEquals(null, strict.getMethod("text", scalar).invoke(mapper, nil));
            assertEquals(java.util.Optional.of("ONE"), strict.getMethod("optionalText", java.util.Optional.class)
                    .invoke(mapper, java.util.Optional.of(text)));
            assertEquals(java.util.Optional.empty(), strict.getMethod("optionalText", java.util.Optional.class)
                    .invoke(mapper, java.util.Optional.of(nil)));
            assertEquals(java.util.Optional.empty(), strict.getMethod("optionalText", java.util.Optional.class)
                    .invoke(mapper, java.util.Optional.empty()));
            java.util.Optional<?> wrapped = (java.util.Optional<?>) strict.getMethod("optionalFromString", java.util.Optional.class)
                    .invoke(mapper, java.util.Optional.of("local"));
            assertEquals("local", scalar.getField("raw").get(wrapped.orElseThrow()));
            assertEquals(java.util.Optional.empty(), strict.getMethod("optionalFromString", java.util.Optional.class)
                    .invoke(mapper, java.util.Optional.empty()));
            assertEquals(0, strict.getMethod("integer", scalar).invoke(mapper, nil));
            assertEquals(0, strict.getMethod("integer", scalar).invoke(mapper, (Object) null));
            assertEquals(null, strict.getMethod("bool", scalar).invoke(mapper, nil));
            assertEquals(null, strict.getMethod("fromString", String.class).invoke(mapper, (Object) null));
            java.lang.reflect.Field raw = scalar.getField("raw");
            assertEquals("x", raw.get(strict.getMethod("fromString", String.class).invoke(mapper, "x")));
            assertEquals(42, raw.get(strict.getMethod("fromInt", int.class).invoke(mapper, 42)));
            assertEquals("A", raw.get(strict.getMethod("fromCharacter", Character.class).invoke(mapper, 'A')));
            assertEquals("ONE", raw.get(strict.getMethod("fromChoice", choice).invoke(mapper, one)));
            java.lang.reflect.InvocationTargetException mismatch = org.junit.jupiter.api.Assertions.assertThrows(
                    java.lang.reflect.InvocationTargetException.class,
                    () -> strict.getMethod("text", scalar).invoke(mapper, number));
            assertTrue(mismatch.getCause() instanceof org.sjf4j.exception.NodeException);
            assertEquals(42, lenient.getMethod("integer", scalar).invoke(coercer, constructor.newInstance("42")));
            assertEquals("42", lenient.getMethod("text", scalar).invoke(coercer, number));
            assertEquals(null, lenient.getMethod("integer", scalar).invoke(coercer, nil));
        }
    }

    @Test
    void localExternalArrayUsesTypedScalarElements() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; import java.util.List; public final class Tree { public final Object raw; "
                + "public Tree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Mapper.java",
                "package fixture; import java.util.List; import org.sjf4j.JsonType; "
                + "import org.sjf4j.external.ExternalNode; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper { "
                + "ExternalNode<Tree,Tree> ADAPTER = new ExternalNode<Tree,Tree>() { "
                + "public Class<Tree> nodeType() { return Tree.class; } "
                + "public Class<Tree> childType() { return Tree.class; } "
                + "public JsonType jsonType(Tree node) { return JsonType.of(node.raw); } "
                + "public int sizeInArray(Tree node) { return ((List<?>) node.raw).size(); } "
                + "public Tree getInArray(Tree node,int idx) { return (Tree) ((List<?>) node.raw).get(idx); } "
                + "public String toString(Tree node) { return (String) node.raw; } }; "
                + "List<String> map(Tree source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("Mapper.ADAPTER.getInArray("), generated);
        assertTrue(generated.contains("Mapper.ADAPTER.toString("), generated);
        assertFalse(generated.contains("NodeMapper.toString("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            java.lang.reflect.Constructor<?> constructor = tree.getConstructor(Object.class);
            Object first = constructor.newInstance("first");
            Object nil = constructor.newInstance((Object) null);
            Object root = constructor.newInstance(java.util.Arrays.asList(first, nil, null));
            assertEquals(java.util.Arrays.asList("first", null, null), mapper.getMethod("map", tree)
                    .invoke(mapper.getConstructor().newInstance(), root));
        }
    }


    @Test
    void localExternalContainersUseTypedReadOnlyEnumerationAndNormalizeNull() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; public final class Tree { public final Object raw; public int shapeReads; "
                + "public Tree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Extensions.java",
                "package fixture; import java.util.*; import org.sjf4j.JsonType; "
                + "import org.sjf4j.external.ExternalNode; import org.sjf4j.exception.NodeException; "
                + "public interface Extensions { ExternalNode<Tree,Tree> ADAPTER = new ExternalNode<Tree,Tree>() { "
                + "public Class<Tree> nodeType() { return Tree.class; } "
                + "public Class<Tree> childType() { return Tree.class; } "
                + "public JsonType jsonType(Tree node) { node.shapeReads++; return JsonType.of(node.raw); } "
                + "public Tree getInObject(Tree node,String key) { return (Tree) ((Map<?,?>) node.raw).get(key); } "
                + "public boolean containsInObject(Tree node,String key) { return ((Map<?,?>) node.raw).containsKey(key); } "
                + "public void forEachObject(Tree node,java.util.function.BiConsumer<String,? super Tree> consumer) { "
                + "((Map<?,?>) node.raw).forEach((key,value) -> consumer.accept((String) key,(Tree) value)); } "
                + "public int sizeInArray(Tree node) { return ((List<?>) node.raw).size(); } "
                + "public Tree getInArray(Tree node,int idx) { List<?> values=(List<?>)node.raw; "
                + "int i=idx<0?values.size()+idx:idx; return i<0||i>=values.size()?null:(Tree)values.get(i); } "
                + "public String toString(Tree node) { if (node.raw==null || node.raw instanceof String) return (String)node.raw; "
                + "throw new NodeException(\"expected string\"); } }; }");
        sources.put("fixture/Dto.java",
                "package fixture; public final class Dto { public String name; public Detail detail; "
                + "public static final class Detail { public String text; } }");
        sources.put("fixture/Jojo.java",
                "package fixture; public final class Jojo extends org.sjf4j.JsonObject { public String name; }");
        sources.put("fixture/GenericMapper.java",
                "package fixture; public interface GenericMapper<T> { Jojo jojo(T source); }");
        sources.put("fixture/Mapper.java",
                "package fixture; import java.util.*; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper extends Extensions, GenericMapper<Tree> { "
                + "Map<String,String> map(Tree source); List<String> list(Tree source); "
                + "Dto dto(Tree source); void update(List<String> target, Tree source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("Extensions.ADAPTER.forEachObject("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.toString("), generated);
        assertFalse(generated.contains("entrySetInObject("), generated);
        assertFalse(generated.contains("NodeMapper.toString("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            java.lang.reflect.Constructor<?> constructor = tree.getConstructor(Object.class);
            Object instance = mapper.getConstructor().newInstance();
            Object name = constructor.newInstance("name");
            Object nil = constructor.newInstance((Object) null);
            Map<String,Object> entries = new LinkedHashMap<>();
            entries.put("name", name);
            entries.put("nil", nil);
            entries.put("javaNull", null);
            Object object = constructor.newInstance(entries);
            Map<String,String> expected = new LinkedHashMap<>();
            expected.put("name", "name");
            expected.put("nil", null);
            expected.put("javaNull", null);
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(tree));
            assertEquals(expected, mapper.getMethod("map", tree).invoke(instance, object));
            assertEquals(null, mapper.getMethod("map", tree).invoke(instance, nil));
            Object array = constructor.newInstance(java.util.Arrays.asList(name, nil, null));
            assertEquals(java.util.Arrays.asList("name", null, null),
                    mapper.getMethod("list", tree).invoke(instance, array));
            assertEquals(null, mapper.getMethod("list", tree).invoke(instance, nil));
            java.util.List<String> existing = new java.util.ArrayList<>();
            existing.add("unchanged");
            mapper.getMethod("update", java.util.List.class, tree).invoke(instance, existing, nil);
            assertEquals(java.util.List.of("unchanged"), existing);

            entries.put("detail", nil);
            Object dto = mapper.getMethod("dto", tree).invoke(instance, object);
            assertEquals("name", dto.getClass().getField("name").get(dto));
            assertEquals(null, dto.getClass().getField("detail").get(dto));
            entries.put("detail", constructor.newInstance(java.util.Collections.singletonMap("text", name)));
            dto = mapper.getMethod("dto", tree).invoke(instance, object);
            Object detail = dto.getClass().getField("detail").get(dto);
            assertEquals("name", detail.getClass().getField("text").get(detail));
            assertEquals(null, mapper.getMethod("dto", tree).invoke(instance, nil));

            java.lang.reflect.Field shapeReads = tree.getField("shapeReads");
            shapeReads.setInt(object, 0);
            org.sjf4j.JsonObject jojo = (org.sjf4j.JsonObject) mapper.getMethod("jojo", tree).invoke(instance, object);
            assertEquals("name", jojo.getString("name"));
            assertTrue(jojo.getNode("detail") == entries.get("detail"));
            assertEquals(1, shapeReads.getInt(object));
            assertEquals(null, mapper.getMethod("jojo", tree).invoke(instance, nil));

            for (String method : new String[]{"map", "list", "dto", "jojo"}) {
                java.lang.reflect.InvocationTargetException mismatch = org.junit.jupiter.api.Assertions.assertThrows(
                        java.lang.reflect.InvocationTargetException.class,
                        () -> mapper.getMethod(method, tree).invoke(instance, name));
                assertTrue(mismatch.getCause() instanceof org.sjf4j.exception.NodeException);
            }
        }
    }

}
