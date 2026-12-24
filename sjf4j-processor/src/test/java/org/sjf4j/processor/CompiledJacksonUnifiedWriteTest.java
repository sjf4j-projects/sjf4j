package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.NodeConfig;

import java.net.URLClassLoader;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Jackson structural helpers keep the same writer/value signature for mixed graphs. */
class CompiledJacksonUnifiedWriteTest {

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void mixedPojoAndCollectionsUseUnifiedNativeStructure() throws Exception {
        ObjectMapper json = new ObjectMapper();
        for (String backend : new String[]{"JACKSON2", "JACKSON3"}) {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Animal.java",
                    "package fixture; import org.sjf4j.annotation.node.*; "
                    + "@OneOf(discriminatorKey=\"kind\", cases = {"
                    + "@OneOfCase(type=Cat.class,when=\"cat\")}) "
                    + "public interface Animal {}");
            sources.put("fixture/Cat.java",
                    "package fixture; public final class Cat implements Animal { "
                    + "public String kind=\"cat\"; public String name=\"felix\"; }");
            sources.put("fixture/Dog.java",
                    "package fixture; public final class Dog implements Animal { "
                    + "public String kind=\"dog\"; public String name=\"rex\"; }");
            sources.put("fixture/Model.java",
                    "package fixture; import java.util.*; "
                    + "public class Model { "
                    + " public List<Animal> animals = new LinkedList<>(Arrays.asList(new Cat(), null, new Dog()));"
                    + " public List<String> words = new ArrayList<>(Arrays.asList(\"first\", null, \"last\"));"
                    + " public Map<String,Object> extras = new LinkedHashMap<>();"
                    + " public Map<String,UUID> ids = new LinkedHashMap<>();"
                    + " public Map<String,List<String>> groups = new LinkedHashMap<>();"
                    + " public Set<String> tags = new LinkedHashSet<>(Arrays.asList(\"alpha\", \"beta\"));"
                    + " public UUID id = UUID.fromString(\"123e4567-e89b-12d3-a456-426614174000\");"
                    + " public String omitted = null;"
                    + " public Model() { extras.put(\"number\", 23); extras.put(\"skip\", null);"
                    + " ids.put(\"primary\", id); ids.put(\"empty\", null);"
                    + " groups.put(\"items\", Arrays.asList(\"a\", null, \"b\")); }"
                    + "}");
            sources.put("fixture/Binder.java",
                    "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format; "
                    + "@CompiledBinder(backend=Backend." + backend + ") "
                    + "public interface Binder { "
                    + " @Write String write(Model value) throws java.io.IOException; "
                    + " @Write String writeList(java.util.List<String> value) throws java.io.IOException; "
                    + "}");
            sources.put("fixture/OmitBinder.java",
                    "package fixture; import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;"
                    + "@CompiledBinder(backend=Backend." + backend + ",includeNulls=false) public interface OmitBinder extends Binder {}");

            NavigatorTestCompiler.Result compiled =
                    NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(compiled.success, backend + ": " + compiled.diagnostics());

            String generated = compiled.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains("instanceof RandomAccess"), backend);
            assertTrue(generated.contains("generator.nativeGenerator()"), backend);
            assertTrue(generated.contains(backend.equals("JACKSON2")
                    ? "import com.fasterxml.jackson.core.JsonGenerator;"
                    : "import tools.jackson.core.JsonGenerator;"), backend);
            // Native generator imports are backend-specific.
            assertTrue(generated.contains("private void _write"), backend);
            assertFalse(generated.contains("_writeString(nativeGenerator,"), backend);
            assertTrue(generated.contains("private static void _writeStringMemberIncludeNulls("), backend);
            assertFalse(generated.contains("private static void _writeStringMemberOmitNulls("), backend);
            assertTrue(compiled.generatedSource("fixture/OmitBinder_Impl.java")
                    .contains("private static void _writeStringMemberOmitNulls("), backend);
            assertFalse(generated.contains("boolean includeNulls)"), backend);
            assertTrue(generated.contains("if (value == null)"), backend);
            assertTrue(generated.contains("nativeGenerator.writeString(value);"), backend);
            assertTrue(generated.contains("_writeStringMemberIncludeNulls(nativeGenerator,"), backend);
            assertTrue(generated.contains("_writeAnimalList(generator, nativeGenerator, animals);"), backend);
            assertTrue(generated.contains("_writeObjectMap(generator, nativeGenerator, extras);"), backend);
            // StructuralWriteEmitter is an APT-only abstraction, never a runtime dependency.
            assertFalse(generated.contains("StructuralWriteEmitter"), backend);
            assertFalse(generated.contains("this.config.includeNulls"), backend);
            assertTrue(generated.contains("StreamingIO.writeNode(generator,"), backend);

