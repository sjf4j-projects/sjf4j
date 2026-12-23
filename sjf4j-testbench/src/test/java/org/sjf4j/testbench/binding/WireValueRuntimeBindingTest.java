package org.sjf4j.testbench.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.Sjf4j;
import org.sjf4j.TypeReference;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.WireValue;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.binding.simple.SimpleJsonBinderProvider;
import org.sjf4j.exception.BindingException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Verifies runtime WireValue binding follows each backend's native capabilities. */
class WireValueRuntimeBindingTest {

    @Test
    void nonSimpleBackendsRejectWireValueReads() {
        List<Binder<?, ?>> binders = List.of(
                new Jackson2Binder(NodeConfig.DEFAULT),
                new Jackson3Binder(NodeConfig.DEFAULT),
                new GsonBinder(NodeConfig.DEFAULT),
                new Fastjson2Binder(NodeConfig.DEFAULT),
                new JsonpBinder(NodeConfig.DEFAULT),
                new SnakeBinder(NodeConfig.DEFAULT)
        );

        for (Binder<?, ?> binder : binders) {
            assertThrows(BindingException.class,
                    () -> binder.readNode("null", WireValue.class),
                    binder.getClass().getName() + " read");
        }
    }

    @Test
    void backendsWithNativeRawWritingSupportWireValueWrites() {
        String wire = "{ \"number\":12345678901234567890, \"items\":[true,null] }";
        List<Binder<?, ?>> binders = List.of(
                new Jackson2Binder(NodeConfig.DEFAULT),
                new Jackson3Binder(NodeConfig.DEFAULT),
                new GsonBinder(NodeConfig.DEFAULT),
                new Fastjson2Binder(NodeConfig.DEFAULT)
        );

        for (Binder<?, ?> binder : binders) {
            assertEquals(wire, binder.writeNodeAsString(new WireValue(wire)),
                    binder.getClass().getName() + " write");
        }
    }

    @Test
    void backendsWithoutNativeRawWritingRejectWireValueWrites() {
        List<Binder<?, ?>> binders = List.of(
                new JsonpBinder(NodeConfig.DEFAULT),
                new SnakeBinder(NodeConfig.DEFAULT)
        );

        for (Binder<?, ?> binder : binders) {
            assertThrows(BindingException.class,
                    () -> binder.writeNodeAsString(new WireValue("null")),
                    binder.getClass().getName() + " write");
        }
    }

    @Test
    void roundtripWireValue() {
        Sjf4j sjf = Sjf4j.builder().jsonProvider(new SimpleJsonBinderProvider()).build();

        String json = "{\"kaka\":{ \"number\":12345678901234567890, \"items\": [true,null] }}";
        Map<String, WireValue> map = sjf.fromJson(json, new TypeReference<>() {});
//        System.out.println(Nodes.inspect(map));

        String json2 = sjf.toJsonString(map);
//        System.out.println(json2);
        assertEquals("{\"kaka\":{ \"number\":12345678901234567890, \"items\": [true,null] }}", json2);
    }
}
