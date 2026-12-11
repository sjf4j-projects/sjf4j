package org.sjf4j.processor;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.lang.reflect.InvocationTargetException;

import java.net.URLClassLoader;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOneOfComplexPrefixTest {

    @ParameterizedTest
    @CsvSource({"JACKSON2,NATIVE_FIRST", "JACKSON2,PORTABLE", "JACKSON3,NATIVE_FIRST", "JACKSON3,PORTABLE",
            "FASTJSON2,NATIVE_FIRST", "FASTJSON2,PORTABLE"})
    void readsComplexAndRecursiveSubtypesRegardlessOfDiscriminatorPosition(String backend, String implementation) throws Exception {
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("fixture/Variant.java",
                "package fixture; import org.sjf4j.annotation.node.*; import java.util.*; "
                        + "@OneOf(discriminatorKey=\"kind\",cases={"
                        + "@OneOfCase(type=Variant.Branch.class,when=\"branch\"),"
                        + "@OneOfCase(type=Variant.Leaf.class,when=\"leaf\"),"
                        + "@OneOfCase(type=Variant.Ctor.class,when=\"ctor\")}) "
                        + "public interface Variant { "
                        + "class Bean { public int n; } "
                        + "class Leaf implements Variant { public int n; } "
                        + "enum Flag { ON, OFF } "
                        + "class Branch implements Variant { "
                        + "public List<Variant> children; public Map<String,Bean> beans; "
                        + "public int[] numbers; public Flag flag; public Object raw; "
                        + "@OneOf(cases={@OneOfCase(type=String.class),@OneOfCase(type=Bean.class)}) "
                        + "public Object shape; "
                        + "@OneOf(discriminatorKey=\"tag\",cases=@OneOfCase(type=Bean.class,when=\"bean\")) "
                        + "public Object keyed; } "
                        + "class Ctor implements Variant { public final List<Bean> values; public final Object shape; public int after; "
                        + "@NodeCreator public Ctor(@NodeProperty(\"values\") List<Bean> values, "
                        + "@NodeProperty(\"shape\") @OneOf(cases=@OneOfCase(type=Bean.class)) Object shape) "
                        + "{ this.values=values; this.shape=shape; } } }");
        sources.put("fixture/Binder.java",
                "package fixture; import org.sjf4j.annotation.binding.*; "
                        + "@CompiledBinder(backend=Backend." + backend + ",implementation=Implementation." + implementation + ") public interface Binder { "
                        + "@Read Variant read(String json); @Read Variant readBytes(byte[] json); }");
        NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
        assertTrue(result.success, result.diagnostics());
        String generated = result.generatedSource("fixture/Binder_Impl.java");
        if ("NATIVE_FIRST".equals(implementation)) {
            assertTrue(generated.contains("BranchContentNative"), generated);
            assertTrue(generated.contains(".nativeParser()"), generated);
            if ("JACKSON2".equals(backend)) assertTrue(generated.contains(".serializedName(0)"), generated);
        } else {
            assertFalse(generated.contains("BranchContentNative"), generated);
        }
        assertTrue(generated.contains("BranchContent"), generated);
        assertTrue(generated.contains("CtorContent"), generated);
        assertTrue(generated.contains("NodeMapper.convert"), generated);
        assertTrue(generated.contains("OneOfIO.convertRawOneOf"), generated);
        assertFalse(generated.contains("OneOfIO.readOneOf"), generated);
        assertFalse(generated.contains("OneOfInfo "), generated);

        try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
            Class<?> impl = Class.forName("fixture.Binder_Impl", true, loader);
            Object binder = impl.getConstructor().newInstance();
            Method read = impl.getMethod("read", String.class);
            Method readBytes = impl.getMethod("readBytes", byte[].class);
            String fields = "\"children\":[{\"kind\":\"leaf\",\"n\":1}],"
                    + "\"beans\":{\"a\":{\"n\":2}},\"numbers\":[3,4],\"flag\":\"ON\","
                    + "\"raw\":{\"x\":5},\"shape\":{\"n\":6},\"keyed\":{\"tag\":\"bean\",\"n\":7}";
            for (String json : new String[]{"{\"kind\":\"branch\"," + fields + "}",
                    "{" + fields + ",\"kind\":\"branch\"}",
                    "{\"" + "\\u006b" + "ind\":\"branch\"," + fields + "}",
                    "{\"children\":[{\"n\":1,\"kind\":\"leaf\"}],\"kind\":\"branch\","
                            + fields.substring(fields.indexOf("\"beans\"")) + "}"}) {
                for (Object root : new Object[]{read.invoke(binder, json),
                        readBytes.invoke(binder, (Object) json.getBytes(java.nio.charset.StandardCharsets.UTF_8))}) {
                    assertEquals(1, number(((List<?>) field(root, "children")).get(0)));
                    assertEquals(2, number(((Map<?, ?>) field(root, "beans")).get("a")));
                    assertArrayEquals(new int[]{3,4}, (int[]) field(root, "numbers"));
                    assertEquals("ON", field(root, "flag").toString());
                    assertEquals(5, ((Map<?, ?>) field(root, "raw")).get("x"));
                    assertEquals(6, number(field(root, "shape")));
                    assertEquals(7, number(field(root, "keyed")));
                }
            }
            for (String invalid : List.of("{\"kind\":\"leaf\",\"n\":1,\"kind\":\"leaf\"}",
                    "{\"n\":1,\"kind\":\"leaf\",\"kind\":\"leaf\"}",
                    "{\"kind\":\"unknown\"}", "{}")) {
                assertThrows(InvocationTargetException.class, () -> read.invoke(binder, invalid), invalid);
                assertThrows(InvocationTargetException.class, () -> readBytes.invoke(binder,
                        (Object) invalid.getBytes(java.nio.charset.StandardCharsets.UTF_8)), invalid);
            }
            for (String json : new String[]{"{\"kind\":\"ctor\",\"values\":[{\"n\":8}],\"shape\":{\"n\":9},\"after\":10}",
                    "{\"values\":[{\"n\":8}],\"shape\":{\"n\":9},\"after\":10,\"kind\":\"ctor\"}"}) {
                Object root = read.invoke(binder, json);
                assertEquals(8, number(((List<?>) field(root, "values")).get(0)));
                assertEquals(9, number(field(root, "shape")));
                assertEquals(10, field(root, "after"));
            }
        }
    }

    private static Object field(Object owner, String name) throws Exception {
        return owner.getClass().getField(name).get(owner);
    }

    private static int number(Object owner) throws Exception {
        return owner.getClass().getField("n").getInt(owner);
    }
}
