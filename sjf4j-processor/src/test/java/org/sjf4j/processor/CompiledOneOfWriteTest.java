package org.sjf4j.processor;
import org.sjf4j.annotation.Backend;

import org.junit.jupiter.api.Test;
import org.sjf4j.binding.simple.SimpleJsonBinder;

import java.io.ByteArrayOutputStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Polymorphic writing dispatches by exact Java class inside compiled containers. */
class CompiledOneOfWriteTest {

    @Test
    void writesCompiledSubtypesAndFallsBackOnlyForInaccessibleFields() throws Exception {
        for (String backend : new String[]{
                "SIMPLE", "GSON", "JACKSON2", "JACKSON3", "FASTJSON2", "JSONP"
        }) {
            Map<String, String> sources = new LinkedHashMap<>();
            sources.put("fixture/Animal.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.node.*;\n"
                    + "@OneOf(discriminatorKey=\"kind\", cases = {"
                    + "@OneOfCase(type=Cat.class,when=\"cat\"),"
                    + "@OneOfCase(type=Dog.class,when=\"dog\"),"
                    + "@OneOfCase(type=Hidden.class,when=\"hidden\"),"
                    + "@OneOfCase(type=Getter.class,when=\"getter\"),"
                    + "@OneOfCase(type=Dynamic.class,when=\"dynamic\")})\n"
                    + "public interface Animal {}\n");
            sources.put("fixture/Cat.java", "package fixture;\n"
                    + "public class Cat implements Animal { public String kind=\"cat\"; public int lives=9; }\n");
            sources.put("fixture/Dog.java", "package fixture;\n"
                    + "public class Dog implements Animal { public String kind=\"dog\"; public boolean barks=true; }\n");
            sources.put("fixture/Hidden.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.node.NodeProperty;\n"
                    + "public class Hidden implements Animal {\n"
                    + " @NodeProperty(\"kind\") private final String discriminator=\"hidden\";\n"
                    + " public String name=\"secret\";\n"
                    + "}\n");
            sources.put("fixture/Getter.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.node.NodeProperty;\n"
                    + "public final class Getter implements Animal {\n"
                    + " @NodeProperty(\"kind\") private final String discriminator = \"backing\";\n"
                    + " public String getDiscriminator() { return discriminator + \"-getter\"; }\n"
                    + " @NodeProperty(\"label\") private final String name = new String(\"visible\");\n"
                    + " public String getName() { return name; }\n"
                    + "}\n");
            sources.put("fixture/Dynamic.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.node.NodeProperty;\n"
                    + "public class Dynamic implements Animal {\n"
                    + " @NodeProperty(\"kind\") private final String discriminator = new String(\"dynamic\");\n"
                    + " public String name = \"runtime\";\n"
                    + "}\n");
            sources.put("fixture/Envelope.java", "package fixture;\n"
                    + "import java.util.*;\n"
                    + "import org.sjf4j.annotation.node.*;\n"
                    + "public class Envelope {\n"
                    + " public String title=\"test\";\n"
                    + " public List<Animal> animals;\n"
                    + " public Map<String,Animal> named;\n"
                    + " @OneOf(discriminatorKey=\"kind\",cases = {"
                    + "@OneOfCase(type=Cat.class,when=\"cat\"),"
                    + "@OneOfCase(type=Dog.class,when=\"dog\")})\n"
                    + " public Animal direct;\n"
                    + " @OneOf(cases = {@OneOfCase(type=String.class),"
                    + "@OneOfCase(type=Integer.class)}) public Object shape;\n"
                    + "}\n");
            sources.put("fixture/Binder.java", "package fixture;\n"
                    + "import org.sjf4j.annotation.binding.*; import org.sjf4j.annotation.Backend; import org.sjf4j.annotation.Format;\n"
                    + "@CompiledBinder(backend=Backend." + backend + ") public interface Binder {\n"
                    + " @Write String write(Envelope value) throws java.io.IOException;\n"
                    + " @Write byte[] writeBytes(Envelope value) throws java.io.IOException;\n"
                    + " @Write void writeStream(Envelope value, java.io.OutputStream out) throws java.io.IOException;\n"
                    + " @Write String writeAnimal(Animal value) throws java.io.IOException;\n"
                    + "}\n");

            NavigatorTestCompiler.Result result =
                    NavigatorTestCompiler.compile(sources, CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());
            String generated = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains("Class<?> actualClass = value.getClass();"),
                    backend + ": missing cached runtime class");
            assertTrue(generated.contains("actualClass == Cat.class")
                            || generated.contains("actualClass == fixture.Cat.class"),
                    backend + ": missing Class dispatch");
            assertTrue(generated.contains(backend.equals("FASTJSON2")
                            ? "_writeEnvelopeUtf16(" : "_writeEnvelope("), backend);
            assertTrue(generated.contains("_writeCat"), backend);
            assertTrue(generated.contains("_writeHidden"), backend + ": constant subtype not compiled");
            assertTrue(generated.contains("_writeGetter"), backend + ": public getter subtype not compiled");
            assertFalse(generated.contains("GETTER_POJO_INFO"), backend + ": unexpected getter fallback");
            assertTrue(generated.contains("requireRegisteredPojoInfo("),
                    backend + ": nonconstant subtype should use cached POJO metadata");

            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> envelope = loader.loadClass("fixture.Envelope");
                Class<?> animal = loader.loadClass("fixture.Animal");
                Object root = envelope.getConstructor().newInstance();
                Object cat = loader.loadClass("fixture.Cat").getConstructor().newInstance();
                Object dog = loader.loadClass("fixture.Dog").getConstructor().newInstance();
                Object hidden = loader.loadClass("fixture.Hidden").getConstructor().newInstance();
                Object dynamic = loader.loadClass("fixture.Dynamic").getConstructor().newInstance();
                Object getter = loader.loadClass("fixture.Getter").getConstructor().newInstance();
                envelope.getField("animals").set(root, List.of(cat, dog, hidden, getter, dynamic));
                Map<String, Object> named = new LinkedHashMap<>();
                named.put("cat", cat);
                named.put("hidden", hidden);
                named.put("dynamic", dynamic);
                named.put("getter", getter);
                envelope.getField("named").set(root, named);
                envelope.getField("direct").set(root, dog);
                envelope.getField("shape").set(root, "hello");

                Class<?> impl = loader.loadClass("fixture.Binder_Impl");
                Object compiled = impl.getConstructor().newInstance();
                SimpleJsonBinder runtime = new SimpleJsonBinder();
                Object expected = runtime.readNode(runtime.writeNodeAsString(root), Object.class);

                String json = (String) impl.getMethod("write", envelope).invoke(compiled, root);
                assertEquals(expected, runtime.readNode(json, Object.class), backend + " String");
                byte[] bytes = (byte[]) impl.getMethod("writeBytes", envelope).invoke(compiled, root);
                assertEquals(expected, runtime.readNode(
                        new String(bytes, StandardCharsets.UTF_8), Object.class), backend + " bytes");

                ByteArrayOutputStream out = new ByteArrayOutputStream();
                impl.getMethod("writeStream", envelope, java.io.OutputStream.class).invoke(compiled, root, out);
                assertEquals(expected, runtime.readNode(out.toString(StandardCharsets.UTF_8), Object.class),
                        backend + " OutputStream");
                String animalJson = (String) impl.getMethod("writeAnimal", animal).invoke(compiled, hidden);
                Map<?, ?> hiddenNode = (Map<?, ?>) runtime.readNode(animalJson, Object.class);
                assertEquals("hidden", hiddenNode.get("kind"), backend + " hidden field");
                assertEquals("secret", hiddenNode.get("name"), backend + " hidden subtype");
                String getterJson = (String) impl.getMethod("writeAnimal", animal).invoke(compiled, getter);
                Map<?, ?> getterNode = (Map<?, ?>) runtime.readNode(getterJson, Object.class);
                assertEquals("backing-getter", getterNode.get("kind"), backend + " getter takes precedence");
                assertEquals("visible", getterNode.get("label"), backend + " renamed nonconstant field");
                assertFalse(getterNode.containsKey("discriminator"), backend + " duplicate property");
                assertFalse(getterNode.containsKey("name"), backend + " duplicate property");
                String dynamicJson = (String) impl.getMethod("writeAnimal", animal).invoke(compiled, dynamic);
                Map<?, ?> dynamicNode = (Map<?, ?>) runtime.readNode(dynamicJson, Object.class);
                assertEquals("dynamic", dynamicNode.get("kind"), backend + " nonconstant private field");
                assertEquals("runtime", dynamicNode.get("name"), backend + " fallback subtype");
            }
        }
    }
}
