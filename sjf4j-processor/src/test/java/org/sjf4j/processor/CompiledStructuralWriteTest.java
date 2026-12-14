package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.StringWriter;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledStructuralWriteTest {

    @Test
    void sharedValueDispatchPreservesNullElementsAcrossOutputModes() throws Exception {
        ObjectMapper json = new ObjectMapper();
        for (String backend : new String[]{"JACKSON2", "JACKSON3", "FASTJSON2", "GSON", "JSONP", "SIMPLE"}) {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Binder.java", "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "@CompiledBinder(backend=Backend." + backend + ") public interface Binder { "
                    + "@Write String chars(java.util.List<Character> value) throws java.io.IOException; "
                    + "@Write byte[] charsBytes(java.util.List<Character> value) throws java.io.IOException; "
                    + "@Write void charsStream(java.util.List<Character> value, java.io.OutputStream out) throws java.io.IOException; "
                    + "@Write void charsWriter(java.util.List<Character> value, java.io.Writer out) throws java.io.IOException; "
                    + "@Write String ints(java.util.List<Integer> value) throws java.io.IOException; }");
            NavigatorTestCompiler.Result compiled = NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());
            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                Class<?> impl = loader.loadClass("fixture.Binder_Impl");
                Object binder = impl.getConstructor().newInstance();
                List<Character> chars = Arrays.asList('a', null, '中');
                String expected = "[\"a\",null,\"中\"]";
                assertEquals(json.readTree(expected), json.readTree((String) impl.getMethod("chars", List.class).invoke(binder, chars)));
                assertEquals(json.readTree(expected), json.readTree((byte[]) impl.getMethod("charsBytes", List.class).invoke(binder, chars)));
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                impl.getMethod("charsStream", List.class, java.io.OutputStream.class).invoke(binder, chars, bytes);
                assertEquals(json.readTree(expected), json.readTree(bytes.toByteArray()));
                StringWriter writer = new StringWriter();
                impl.getMethod("charsWriter", List.class, java.io.Writer.class).invoke(binder, chars, writer);
                assertEquals(json.readTree(expected), json.readTree(writer.toString()));
                assertEquals(json.readTree("[1,null,2]"), json.readTree((String) impl.getMethod("ints", List.class)
                        .invoke(binder, Arrays.asList(1, null, 2))));
                assertEquals("null", impl.getMethod("chars", List.class).invoke(binder, new Object[]{null}));
            }
        }
    }
}
