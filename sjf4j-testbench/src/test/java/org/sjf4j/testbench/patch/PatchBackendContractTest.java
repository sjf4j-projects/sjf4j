package org.sjf4j.testbench.patch;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.sjf4j.JsonObject;
import org.sjf4j.Nodes;
import org.sjf4j.Sjf4j;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.BinderProvider;
import org.sjf4j.binding.Format;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.NodeConfig;
import org.sjf4j.exception.PatchException;
import org.sjf4j.patch.DiffStrategy;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.patch.Patches;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class PatchBackendContractTest {

    static Stream<Arguments> backends() {
        return Stream.of(
                backend("Jackson2", Jackson2Binder::new),
                backend("Jackson3", Jackson3Binder::new),
                backend("Fastjson2", Fastjson2Binder::new),
                backend("Gson", GsonBinder::new),
                backend("JSON-P", JsonpBinder::new),
                backend("Simple", SimpleJsonBinder::new));
    }

    private static Arguments backend(String name, Function<NodeConfig, ? extends Binder<?, ?>> factory) {
        Sjf4j sjf4j = Sjf4j.builder()
                .jsonProvider(BinderProvider.of(Format.JSON, 0, factory))
                .includeNulls(true)
                .build();
        return Arguments.of(name, sjf4j);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void requiredValueDistinguishesMissingFromNull(String name, Sjf4j sjf4j) {
        for (String op : List.of("add", "replace", "test", "ensurePut")) {
            String head = "[{\"op\":\"" + op + "\",\"path\":\"/x\"";
            JsonPatch missing = sjf4j.fromJson(head + "}]", JsonPatch.class);
            PatchOperation operation = (PatchOperation) missing.getNode(0);
            assertThrows(PatchException.class, operation::getValue, op);
            assertThrows(PatchException.class, missing::validate, op);
            assertThrows(PatchException.class, () -> missing.apply(JsonObject.of("x", null)), op);
            assertThrows(PatchException.class, () -> missing.copyApply(JsonObject.of("x", null)), op);

            for (String json : List.of(head + ",\"value\":null}]",
                    "[{\"value\":null,\"path\":\"/x\",\"op\":\"" + op + "\"}]")) {
                JsonPatch explicit = sjf4j.fromJson(json, JsonPatch.class);
                explicit.validate();
                assertNull(((PatchOperation) explicit.getNode(0)).getValue());
                String serialized = sjf4j.toJsonString(explicit);
                JsonPatch roundTrip = sjf4j.fromJson(serialized, JsonPatch.class);
                roundTrip.validate();
                JsonObject source = JsonObject.of("x", null);
                assertTrue(Nodes.equals(source, roundTrip.copyApply(source)), op);
                assertSame(source, roundTrip.apply(source));
                assertTrue(source.containsKey("x"));
                assertNull(source.getNode("x"));
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void structuralValidationAndIgnoredFields(String name, Sjf4j sjf4j) {
        for (String json : List.of(
                "[{\"op\":\"copy\",\"path\":\"/x\"}]",
                "[{\"op\":\"move\",\"path\":\"/x/y\",\"from\":\"/x\"}]",
                "[{\"op\":\"unknown-patch-backend-test\",\"path\":\"\"}]")) {
            JsonPatch bound = sjf4j.fromJson(json, JsonPatch.class);
            assertThrows(PatchException.class, bound::validate, json);
        }
        for (String json : List.of(
                "[{\"op\":\"add\",\"op\":\"remove\",\"path\":\"/x\",\"value\":1}]",
                "[{\"op\":\"add\",\"path\":\"/x\",\"path\":\"/y\",\"value\":1}]",
                "[{\"op\":\"add\",\"path\":\"/x\",\"value\":null,\"value\":1}]")) {
            assertThrows(RuntimeException.class, () -> {
                JsonPatch patch = sjf4j.fromJson(json, JsonPatch.class);
                patch.validate();
            }, json);
        }

        JsonPatch patch = sjf4j.fromJson("""
                [{"value":{"unused":true},"from":{"unused":true},"path":"/x","op":"remove"},
                 {"from":{"unused":true},"op":"add","path":"/x","value":null},
                 {"value":{"unused":true},"path":"/copy","op":"copy","from":"/x"}]
                """, JsonPatch.class);
        patch.validate();
        assertNull(((PatchOperation) patch.getNode(0)).getValue());
        assertNull(((PatchOperation) patch.getNode(0)).getFrom());
        assertNull(((PatchOperation) patch.getNode(1)).getFrom());
        assertNull(((PatchOperation) patch.getNode(2)).getValue());

        JsonPatch roundTrip = sjf4j.fromJson(sjf4j.toJsonString(patch), JsonPatch.class);
        roundTrip.validate();
        Object source = sjf4j.fromJson("{\"x\":1}");
        Object expected = sjf4j.fromJson("{\"x\":null,\"copy\":null}");
        assertTrue(Nodes.equals(expected, roundTrip.copyApply(source)));
        assertTrue(Nodes.equals(sjf4j.fromJson("{\"x\":1}"), source));
        assertTrue(Nodes.equals(expected, roundTrip.apply(source)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("backends")
    void diffRoundTripAndMergePatch(String name, Sjf4j sjf4j) {
        Object source = sjf4j.fromJson("{\"items\":[1,2,3],\"nil\":null,\"old\":true}");
        Object expected = sjf4j.fromJson("{\"items\":[0,1,3,4],\"nil\":null,\"new\":{\"x\":2}}");
        Object original = sjf4j.deepCopy(source);
        for (DiffStrategy strategy : DiffStrategy.values()) {
            JsonPatch diff = Patches.diff(source, expected, strategy);
            JsonPatch roundTrip = sjf4j.fromJson(sjf4j.toJsonString(diff), JsonPatch.class);
            roundTrip.validate();
            assertTrue(Nodes.equals(expected, roundTrip.copyApply(source)), strategy.name());
            assertTrue(Nodes.equals(original, source));
            assertTrue(Nodes.equals(expected, roundTrip.apply(sjf4j.deepCopy(source))));
        }

        Object merge = sjf4j.fromJson("{\"old\":null,\"items\":[4],\"nil\":2}");
        Object result = Patches.merge(sjf4j.deepCopy(source), merge);
        assertTrue(Nodes.equals(sjf4j.fromJson("{\"items\":[4],\"nil\":2}"), result));
    }
}
