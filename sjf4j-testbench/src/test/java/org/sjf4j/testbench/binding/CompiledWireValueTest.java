package org.sjf4j.testbench.binding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.annotation.Backend;
import org.sjf4j.annotation.Format;
import org.sjf4j.annotation.binding.CompiledBinder;
import org.sjf4j.annotation.binding.Read;
import org.sjf4j.annotation.binding.Write;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.WireValue;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.exception.BindingException;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration coverage for direct CompiledBinder WireValue handling.
 *
 * Local: ./gradlew :sjf4j-testbench:test --tests '*CompiledWireValueTest'
 */
class CompiledWireValueTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RAW = "{ \"large\" : 12345678901234567890, \"items\" : [true, null] }";

    @Test
    void simpleBackendReadsWireValuesAtRootPojoAndCreatorBoundaries() throws Exception {
        SimpleCompiled binder = CompiledInstances.create(SimpleCompiled.class);

        WireValue root = binder.readWire(RAW);
        assertEquals(RAW, root.toString());
        assertEquals("null", binder.readWire("null").toString());
        assertNull(binder.readNullableWire("null"));

        Model model = binder.readModel("{\"name\":\"model\",\"extension\":" + RAW + "}");
        assertEquals("model", model.name);
        assertEquals(RAW, model.extension.toString());

        Creator creator = binder.readCreator(
                "{\"name\":\"creator\",\"extension\":[1, { \"nested\" : \"raw\" }]}");
        assertEquals("creator", creator.name());
        assertEquals("[1, { \"nested\" : \"raw\" }]", creator.extension().toString());

        assertJsonEquals(RAW, binder.writeWire(root));
        assertJsonEquals("{\"name\":\"model\",\"extension\":" + RAW + "}",
                binder.writeModel(model));
        assertJsonEquals("{\"name\":\"creator\",\"extension\":[1, { \"nested\" : \"raw\" }]}",
                binder.writeCreator(creator));
    }

    @Test
    void compiledWritersPassWireValuesThroughAllSupportingJsonBackends() throws Exception {
        WireValue value = new WireValue(RAW);
        Model model = new Model();
        model.name = "model";
        model.extension = value;
        Creator creator = new Creator("creator", value);

        checkWriter("Simple", CompiledInstances.create(SimpleCompiled.class)::writeWire,
                CompiledInstances.create(SimpleCompiled.class)::writeModel,
                CompiledInstances.create(SimpleCompiled.class)::writeCreator, model, creator);
        checkWriter("Gson", CompiledInstances.create(GsonCompiled.class)::writeWire,
                CompiledInstances.create(GsonCompiled.class)::writeModel,
                CompiledInstances.create(GsonCompiled.class)::writeCreator, model, creator);
        checkWriter("Jackson2", CompiledInstances.create(Jackson2Compiled.class)::writeWire,
                CompiledInstances.create(Jackson2Compiled.class)::writeModel,
                CompiledInstances.create(Jackson2Compiled.class)::writeCreator, model, creator);
        checkWriter("Jackson3", CompiledInstances.create(Jackson3Compiled.class)::writeWire,
                CompiledInstances.create(Jackson3Compiled.class)::writeModel,
                CompiledInstances.create(Jackson3Compiled.class)::writeCreator, model, creator);
        checkWriter("Fastjson2", CompiledInstances.create(Fastjson2Compiled.class)::writeWire,
                CompiledInstances.create(Fastjson2Compiled.class)::writeModel,
                CompiledInstances.create(Fastjson2Compiled.class)::writeCreator, model, creator);
    }

    @Test
    void unsupportedWritersKeepTheBackendFailureContract() throws Exception {
        WireValue value = new WireValue("{\"x\":1}");
        JsonpCompiled jsonp = CompiledInstances.create(JsonpCompiled.class);
        SnakeCompiled snake = CompiledInstances.create(SnakeCompiled.class);

        assertThrows(BindingException.class, () -> jsonp.writeWire(value));
        assertThrows(BindingException.class, () -> jsonp.writeModel(model(value)));
        assertThrows(BindingException.class, () -> snake.writeWire(value));
        assertThrows(BindingException.class, () -> snake.writeModel(model(value)));
    }

    @Test
    void runtimeBackendsRetainTheirExistingWireValueWriterSupport() throws Exception {
        checkRuntimeWriter("Simple", new SimpleJsonBinder());
        checkRuntimeWriter("Gson", new GsonBinder());
        checkRuntimeWriter("Jackson2", new Jackson2Binder());
        checkRuntimeWriter("Jackson3", new Jackson3Binder());
        checkRuntimeWriter("Fastjson2", new Fastjson2Binder());
        assertThrows(BindingException.class, () -> new JsonpBinder().writeNodeAsString(
                new WireValue("{\"x\":1}")));
        assertThrows(BindingException.class, () -> new SnakeBinder().writeNodeAsString(
                new WireValue("{\"x\":1}")));
    }

    private static void checkRuntimeWriter(String name, Binder<?, ?> binder) throws Exception {
        assertJsonEquals("{\"x\":1}", binder.writeNodeAsString(new WireValue("{ \"x\" : 1 }")));
    }

    private static void checkWriter(String name, Writer wire, WriterModel model,
                                    WriterCreator creator, Model value, Creator record) throws Exception {
        assertJsonEquals(RAW, wire.write(new WireValue(RAW)));
        assertJsonEquals("{\"name\":\"model\",\"extension\":" + RAW + "}", model.write(value));
        assertJsonEquals("{\"name\":\"creator\",\"extension\":" + RAW + "}",
                creator.write(record));
    }

    private static Model model(WireValue value) {
        Model model = new Model();
        model.name = "model";
        model.extension = value;
        return model;
    }

    private static void assertJsonEquals(String expected, String actual) throws IOException {
        JsonNode expectedTree = JSON.readTree(expected);
        JsonNode actualTree = JSON.readTree(actual);
        assertEquals(expectedTree, actualTree);
    }

    @FunctionalInterface
    private interface Writer {
        String write(WireValue value) throws IOException;
    }

    @FunctionalInterface
    private interface WriterModel {
        String write(Model value) throws IOException;
    }

    @FunctionalInterface
    private interface WriterCreator {
        String write(Creator value) throws IOException;
    }

    public static class Model {
        public String name;
        public WireValue extension;
    }

    public record Creator(String name, WireValue extension) {}

    @CompiledBinder(backend = Backend.SIMPLE)
    public interface SimpleCompiled {
        @Read WireValue readWire(String input) throws IOException;
        @Read WireValue readNullableWire(String input) throws IOException;
        @Read Model readModel(String input) throws IOException;
        @Read Creator readCreator(String input) throws IOException;
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
        @Write String writeCreator(Creator value) throws IOException;
    }

    @CompiledBinder(backend = Backend.GSON)
    public interface GsonCompiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
        @Write String writeCreator(Creator value) throws IOException;
    }

    @CompiledBinder(backend = Backend.JACKSON2)
    public interface Jackson2Compiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
        @Write String writeCreator(Creator value) throws IOException;
    }

    @CompiledBinder(backend = Backend.JACKSON3)
    public interface Jackson3Compiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
        @Write String writeCreator(Creator value) throws IOException;
    }

    @CompiledBinder(backend = Backend.FASTJSON2)
    public interface Fastjson2Compiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
        @Write String writeCreator(Creator value) throws IOException;
    }

    @CompiledBinder(backend = Backend.JSONP)
    public interface JsonpCompiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
    }

    @CompiledBinder(backend = Backend.SNAKE, format = Format.YAML)
    public interface SnakeCompiled {
        @Write String writeWire(WireValue value) throws IOException;
        @Write String writeModel(Model value) throws IOException;
    }
}
