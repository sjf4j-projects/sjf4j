package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.StringReader;

import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledBinderExternalReadTest {

    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON3,NATIVE_FIRST", "FASTJSON2,NATIVE_FIRST",
            "JACKSON2,PORTABLE", "JACKSON3,PORTABLE", "FASTJSON2,PORTABLE",
            "GSON,NATIVE_FIRST", "JSONP,NATIVE_FIRST", "SIMPLE,NATIVE_FIRST", "SNAKE,NATIVE_FIRST"})
    void streamsLocalExternalNodesAcrossBackends(String backend, String implementation) throws Exception {
        boolean yaml = "SNAKE".equals(backend);
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Tree.java",
                "package fixture; public final class Tree { public final Object raw; "
                        + "public Tree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Bean.java",
                "package fixture; public final class Bean { public int count; }");
        sources.put("fixture/TypedTree.java",
                "package fixture; public final class TypedTree { public final Object raw; "
                        + "public TypedTree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/RawTree.java",
                "package fixture; public final class RawTree { public final Object raw; "
                        + "public RawTree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/TextTree.java",
                "package fixture; public final class TextTree { public final Object raw; "
                        + "public TextTree(Object raw) { this.raw = raw; } }");
        sources.put("fixture/Holder.java",
                "package fixture; public final class Holder { public Tree tree; public int after; }");
        sources.put("fixture/Extensions.java",
                "package fixture; import java.util.*; import org.sjf4j.JsonType; "
                        + "import org.sjf4j.external.ExternalNode; "
                        + "public interface Extensions { "
                        + "ExternalNode<Tree,Tree> TREE = new ExternalNode<Tree,Tree>() { "
                        + "public Class<Tree> nodeType() { return Tree.class; } "
                        + "public Class<Tree> childType() { return Tree.class; } "
                        + "public JsonType jsonType(Tree node) { return JsonType.of(node.raw); } "
                        + "public Tree createValueNode(Object value) { if (value == null) throw new AssertionError(); return new Tree(value); } "
                        + "public Tree createObjectNode(Class<?> type) { return new Tree(new LinkedHashMap<String,Tree>()); } "
                        + "public Tree createArrayNode(Class<?> type) { return new Tree(new ArrayList<Tree>()); } "
                        + "public Tree putInObject(Tree node,String key,Object value) { return ((Map<String,Tree>)node.raw).put(key,(Tree)value); } "
                        + "public void addInArray(Tree node,Object value) { ((List<Tree>)node.raw).add((Tree)value); } }; "
                        + "ExternalNode<TypedTree,Bean> TYPED = new ExternalNode<TypedTree,Bean>() { "
                        + "public Class<TypedTree> nodeType() { return TypedTree.class; } "
                        + "public Class<Bean> childType() { return Bean.class; } "
                        + "public JsonType jsonType(TypedTree node) { return JsonType.of(node.raw); } "
                        + "public TypedTree createObjectNode(Class<?> type) { return new TypedTree(new LinkedHashMap<String,Bean>()); } "
                        + "public TypedTree createArrayNode(Class<?> type) { return new TypedTree(new ArrayList<Bean>()); } "
                        + "public Bean putInObject(TypedTree node,String key,Object value) { return ((Map<String,Bean>)node.raw).put(key,(Bean)value); } "
                        + "public void addInArray(TypedTree node,Object value) { ((List<Bean>)node.raw).add((Bean)value); } }; "
                        + "ExternalNode<RawTree,Object> RAW = new ExternalNode<RawTree,Object>() { "
                        + "public Class<RawTree> nodeType() { return RawTree.class; } "
                        + "public Class<Object> childType() { return Object.class; } "
                        + "public JsonType jsonType(RawTree node) { return JsonType.of(node.raw); } "
                        + "public RawTree createObjectNode(Class<?> type) { return new RawTree(new LinkedHashMap<String,Object>()); } "
                        + "public RawTree createArrayNode(Class<?> type) { return new RawTree(new ArrayList<Object>()); } "
                        + "public Object putInObject(RawTree node,String key,Object value) { return ((Map<String,Object>)node.raw).put(key,value); } "
                        + "public void addInArray(RawTree node,Object value) { ((List<Object>)node.raw).add(value); } }; "
                        + "ExternalNode<TextTree,String> TEXT = new ExternalNode<TextTree,String>() { "
                        + "public Class<TextTree> nodeType() { return TextTree.class; } "
                        + "public Class<String> childType() { return String.class; } "
                        + "public JsonType jsonType(TextTree node) { return JsonType.of(node.raw); } "
                        + "public TextTree createArrayNode(Class<?> type) { return new TextTree(new ArrayList<String>()); } "
                        + "public void addInArray(TextTree node,Object value) { ((List<String>)node.raw).add((String)value); } }; "
                        + "}");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                        + "@CompiledBinder(exactNumbers=true,backend=Backend." + backend
                        + ",implementation=Implementation." + implementation
                        + (yaml ? ",format=Format.YAML" : "") + ") "
                        + "public interface Binder extends Extensions { "
                        + "@Read Tree read(String input); "
                        + "@Read Tree bytes(byte[] input); "
                        + "@Read Tree reader(java.io.Reader input); "
                        + "@Read Tree stream(java.io.InputStream input); "
                        + "@Read java.util.Optional<Tree> optional(String input); "
                        + "@Read Holder holder(String input); "
                        + "@Read java.util.List<Tree> list(String input); "
                        + "@Read TypedTree typed(String input); "
                        + "@Read RawTree raw(String input); "
                        + "@Read TextTree text(String input); }");

        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, backend + ": " + result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        assertTrue(generated.contains("return Extensions.TREE.createValueNode("), backend);
        assertTrue(generated.contains("value = Extensions.TREE.createObjectNode("), backend);
        assertTrue(generated.contains("Extensions.TREE.createObjectNode("), backend);
        assertTrue(generated.contains("Extensions.TREE.createArrayNode("), backend);
        assertTrue(generated.contains("Extensions.TREE.putInObject("), backend);
        assertTrue(generated.contains("Extensions.TREE.addInArray("), backend);
        boolean nativeMode = "NATIVE_FIRST".equals(implementation)
                && List.of("JACKSON2", "JACKSON3", "FASTJSON2").contains(backend);
        assertEquals(nativeMode, generated.contains("readTreeNative("), backend + ": " + generated);
        assertEquals(nativeMode, generated.contains("readHolderNative"), backend);
        if (!nativeMode) assertTrue(generated.contains("readNumberExact()"), backend);
        assertTrue(generated.contains("readRaw("), backend);
        assertFalse(generated.contains("StreamingIO.readNode("), backend);
        assertFalse(generated.contains("convertContainer("), backend);
        assertFalse(generated.contains("NodeMapper."), backend);
        String stringRead = "parser.readString()";
        if (!nativeMode) {
            assertTrue(generated.contains("Extensions.TEXT.addInArray(value, " + stringRead + ")"),
                    backend + ": " + generated);
        }
        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = loader.loadClass("fixture.Binder_Impl");
            Object binder = impl.getConstructor().newInstance();
            Method read = impl.getMethod("read", String.class);
            String input = "{\"items\":[\"ok\",null,{\"flag\":true},1.25],\"empty\":null}";
            assertNull(org.sjf4j.external.ExternalRegistry.resolve(loader.loadClass("fixture.Tree")), backend);
            for (Object value : new Object[]{read.invoke(binder,input),
                    impl.getMethod("bytes",byte[].class).invoke(binder,input.getBytes(StandardCharsets.UTF_8)),
                    impl.getMethod("reader",java.io.Reader.class).invoke(binder,new StringReader(input)),
                    impl.getMethod("stream",java.io.InputStream.class).invoke(binder,
                            new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)))}) {
                Map<?,?> object = (Map<?,?>)raw(value);
                assertTrue(object.containsKey("empty"), backend);
                assertNull(object.get("empty"), backend);
                List<?> items = (List<?>)raw(object.get("items"));
                assertEquals("ok",raw(items.get(0)), backend);
                assertNull(items.get(1), backend);
                assertEquals(true,raw(((Map<?,?>)raw(items.get(2))).get("flag")), backend);
                assertEquals(new java.math.BigDecimal("1.25"),raw(items.get(3)), backend);
            }
            assertNull(read.invoke(binder,"null"), backend);
            assertEquals(true,raw(read.invoke(binder,"true")), backend);
            assertEquals(new java.math.BigDecimal("1234567890.123456789"),
                    raw(read.invoke(binder,"1234567890.123456789")), backend);
            if (nativeMode) {
                for (String invalid : List.of("[1,", "{\"x\":", "null true")) {
                    assertThrows(java.lang.reflect.InvocationTargetException.class,
                            () -> read.invoke(binder, invalid), backend + ": " + invalid);
                }
            }
            Method optional = impl.getMethod("optional", String.class);
            assertEquals(java.util.Optional.empty(), optional.invoke(binder, "null"), backend);
            Object wrapped = ((java.util.Optional<?>) optional.invoke(binder, "\"ok\"")).orElseThrow();
            assertEquals("ok", raw(wrapped), backend);
            Object holder = impl.getMethod("holder",String.class)
                    .invoke(binder,"{\"tree\":{\"x\":[1,null]},\"after\":9}");
            assertEquals(9,holder.getClass().getField("after").get(holder), backend);
            List<?> list = (List<?>)impl.getMethod("list",String.class)
                    .invoke(binder,"[{},null,[],\"ok\"]");
            assertEquals(4,list.size(), backend);
            assertNull(list.get(1), backend);
            assertEquals("ok",raw(list.get(3)), backend);
            Method typed = impl.getMethod("typed",String.class);
            List<?> beans = (List<?>)raw(typed.invoke(binder,"[{\"count\":1},null,{\"count\":2}]"));
            assertEquals(1,beans.get(0).getClass().getField("count").get(beans.get(0)), backend);
            assertNull(beans.get(1), backend);
            assertEquals(2,beans.get(2).getClass().getField("count").get(beans.get(2)), backend);
            Map<?,?> beanMap = (Map<?,?>)raw(typed.invoke(binder,"{\"bean\":{\"count\":3}}"));
            assertEquals(3,beanMap.get("bean").getClass().getField("count").get(beanMap.get("bean")), backend);
            Map<?,?> rawMap = (Map<?,?>)raw(impl.getMethod("raw",String.class)
                    .invoke(binder,"{\"list\":[true,\"x\"]}"));
            assertEquals(List.of(true,"x"),rawMap.get("list"), backend);
            Object text = impl.getMethod("text", String.class)
                    .invoke(binder, "[\"first\",null,\"last\"]");
            assertEquals(java.util.Arrays.asList("first", null, "last"), raw(text), backend);
        }
    }

    private static Object raw(Object node) throws ReflectiveOperationException {
        return node.getClass().getField("raw").get(node);
    }
}
