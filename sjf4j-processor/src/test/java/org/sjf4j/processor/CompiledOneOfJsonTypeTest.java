package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;

import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledOneOfJsonTypeTest {

    @Test
    void dispatchesShapesAcrossBackendsWithoutRuntimeOneOfMetadata() throws Exception {
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE", "SNAKE"}) {
            boolean yaml = "SNAKE".equals(backend);
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Model.java",
                    "package fixture; import org.sjf4j.annotation.node.*; "
                            + "public class Model { "
                            + "@OneOf(cases={@OneOfCase(type=String.class),@OneOfCase(type=Integer.class),"
                            + "@OneOfCase(type=Boolean.class),@OneOfCase(type=Bean.class),"
                            + "@OneOfCase(type=int[].class)}) public Object value; "
                            + "@OneOf(cases=@OneOfCase(type=String.class),onNoMatch=OneOf.OnNoMatch.RETURN_NULL)"
                            + "public Object optional; public int after; "
                            + "public static class Bean { public int count; } "
                            + "}");
            sources.put("fixture/Choice.java",
                    "package fixture; import org.sjf4j.annotation.node.*; "
                            + "@OneOf(cases={@OneOfCase(type=Choice.Bean.class),@OneOfCase(type=Choice.Text.class)}) "
                            + "public interface Choice { "
                            + "public static class Bean implements Choice { public int count; } "
                            + "public enum Text implements Choice { HELLO } }");
            sources.put("fixture/Creator.java",
                    "package fixture; import org.sjf4j.annotation.node.*; "
                            + "public class Creator { public final Object value; "
                            + "@NodeCreator public Creator(@NodeProperty(\"value\") "
                            + "@OneOf(cases={@OneOfCase(type=String.class),@OneOfCase(type=Model.Bean.class)})"
                            + "Object value) { this.value=value; } }");
            sources.put("fixture/Binder.java",
                    "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                            + "@CompiledBinder(backend=Backend." + backend + (yaml ? ",format=Format.YAML" : "") + ") "
                            + "public interface Binder { @Read Model read(String json); @Read Choice choice(String json); "
                            + "@Read java.util.List<Choice> list(String json); @Read Creator creator(String json); }");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String generated = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains("switch (jsonType)"), backend);
            if ("JACKSON2".equals(backend) || "JACKSON3".equals(backend) || "FASTJSON2".equals(backend)) {
                assertTrue(generated.contains("Native(") || generated.contains("NativeChars("), generated);
                assertTrue(generated.contains(".nativeParser()"), generated);
            }
            assertFalse(generated.contains("OneOfIO.readOneOf"), backend);
            assertFalse(generated.contains("OneOfInfo"), backend);
            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> impl = Class.forName("fixture.Binder_Impl", true, loader);
                Object binder = impl.getConstructor().newInstance();
                Class<?> model = Class.forName("fixture.Model", true, loader);
                Method read = impl.getMethod("read", String.class);
                for (String json : new String[]{"\"hello\"", "7", "true", "{\"count\":5}", "[1,2]", "null"}) {
                    Object bean = read.invoke(binder, "{\"value\":" + json
                            + ",\"optional\":{\"ignored\":[1,2]},\"after\":9}");
                    Object value = model.getField("value").get(bean);
                    if (json.equals("\"hello\"")) assertEquals("hello", value, backend);
                    else if (json.equals("7")) assertEquals(7, value, backend);
                    else if (json.equals("true")) assertEquals(true, value, backend);
                    else if (json.startsWith("{")) assertEquals(5, value.getClass().getField("count").get(value), backend);
                    else if (json.startsWith("[")) assertArrayEquals(new int[]{1,2}, (int[]) value, backend);
                    else assertNull(value, backend);
                    assertNull(model.getField("optional").get(bean), backend);
                    assertEquals(9, model.getField("after").get(bean), backend);
                }
                Method choice = impl.getMethod("choice", String.class);
                Object root = choice.invoke(binder, "{\"count\":4}");
                assertEquals(4, root.getClass().getField("count").get(root), backend);
                assertEquals("HELLO", choice.invoke(binder, "\"HELLO\"").toString(), backend);
                assertNull(choice.invoke(binder, "null"), backend);
                assertThrows(InvocationTargetException.class, () -> choice.invoke(binder, "true"), backend);
                List<?> choices = (List<?>) impl.getMethod("list", String.class)
                        .invoke(binder, "[{\"count\":1},\"HELLO\",null,{\"count\":2}]");
                assertEquals(1, choices.get(0).getClass().getField("count").get(choices.get(0)), backend);
                assertEquals("HELLO", choices.get(1).toString(), backend);
                assertNull(choices.get(2), backend);
                assertEquals(2, choices.get(3).getClass().getField("count").get(choices.get(3)), backend);
                Object creator = impl.getMethod("creator", String.class).invoke(binder, "{\"value\":{\"count\":8}}");
                Object createdValue = creator.getClass().getField("value").get(creator);
                assertEquals(8, createdValue.getClass().getField("count").get(createdValue), backend);
            }
        }
    }
}
