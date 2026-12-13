package org.sjf4j.testbench.mapping;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jakarta.json.Json;
import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.Nodes;
import org.sjf4j.exception.BindingException;
import org.sjf4j.external.ExternalNode;
import org.sjf4j.backend.gson.external.GsonNode;
import org.sjf4j.backend.jsonp.external.JsonpNode;
import java.io.StringReader;
import java.util.function.Function;
import org.sjf4j.node.NodeMapper;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NodeMapperExternalInteroperabilityTest {
    @Test
    void externalAdapterEqualityAndHashContracts() {
        verifyAdapter(new GsonNode(), JsonParser::parseString);
        verifyAdapter(new JsonpNode(), text -> {
            try (jakarta.json.JsonReader reader = Json.createReader(new StringReader(text))) {
                return reader.readValue();
            }
        });
    }

    private static <N, C> void verifyAdapter(ExternalNode<N, C> adapter, Function<String, N> read) {
        NodeConfig config = NodeConfig.DEFAULT;
        String[][] equivalent = {
                {"null", "null"}, {"1", "1.0"}, {"-0.0", "0"},
                {"true", "true"}, {"\"x\"", "\"x\""},
                {"[1,null]", "[1.0,null]"},
                {"{\"a\":1,\"b\":null}", "{\"b\":null,\"a\":1.0}"},
                {"{\"flag\":false,\"deep\":{\"items\":[{\"n\":1,\"nil\":null},[true,\"x\"]],\"zero\":-0.0}}",
                        "{\"deep\":{\"zero\":0,\"items\":[{\"nil\":null,\"n\":1.00},[true,\"x\"]]},\"flag\":false}"}
        };
        for (String[] pair : equivalent) {
            N left = read.apply(pair[0]);
            N right = read.apply(pair[1]);
            assertTrue(adapter.equals(left, left, config));
            assertTrue(adapter.equals(left, right, config));
            assertTrue(adapter.equals(right, left, config));
            assertEquals(adapter.hash(left, config), adapter.hash(right, config));
            assertEquals(Nodes.hash(left), adapter.hash(left, config));
        }
        String[][] unequal = {
                {"1", "true"}, {"1", "2"}, {"true", "false"}, {"\"x\"", "\"y\""},
                {"[1]", "[]"}, {"[1,2]", "[2,1]"},
                {"{\"a\":1}", "{}"}, {"{\"a\":null}", "{\"b\":null}"},
                {"{\"a\":1}", "{\"a\":2}"},
                {"{\"deep\":{\"items\":[{\"n\":1},[true,\"x\"]]}}",
                        "{\"deep\":{\"items\":[[true,\"x\"],{\"n\":1}]}}"}
        };
        for (String[] pair : unequal) {
            N left = read.apply(pair[0]);
            N right = read.apply(pair[1]);
            assertFalse(adapter.equals(left, right, config));
            assertFalse(adapter.equals(right, left, config));
        }
    }

    @Test
    void equalityAndHashAgreeAcrossExternalRepresentations() throws Exception {
        Object j2 = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree("{\"n\":1,\"items\":[true,null,\"x\"],"
                        + "\"deep\":{\"items\":[{\"n\":1,\"nil\":null},[true,\"x\"]],\"zero\":-0.0}}");
        Object j3 = new tools.jackson.databind.ObjectMapper()
                .readTree("{\"deep\":{\"zero\":0,\"items\":[{\"nil\":null,\"n\":1.0},[true,\"x\"]]},"
                        + "\"items\":[true,null,\"x\"],\"n\":1.0}");
        Object gson = JsonParser.parseString("{\"n\":1.00,\"items\":[true,null,\"x\"],"
                + "\"deep\":{\"items\":[{\"n\":1.00,\"nil\":null},[true,\"x\"]],\"zero\":0.0}}");
        Object jsonp = Json.createObjectBuilder()
                .add("n", new BigDecimal("1.000"))
                .add("items", Json.createArrayBuilder().add(true).addNull().add("x"))
                .add("deep", Json.createObjectBuilder()
                        .add("zero", new BigDecimal("0.000"))
                        .add("items", Json.createArrayBuilder()
                                .add(Json.createObjectBuilder().add("nil", jakarta.json.JsonValue.NULL)
                                        .add("n", new BigDecimal("1.00")))
                                .add(Json.createArrayBuilder().add(true).add("x"))))
                .build();
        Map<String, Object> raw = new java.util.LinkedHashMap<>();
        raw.put("n", 1L);
        raw.put("items", Arrays.asList(true, null, "x"));
        Map<String, Object> deep = new java.util.LinkedHashMap<>();
        Map<String, Object> deepObject = new java.util.LinkedHashMap<>();
        deepObject.put("n", 1L);
        deepObject.put("nil", null);
        deep.put("items", Arrays.asList(deepObject, Arrays.asList(true, "x")));
        deep.put("zero", -0.0d);
        raw.put("deep", deep);
        Object[] values = {j2, j3, gson, jsonp, raw};
        for (Object left : values) {
            for (Object right : values) {
                assertTrue(Nodes.equals(left, right),
                        () -> left.getClass().getName() + " vs " + right.getClass().getName());
                assertEquals(Nodes.hash(left), Nodes.hash(right));
            }
        }
    }

    @Test
    void convertsGsonToJackson2And3WithoutIntermediateTrees() {
        JsonObject gson = JsonParser.parseString(
                "{\"amount\":0.00120,\"items\":[true,null,\"x\"]}").getAsJsonObject();

        com.fasterxml.jackson.databind.JsonNode j2 = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(gson, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        tools.jackson.databind.JsonNode j3 = (tools.jackson.databind.JsonNode)
                NodeMapper.convert(gson, tools.jackson.databind.JsonNode.class, false, NodeConfig.DEFAULT);

        assertEquals(0, j2.get("amount").decimalValue().compareTo(new BigDecimal("0.00120")));
        assertEquals(0, j3.get("amount").decimalValue().compareTo(new BigDecimal("0.00120")));
        assertTrue(j2.get("items").get(1).isNull());
        assertTrue(j3.get("items").get(1).isNull());

        JsonElement gsonAgain = (JsonElement) NodeMapper.convert(j2, JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals(0, new BigDecimal("0.00120").compareTo(
                new BigDecimal(gsonAgain.getAsJsonObject().get("amount").getAsString())));
        assertEquals(gson.getAsJsonArray("items"), gsonAgain.getAsJsonObject().getAsJsonArray("items"));
    }

    @Test
    void convertsFromJsonpAcrossJacksonAndGsonButRejectsContainerCreation() {
        jakarta.json.JsonObject jsonp = Json.createObjectBuilder()
                .add("amount", new BigDecimal("0.00120"))
                .add("items", Json.createArrayBuilder().add("x").addNull())
                .build();

        com.fasterxml.jackson.databind.JsonNode j2 = (com.fasterxml.jackson.databind.JsonNode)
                NodeMapper.convert(jsonp, com.fasterxml.jackson.databind.JsonNode.class,
                        false, NodeConfig.DEFAULT);
        assertEquals(0, j2.get("amount").decimalValue().compareTo(new BigDecimal("0.00120")));
        assertEquals("x", j2.get("items").get(0).textValue());

        Map<?, ?> raw = (Map<?, ?>) NodeMapper.convertToRaw(jsonp, NodeConfig.DEFAULT);
        assertEquals(Arrays.asList("x", null), raw.get("items"));
        assertThrows(BindingException.class, () ->
                NodeMapper.convert(j2, jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));

        JsonElement gson = (JsonElement) NodeMapper.convert(jsonp, JsonElement.class, false, NodeConfig.DEFAULT);
        assertEquals("x", gson.getAsJsonObject().getAsJsonArray("items").get(0).getAsString());
        assertTrue(gson.getAsJsonObject().getAsJsonArray("items").get(1).isJsonNull());
        assertThrows(BindingException.class, () ->
                NodeMapper.convert(gson, jakarta.json.JsonValue.class, false, NodeConfig.DEFAULT));
    }
}