            try (URLClassLoader loader = compiled.classLoader(getClass().getClassLoader())) {
                Class<?> modelType = loader.loadClass("fixture.Model");
                Class binderType = loader.loadClass("fixture.Binder");
                Class omitType = loader.loadClass("fixture.OmitBinder");
                Object model = modelType.getConstructor().newInstance();
                Object normal = CompiledInstances.create(binderType);
                Object withoutNulls = CompiledTestBinders.create(binderType, backend, new NodeConfig(false));
                java.lang.reflect.Method write = binderType.getMethod("write", modelType);
                java.lang.reflect.Method writeList = binderType.getMethod("writeList", java.util.List.class);
                java.util.List<String> words = java.util.Arrays.asList("one", null, "two");
                JsonNode arrayList = json.readTree((String) writeList.invoke(normal, new java.util.ArrayList<>(words)));
                JsonNode linkedList = json.readTree((String) writeList.invoke(normal, new java.util.LinkedList<>(words)));
                assertEquals(arrayList, linkedList, backend);
                assertTrue(arrayList.get(1).isNull(), backend);
                JsonNode full = json.readTree((String) write.invoke(normal, model));
                assertEquals(full, json.readTree((String) write.invoke(withoutNulls, model)), backend);
                JsonNode filtered = json.readTree((String) write.invoke(CompiledTestBinders.create(omitType, backend, NodeConfig.DEFAULT), model));

                assertEquals("felix", full.path("animals").get(0).path("name").asText(), backend);
                assertEquals("cat", full.path("animals").get(0).path("kind").asText(), backend);
                assertTrue(full.path("animals").get(1).isNull(), backend);
                // Unknown OneOf subclasses still use runtime serialization on write.
                assertEquals("rex", full.path("animals").get(2).path("name").asText(), backend);
                assertEquals(3, full.path("words").size(), backend);
                assertTrue(full.path("words").get(1).isNull(), backend);
                assertTrue(full.path("omitted").isNull(), backend);
                assertTrue(full.path("extras").path("skip").isNull(), backend);
                assertEquals(23, full.path("extras").path("number").asInt(), backend);
                assertEquals("123e4567-e89b-12d3-a456-426614174000",
                        full.path("id").asText(), backend);
                assertEquals("123e4567-e89b-12d3-a456-426614174000",
                        full.path("ids").path("primary").asText(), backend);
                assertTrue(full.path("ids").path("empty").isNull(), backend);
                assertTrue(full.path("groups").path("items").get(1).isNull(), backend);
                assertEquals("alpha", full.path("tags").get(0).asText(), backend);
                assertEquals("beta", full.path("tags").get(1).asText(), backend);

                assertFalse(filtered.has("omitted"), backend);
                assertFalse(filtered.path("extras").has("skip"), backend);
                assertFalse(filtered.path("ids").has("empty"), backend);
                assertTrue(filtered.path("groups").path("items").get(1).isNull(), backend);
                assertEquals(2, filtered.path("tags").size(), backend);
                assertTrue(filtered.path("animals").get(1).isNull(), backend);
                assertEquals("dog", filtered.path("animals").get(2).path("kind").asText(), backend);
                assertTrue(filtered.path("words").get(1).isNull(), backend);
            }
        }
    }
}
