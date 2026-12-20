package org.sjf4j.testbench.binding.runtime;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.exception.BindingException;
import org.sjf4j.node.NodeMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PropertyPolicyBackendTest {
    public static class Model {
        public String name;
        public Model child;
        public int count;
        public Map<String, Object> map;
        public List<String> list;
    }

    public static class Open extends JsonObject {
        public String name;
    }

    public record Created(String name) {}

    private static Binder<?, ?>[] backends(NodeConfig config) {
        return new Binder<?, ?>[]{
                new Jackson2Binder(config), new Jackson3Binder(config), new SimpleJsonBinder(config),
                new GsonBinder(config), new JsonpBinder(config), new SnakeBinder(config), new Fastjson2Binder(config)
        };
    }

    @Test
    void strictReadPoliciesAcrossBackends() {
        NodeConfig strict = new NodeConfig(true, false, false, false);
        for (Binder<?, ?> binder : backends(strict)) {
            assertNotNull(binder.readNode("{}", Model.class));
            assertNull(binder.readNode("null", Model.class));
            Model model = (Model) binder.readNode("{\"name\":\"x\",\"child\":{},\"map\":{\"other\":null},\"list\":[null]}", Model.class);
            assertEquals("x", model.name);
            assertTrue(model.map.containsKey("other"));
            assertNull(model.list.get(0));
            for (String invalid : new String[]{"{\"other\":1}", "{\"name\":null}", "{\"count\":null}",
                    "{\"child\":{\"other\":1}}", "{\"child\":{\"name\":null}}"}) {
                assertThrows(BindingException.class, () -> binder.readNode(invalid, Model.class),
                        binder.getClass().getSimpleName() + ": " + invalid);
            }
            Open open = (Open) binder.readNode("{\"other\":null}", Open.class);
            assertTrue(open.containsKey("other"));
            assertThrows(BindingException.class, () -> binder.readNode("{\"name\":null}", Open.class));
            assertEquals(new Created("x"), binder.readNode("{\"name\":\"x\"}", Created.class));
            assertThrows(BindingException.class, () -> binder.readNode("{\"name\":null}", Created.class));
            assertThrows(BindingException.class, () -> binder.readNode("{\"extra\":1}", Created.class));
        }
        for (Binder<?, ?> binder : backends(NodeConfig.DEFAULT)) {
            assertNotNull(binder.readNode("{\"name\":null,\"other\":1}", Model.class));
        }
    }

    @Test
    void policiesAreIndependentAndApplyToConversion() {
        NodeConfig known = new NodeConfig(true, false, false, true);
        NodeConfig nonNull = new NodeConfig(true, false, true, false);
        assertThrows(BindingException.class,
                () -> NodeMapper.convert(Map.of("extra", 1), Model.class, false, known));
        assertNotNull(NodeMapper.convert(Map.of("extra", 1), Model.class, false, nonNull));
        Map<String, Object> raw = new java.util.LinkedHashMap<>();
        raw.put("name", null);
        assertNotNull(NodeMapper.convert(raw, Model.class, false, known));
        assertThrows(BindingException.class, () -> NodeMapper.convert(raw, Model.class, false, nonNull));
    }
}
