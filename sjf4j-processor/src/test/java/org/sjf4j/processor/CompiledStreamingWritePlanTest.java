package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledStreamingWritePlanTest {

    @Test
    void sharedTraversalRetainsStreamingFastPathsAndNullSemantics() throws Exception {
        for (String backend : new String[]{"SIMPLE", "SNAKE"}) {
            String options = "backend=Backend." + backend
                    + ("SNAKE".equals(backend) ? ",format=Format.YAML" : "");
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Bean.java", "package fixture; public final class Bean { "
                    + "public String name; public int count; public java.util.List<String> items; }");
            sources.put("fixture/Model.java", "package fixture; public class Model extends org.sjf4j.JsonObject { "
                    + "public String name; }");
            sources.put("fixture/Binder.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "import java.util.*; @CompiledBinder(" + options + ") public interface Binder { "
                    + "@Write String bean(Bean value); @Write String list(List<Bean> value); "
                    + "@Write String set(Set<Bean> value); @Write String map(Map<String,Bean> value); "
                    + "@Write String model(Model value); @Read Model readModel(String input); "
                    + "@Read Map<String,Object> readMap(String input); @Read List<Object> readList(String input); }");
            sources.put("fixture/Omit.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "@CompiledBinder(" + options + ",includeNulls=false) public interface Omit extends Binder {}");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String source = result.generatedSource("fixture/Binder_Impl.java");
            String bean = body(source, "private void _writeBean(");
            assertTrue(bean.contains("generator.writeString(value.name);"), bean);
            assertTrue(bean.contains("generator.writeIntValue(value.count);"), bean);
            assertEquals(2, bean.split("generator\\.writeObjectSeparator\\(\\);", -1).length - 1, bean);
            assertFalse(bean.contains("memberCount"), bean);
            assertFalse(bean.contains("StreamingIO.writeNode("), bean);
            assertFalse(source.contains("instanceof RandomAccess"), backend);
            assertTrue(source.contains("for (Bean element : value)"), backend + ": " + source);
            String omit = result.generatedSource("fixture/Omit_Impl.java");
            assertTrue(body(omit, "String bean(").contains("StreamingIO.writeNode("), backend);

            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Binder_Impl");
                Class<?> beanType = loader.loadClass("fixture.Bean");
                Class<?> modelType = loader.loadClass("fixture.Model");
                Object binder = impl.getConstructor().newInstance();
                Object value = beanType.getConstructor().newInstance();
                beanType.getField("count").setInt(value, 7);
                beanType.getField("items").set(value, Arrays.asList("x", null, "y"));
                Method readMap = impl.getMethod("readMap", String.class);
                Method readList = impl.getMethod("readList", String.class);
                Method writeBean = impl.getMethod("bean", beanType);
                Map<?, ?> members = (Map<?, ?>) readMap.invoke(binder, writeBean.invoke(binder, value));
                assertEquals(3, members.size(), backend);
                assertTrue(members.containsKey("name"), backend);
                assertNull(members.get("name"), backend);
                assertEquals(7, ((Number) members.get("count")).intValue(), backend);
                assertEquals(Arrays.asList("x", null, "y"), members.get("items"), backend);

                List<?> elements = (List<?>) readList.invoke(binder, impl.getMethod("list", List.class)
                        .invoke(binder, Arrays.asList(value, null)));
                assertEquals(Arrays.asList(members, null), elements, backend);
                java.util.Set<Object> set = new java.util.LinkedHashSet<>(Arrays.asList(null, value));
                assertEquals(Arrays.asList(null, members), readList.invoke(binder,
                        impl.getMethod("set", java.util.Set.class).invoke(binder, set)), backend);

                Map<String, Object> map = new LinkedHashMap<>();
                map.put("a", null);
                map.put("b", value);
                Map<?, ?> writtenMap = (Map<?, ?>) readMap.invoke(binder,
                        impl.getMethod("map", Map.class).invoke(binder, map));
                assertTrue(writtenMap.containsKey("a"), backend);
                assertNull(writtenMap.get("a"), backend);
                assertEquals(members, writtenMap.get("b"), backend);

                Object model = impl.getMethod("readModel", String.class).invoke(binder,
                        "{\"name\":null,\"extra\":true,\"nil\":null}");
                Map<?, ?> dynamic = (Map<?, ?>) readMap.invoke(binder,
                        impl.getMethod("model", modelType).invoke(binder, model));
                assertEquals(3, dynamic.size(), backend);
                assertEquals(true, dynamic.get("extra"), backend);
                assertTrue(dynamic.containsKey("nil"), backend);
                assertNull(dynamic.get("nil"), backend);

                Class<?> omitImpl = loader.loadClass("fixture.Omit_Impl");
                Object omitting = omitImpl.getConstructor().newInstance();
                Map<?, ?> omitted = (Map<?, ?>) readMap.invoke(binder,
                        omitImpl.getMethod("bean", beanType).invoke(omitting, value));
                assertFalse(omitted.containsKey("name"), backend);
                assertEquals(members.get("items"), omitted.get("items"), backend);
                assertNull(readMap.invoke(binder, writeBean.invoke(binder, new Object[]{null})), backend);
            }
        }
    }

    private static String body(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, signature + ": " + source);
        int end = source.indexOf("\n    }", start);
        assertTrue(end > start, signature);
        return source.substring(start, end);
    }
}
