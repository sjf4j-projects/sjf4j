package org.sjf4j.processor;

import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompiledBinderWireValueTest {

    @Test
    void readsAndWritesWireValueDirectlyForPojoAndCreator() throws Exception {
        for (String implementation : new String[]{"NATIVE_FIRST", "PORTABLE"}) {
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", """
                    package fixture;
                    import org.sjf4j.binding.WireValue;
                    import org.sjf4j.annotation.binding.*;
                    import org.sjf4j.annotation.Backend;
                    @CompiledBinder(backend=Backend.SIMPLE, implementation=Implementation.%s)
                    public interface Binder {
                        @Read WireValue readWire(String input);
                        @Write String writeWire(WireValue value);
                        @Read Model readModel(String input);
                        @Write String writeModel(Model value);
                        @Read Creator readCreator(String input);
                        @Write String writeCreator(Creator value);
                        class Model {
                            public String name;
                            public WireValue extension;
                        }
                        record Creator(String name, WireValue extension) {}
                    }
                    """.formatted(implementation)), CodegenProcessor.class);
            assertTrue(result.success, implementation + ": " + result.diagnostics());

            String generated = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains(".readWireValue()"), generated);
            assertTrue(generated.contains(".writeWireValue("), generated);
            assertFalse(generated.contains("StreamingIO.readNode("), generated);

            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> type = loader.loadClass("fixture.Binder_Impl");
                Object binder = type.getConstructor().newInstance();

                String wire = "{ \"large\":12345678901234567890, \"items\":[true,null] }";
                Object root = type.getMethod("readWire", String.class).invoke(binder, wire);
                assertEquals(wire, root.toString());
                assertEquals(wire, type.getMethod("writeWire",
                        loader.loadClass("org.sjf4j.binding.WireValue")).invoke(binder, root));

                Object jsonNull = type.getMethod("readWire", String.class).invoke(binder, "null");
                assertEquals("null", jsonNull.toString());

                Class<?> modelType = loader.loadClass("fixture.Binder$Model");
                String modelInput = "{\"name\":\"doc\",\"extension\":{ \"x\" : 1e3 }}";
                Object model = type.getMethod("readModel", String.class).invoke(binder, modelInput);
                Object extension = modelType.getField("extension").get(model);
                assertEquals("{ \"x\" : 1e3 }", extension.toString());
                String modelOutput = (String) type.getMethod("writeModel", modelType).invoke(binder, model);
                Object modelAgain = type.getMethod("readModel", String.class).invoke(binder, modelOutput);
                assertEquals(extension.toString(),
                        modelType.getField("extension").get(modelAgain).toString());

                Class<?> creatorType = loader.loadClass("fixture.Binder$Creator");
                String creatorInput = "{\"name\":\"creator\",\"extension\":[1, { \"y\" : 2 }]}";
                Object creator = type.getMethod("readCreator", String.class).invoke(binder, creatorInput);
                assertEquals("[1, { \"y\" : 2 }]", creatorType.getMethod("extension").invoke(creator).toString());
                String creatorOutput = (String) type.getMethod("writeCreator", creatorType)
                        .invoke(binder, creator);
                Object creatorAgain = type.getMethod("readCreator", String.class)
                        .invoke(binder, creatorOutput);
                assertEquals(creatorType.getMethod("extension").invoke(creator).toString(),
                        creatorType.getMethod("extension").invoke(creatorAgain).toString());
            }
        }
    }

    @Test
    void nativeFirstGeneratedBindingPreservesBackendCapabilities() throws Exception {
        for (String backend : new String[]{
                "JACKSON2", "JACKSON3", "GSON", "FASTJSON2", "JSONP", "SIMPLE", "SNAKE"
        }) {
            String options = "backend=org.sjf4j.annotation.Backend." + backend
                    + ("SNAKE".equals(backend) ? ",format=org.sjf4j.annotation.Format.YAML" : "");
            NavigatorTestCompiler.Result result = NavigatorTestCompiler.compile(Map.of(
                    "fixture/Binder.java", """
                    package fixture;
                    import org.sjf4j.binding.WireValue;
                    import org.sjf4j.annotation.binding.*;
                    import org.sjf4j.annotation.Backend;
                    import org.sjf4j.annotation.Format;
                    @CompiledBinder(%s)
                    public interface Binder {
                        @Read WireValue read(String input);
                        @Write String write(WireValue value);
                        class Model { public WireValue extension; }
                        @Read Model readModel(String input);
                        @Write String writeModel(Model value);
                    }
                    """.formatted(options)), CodegenProcessor.class);
            assertTrue(result.success, backend + ": " + result.diagnostics());

            String generated = result.generatedSource("fixture/Binder_Impl.java");
            assertTrue(generated.contains(".readWireValue()"), backend + ": " + generated);
            assertTrue(generated.contains(".writeWireValue("), backend + ": " + generated);

            try (URLClassLoader loader = result.classLoader(getClass().getClassLoader())) {
                Class<?> type = loader.loadClass("fixture.Binder_Impl");
                Object binder = type.getConstructor().newInstance();
                Object wire = loader.loadClass("org.sjf4j.binding.WireValue")
                        .getConstructor(String.class).newInstance("{\"x\":1}");
                boolean writeSupported = !("JSONP".equals(backend) || "SNAKE".equals(backend));
                if (writeSupported) {
                    assertEquals("{\"x\":1}", type.getMethod("write",
                            loader.loadClass("org.sjf4j.binding.WireValue")).invoke(binder, wire), backend);
                } else {
                    InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                            () -> type.getMethod("write", wire.getClass()).invoke(binder, wire), backend);
                    assertInstanceOf(org.sjf4j.exception.BindingException.class, failure.getCause(), backend);
                }

                if ("SIMPLE".equals(backend)) {
                    assertEquals("{\"x\":1}", type.getMethod("read", String.class)
                            .invoke(binder, "{\"x\":1}").toString());
                } else {
                    InvocationTargetException failure = assertThrows(InvocationTargetException.class,
                            () -> type.getMethod("read", String.class).invoke(binder, "{\"x\":1}"), backend);
                    assertInstanceOf(org.sjf4j.exception.BindingException.class, failure.getCause(), backend);
                }
            }
        }
    }
}
