package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the shared structural reader and verifies that native fast paths are still emitted. */
class CompiledStructuralReadTest {

    @Test
    void readsNestedObjectsWithAliasesAndNullsAcrossCursorStrategies() throws Exception {
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE"}) {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Bean.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.node.NodeProperty;\n"
                    + "public class Bean {\n"
                    + " @NodeProperty(value=\"label\", aliases={\"legacy\"}) public String label;\n"
                    + " public Integer count;\n"
                    + " public int rank;\n"
                    + "}\n");
            sources.put("fixture/Binder.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;\n"
                    + "@CompiledBinder(backend=Backend." + backend + ") public interface Binder {\n"
                    + " @Read java.util.List<Bean> read(String json) throws java.io.IOException;\n"
                    + " @Read java.util.List<Bean> read(byte[] json) throws java.io.IOException;\n"
                    + " @Read java.util.List<Bean> read(java.io.InputStream json) throws java.io.IOException;\n"
                    + "}\n");

            NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());
            String generated = compiled.generatedSource("fixture/Binder_Impl.java");
            if ("JACKSON3".equals(backend)) {
                assertTrue(generated.contains(".nativeParser())"), generated);
                assertTrue(generated.contains("MATCH_END_OBJECT"), generated);
                assertTrue(generated.contains("getIntValue()"), generated);
                assertTrue(generated.contains("skipChildren()"), generated);
            } else if ("FASTJSON2".equals(backend)) {
                assertTrue(generated.contains("getRawInt()"), generated);
                assertTrue(generated.contains("nextIfName4Match5("), generated);
                assertTrue(generated.contains("_readBeanListNative(JSONReader parser)"), generated);
                assertTrue(generated.contains(".matchName(parser)"), generated);
                assertTrue(generated.contains("_readBeanNativeFallback(JSONReader parser,"), generated);
                assertFalse(generated.contains("_readBeanFallback("), generated);
                assertFalse(generated.contains("requireArrayElement(parser)"), generated);
                assertTrue(generated.contains("readInt32Value()"), generated);
            }

            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                Class<?> binderType = loader.loadClass("fixture.Binder_Impl");
                Class<?> beanType = loader.loadClass("fixture.Bean");
                Object binder = binderType.getConstructor().newInstance();
                String json = "[null,{\"unknown\":{\"deep\":[1,2]},\"rank\":3,"
                        + "\"legacy\":\"Ada\",\"count\":null},{\"label\":\"Bob\",\"count\":7,\"rank\":5}]";
                byte[] utf8 = json.getBytes(StandardCharsets.UTF_8);
                Method readString = binderType.getMethod("read", String.class);
                Method readBytes = binderType.getMethod("read", byte[].class);
                Method readStream = binderType.getMethod("read", InputStream.class);
                assertValues(beanType, readString.invoke(binder, json));
                assertValues(beanType, readBytes.invoke(binder, utf8));
                assertValues(beanType, readStream.invoke(binder, new ByteArrayInputStream(utf8)));
                assertNull(readString.invoke(binder, "null"), backend);
                assertNull(readBytes.invoke(binder, "null".getBytes(StandardCharsets.UTF_8)), backend);
            }
        }
    }

    private static void assertValues(Class<?> bean, Object result) throws Exception {
        List<?> values = (List<?>) result;
        assertEquals(3, values.size());
        assertNull(values.get(0));
        assertEquals("Ada", bean.getField("label").get(values.get(1)));
        assertNull(bean.getField("count").get(values.get(1)));
        assertEquals(3, bean.getField("rank").getInt(values.get(1)));
        assertEquals("Bob", bean.getField("label").get(values.get(2)));
        assertEquals(Integer.valueOf(7), bean.getField("count").get(values.get(2)));
        assertEquals(5, bean.getField("rank").getInt(values.get(2)));
    }
}
