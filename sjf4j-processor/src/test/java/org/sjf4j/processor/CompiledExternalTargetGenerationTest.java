package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompiledExternalTargetGenerationTest {

    private Map<String, String> fixtures() {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; public final class Tree { public final Object raw; "
                + "public Tree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Extensions.java",
                "package fixture; import java.util.*; import org.sjf4j.JsonType; "
                + "import org.sjf4j.external.ExternalNode; "
                + "public interface Extensions { ExternalNode<Tree,Tree> ADAPTER = new ExternalNode<Tree,Tree>() { "
                + "public Class<Tree> nodeType() { return Tree.class; } "
                + "public Class<Tree> childType() { return Tree.class; } "
                + "public JsonType jsonType(Tree node) { return JsonType.of(node.raw); } "
                + "public Tree createValueNode(Object value) { if (value==null) throw new AssertionError(); return new Tree(value); } "
                + "public Tree createObjectNode(Class<?> type) { return new Tree(new LinkedHashMap<String,Tree>()); } "
                + "public Tree createArrayNode(Class<?> type) { return new Tree(new ArrayList<Tree>()); } "
                + "@SuppressWarnings(\"unchecked\") public Tree putInObject(Tree node,String key,Object value) { "
                + "return ((Map<String,Tree>)node.raw).put(key,(Tree)value); } "
                + "@SuppressWarnings(\"unchecked\") public void addInArray(Tree node,Object value) { "
                + "((List<Tree>)node.raw).add((Tree)value); } }; }");
        return sources;
    }

    @Test
    void nativeContainersUseLocalFactoriesAndTypedChildren() throws Exception {
        Map<String, String> sources = fixtures();
        sources.put("fixture/Dto.java", "package fixture; public final class Dto { "
                + "public String name = \"name\"; public java.util.List<String> items = java.util.Arrays.asList(\"item\", null); }");
        sources.put("fixture/Mapper.java",
                "package fixture; import java.util.*; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper extends Extensions { "
                + "Tree object(Map<String,List<String>> source); Tree array(List<Integer> source); "
                + "Tree dto(Dto source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("Extensions.ADAPTER.createObjectNode("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.createArrayNode("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.createValueNode("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.putInObject("), generated);
        assertTrue(generated.contains("Extensions.ADAPTER.addInArray("), generated);
        assertFalse(generated.contains("convertContainer("), generated);
        assertFalse(generated.contains("NodeMapper.to("), generated);
        try (java.net.URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> tree = loader.loadClass("fixture.Tree");
            Class<?> mapper = loader.loadClass("fixture.Mapper_Impl");
            Class<?> dto = loader.loadClass("fixture.Dto");
            Object instance = mapper.getConstructor().newInstance();
            java.lang.reflect.Field raw = tree.getField("raw");
            assertEquals(null, org.sjf4j.external.ExternalRegistry.resolve(tree));
            Object array = mapper.getMethod("array", List.class).invoke(instance, java.util.Arrays.asList(1, null));
            List<?> items = (List<?>) raw.get(array);
            assertEquals(1, raw.get(items.get(0)));
            assertEquals(null, items.get(1));
            Object object = mapper.getMethod("object", Map.class).invoke(instance, Map.of("items", List.of("x")));
            Map<?,?> entries = (Map<?,?>) raw.get(object);
            assertEquals("x", raw.get(((List<?>) raw.get(entries.get("items"))).get(0)));
            Object projected = mapper.getMethod("dto", dto).invoke(instance, dto.getConstructor().newInstance());
            Map<?,?> fields = (Map<?,?>) raw.get(projected);
            assertEquals("name", raw.get(fields.get("name")));
            assertEquals("item", raw.get(((List<?>) raw.get(fields.get("items"))).get(0)));
            assertEquals(null, mapper.getMethod("array", List.class).invoke(instance, new Object[]{null}));
        }
    }

    @Test
    void unknownSourceKeepsRuntimeFallback() throws Exception {
        Map<String, String> sources = fixtures();
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper extends Extensions { Tree map(Object source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Mapper_Impl.java");
        assertTrue(generated.contains("NodeMapper.to("), generated);
        assertFalse(generated.contains("Extensions.ADAPTER.createValueNode("), generated);
    }

    @Test
    void invalidObjectKeysFailDuringCompilation() throws Exception {
        Map<String, String> sources = fixtures();
        sources.put("fixture/Mapper.java", "package fixture; import java.util.Map; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper extends Extensions { Tree map(Map<Integer,String> source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("ExternalNode object mapping requires String keys"), result.diagnostics());
    }

    @Test
    void unsupportedRootCreationFailsBeforePojoConstruction() throws Exception {
        Map<String, String> sources = fixtures();
        sources.put("fixture/Mapper.java", "package fixture; import java.util.Map; import org.sjf4j.annotation.mapping.*; "
                + "@CompiledMapper public interface Mapper extends Extensions { "
                + "Tree map(Map<String,String> first, Map<String,String> second); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("root ExternalNode creation requires a single source"), result.diagnostics());
    }

    @Test
    void implementationTypeArgumentsAreNotAdapterTypeArguments() throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Mapper.java", "package fixture; import org.sjf4j.annotation.mapping.*; "
                + "import org.sjf4j.external.ExternalNode; "
                + "abstract class Reversed<C,N> implements ExternalNode<N,C> {} "
                + "@CompiledMapper public interface Mapper { Reversed<String,Mapper> ADAPTER = null; "
                + "String map(String source); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertFalse(result.success, result.diagnostics());
        assertTrue(result.diagnostics().contains("using ExternalNode<N,C>"), result.diagnostics());
    }
}
