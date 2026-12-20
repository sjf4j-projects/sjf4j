package org.sjf4j.processor;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.exception.BindingException;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledPropertyPolicyTest {
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void propertyPoliciesAcrossBackends() throws Exception {
        for (String backend : new String[]{"SIMPLE", "JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SNAKE"}) {
            String format = backend.equals("SNAKE") ? ",format=Format.YAML" : "";
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Model.java",
                    "package fixture; import java.util.*; public class Model {"
                    + " public String name; public Model child; public int count;"
                    + " public Map<String,Object> map; public List<String> list; }");
            sources.put("fixture/Open.java",
                    "package fixture; public class Open extends org.sjf4j.JsonObject { public String name; }");
            sources.put("fixture/Base.java",
                    "package fixture; import org.sjf4j.annotation.binding.Read;"
                    + "public interface Base { @Read Model read(String json); @Read Open open(String json); }");
            String imports = "package fixture; import org.sjf4j.annotation.binding.*;"
                    + " import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;";
            for (String implementation : new String[]{"NATIVE_FIRST", "PORTABLE"}) {
                String annotation = "@CompiledBinder(backend=Backend." + backend + format
                        + ",implementation=Implementation." + implementation;
                sources.put("fixture/" + implementation + ".java", imports + annotation
                        + ",allowUnknownProperties=false,allowNullProperties=false)"
                        + " public interface " + implementation + " extends Base {}");
            }
            sources.put("fixture/Permissive.java", imports + "@CompiledBinder(backend=Backend." + backend
                    + format + ") public interface Permissive extends Base {}");

            NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());
            String ordinary = compiled.generatedSource("fixture/Permissive_Impl.java");
            assertFalse(ordinary.contains("rejectUnknownProperty("), ordinary);
            assertFalse(ordinary.contains("null property '"), ordinary);
            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                for (String implementation : new String[]{"NATIVE_FIRST", "PORTABLE"}) {
                    Class type = loader.loadClass("fixture." + implementation);
                    Object binder = CompiledTestBinders.create(type, backend, NodeConfig.DEFAULT);
                    assertNotNull(type.getMethod("read", String.class).invoke(binder, "{}"));
                    assertNull(type.getMethod("read", String.class).invoke(binder, "null"));
                    assertNotNull(type.getMethod("read", String.class).invoke(binder,
                            "{\"name\":\"x\",\"child\":{},\"map\":{\"other\":null},\"list\":[null]}"));
                    for (String invalid : new String[]{"{\"other\":1}", "{\"name\":null}",
                            "{\"count\":null}", "{\"child\":{\"other\":1}}", "{\"child\":{\"name\":null}}"}) {
                        InvocationTargetException ex = assertThrows(InvocationTargetException.class,
                                () -> type.getMethod("read", String.class).invoke(binder, invalid),
                                backend + "/" + implementation + ": " + invalid);
                        assertInstanceOf(BindingException.class, ex.getCause());
                    }
                    Object open = type.getMethod("open", String.class).invoke(binder, "{\"other\":null}");
                    assertTrue(((org.sjf4j.JsonObject) open).containsKey("other"));
                    InvocationTargetException ex = assertThrows(InvocationTargetException.class,
                            () -> type.getMethod("open", String.class).invoke(binder, "{\"name\":null}"));
                    assertInstanceOf(BindingException.class, ex.getCause());
                }
                Class type = loader.loadClass("fixture.Permissive");
                Object binder = CompiledTestBinders.create(type, backend, new NodeConfig(true, false, false, false));
                assertNotNull(type.getMethod("read", String.class).invoke(binder, "{\"name\":null,\"extra\":0}"));
            }
        }
    }
}
