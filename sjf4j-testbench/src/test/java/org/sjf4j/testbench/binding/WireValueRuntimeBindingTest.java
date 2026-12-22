package org.sjf4j.testbench.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.WireValue;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.exception.BindingException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** Verifies runtime binding delegates unsupported wire operations to the backend. */
class WireValueRuntimeBindingTest {

    @Test
    void unsupportedBackendsRejectWireValueReadsAndWrites() {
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
            assertThrows(BindingException.class,
                    () -> binder.writeNodeAsString(new WireValue("null")),
                    binder.getClass().getName() + " write");
        }
    }
}
