package org.sjf4j.testbench.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.JsonType;
import org.sjf4j.Sjf4j;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.patch.JsonPatch;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.patch.Patches;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.schema.JsonSchema;
import org.sjf4j.schema.RuntimeValidator;
import org.sjf4j.schema.SchemaPlan;
import org.sjf4j.schema.SchemaRegistry;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class WireValueBoundaryTest {

    private static final WireValue WIRE = new WireValue("{ \"opaque\" : [1, true] }");

    @Test
    void bindingStillWritesWireValueInsideJsonContainers() {
        org.sjf4j.binding.simple.SimpleJsonBinder binder =
                new org.sjf4j.binding.simple.SimpleJsonBinder();
        JsonObject object = new JsonObject();
        object.put("wire", WIRE);
        org.sjf4j.JsonArray array = new org.sjf4j.JsonArray();
        array.add(WIRE);

        assertEquals("{\"wire\":{ \"opaque\" : [1, true] }}", binder.writeNodeAsString(object));
        assertEquals("[{ \"opaque\" : [1, true] }]", binder.writeNodeAsString(array));
    }

    @Test
    void nodeMapperOnlyAllowsWireValueIdentityCopy() {
        assertSame(WIRE, NodeMapper.copy(WIRE));
        Map<String, Object> containingWire = new LinkedHashMap<>();
        containingWire.put("wire", WIRE);
        assertThrows(NodeException.class, () -> NodeMapper.copy(containingWire));
        assertThrows(NodeException.class, () -> NodeMapper.copy(Optional.of(WIRE)));
        assertThrows(NodeException.class, () -> JsonType.of(WIRE));
        assertThrows(NodeException.class, () -> JsonType.of(Optional.of(WIRE)));

        assertThrows(NodeException.class, () -> NodeMapper.toString(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.asString(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toMap(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toJsonArray(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toJsonObject(containingWire, NodeConfig.DEFAULT));
        JsonObject object = new JsonObject();
        object.put("wire", WIRE);
        assertThrows(NodeException.class, object::toMap);
        assertThrows(NodeException.class, object::copy);
        assertThrows(NodeException.class, () -> NodeMapper.toMap(object, NodeConfig.DEFAULT));
        org.sjf4j.JsonArray jsonArray = new org.sjf4j.JsonArray();
        jsonArray.add(WIRE);
        assertThrows(NodeException.class, jsonArray::copy);
        assertThrows(NodeException.class, jsonArray::toList);
        assertThrows(NodeException.class, jsonArray::toArray);
        assertThrows(NodeException.class, jsonArray::toSet);
        ArrayList<Object> array = new ArrayList<>();
        array.add(WIRE);
        assertThrows(NodeException.class, () -> NodeMapper.toJsonArray(array, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toArray(array, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toSet(array, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.toList(new org.sjf4j.JsonArray(array), NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeMapper.convertToRaw(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> Sjf4j.global().deepCopy(WIRE));
    }

    @Test
    void nodeWalkerRejectsWireValueAtRootAndChildAccessBoundaries() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);
        assertThrows(NodeException.class, () -> NodeWalker.getInObject(object, "wire"));
        assertThrows(NodeException.class, () -> NodeWalker.tryGetInObject(object, "wire"));
        assertThrows(NodeException.class, () -> NodeWalker.forEachObject(object, (k, v) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.entrySetInObject(object)
                .iterator().next().getValue());
        assertThrows(NodeException.class, () -> NodeWalker.walk(object, (path, value) -> true));
        assertThrows(NodeException.class, () -> NodeWalker.getInObject(WIRE, "wire"));
        assertThrows(NodeException.class, () -> NodeWalker.getInObject(Optional.of(WIRE), "wire"));

        ArrayList<Object> array = new ArrayList<>();
        array.add(WIRE);
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(array, 0));
        assertThrows(NodeException.class, () -> NodeWalker.iteratorInArray(array).next());
        assertThrows(NodeException.class, () -> NodeWalker.forEachArray(array, (i, v) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(WIRE, 0));
        assertThrows(NodeException.class, () -> NodeWalker.putInObject(new JsonObject(), "wire", WIRE));
        assertThrows(NodeException.class, () -> NodeWalker.addInArray(new ArrayList<>(), WIRE));

        assertThrows(NodeException.class, () -> NodeWalker.putInObject(object, "wire", "replacement"));
        assertSame(WIRE, object.get("wire"));
        assertThrows(NodeException.class, () -> NodeWalker.removeInObject(object, "wire"));
        assertSame(WIRE, object.get("wire"));
        assertThrows(NodeException.class, () -> NodeWalker.computeIfAbsentInObject(
                object, "wire", key -> "replacement"));
        assertThrows(NodeException.class, () -> NodeWalker.computeIfAbsentInObject(
                new LinkedHashMap<String, Object>(), "new", key -> WIRE));

        assertThrows(NodeException.class, () -> NodeWalker.setInArray(array, 0, "replacement"));
        assertSame(WIRE, array.get(0));
        assertThrows(NodeException.class, () -> NodeWalker.removeInArray(array, 0));
        assertSame(WIRE, array.get(0));

        assertThrows(NodeException.class, () -> NodeWalker.equals(WIRE, WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeWalker.hash(WIRE, NodeConfig.DEFAULT));
        assertThrows(NodeException.class, () -> NodeWalker.inspect(WIRE, NodeConfig.DEFAULT));
    }

    @Test
    void jsonPathRejectsWireValueAsRootOrSelectedChild() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);

        assertThrows(NodeException.class, () -> JsonPath.parse("$").getNode(WIRE));
        assertThrows(NodeException.class, () -> JsonPath.parse("$.wire").getNode(object));
        assertThrows(NodeException.class, () -> JsonPath.parse("$.wire").find(object, Object.class));
        assertThrows(NodeException.class, () -> JsonPath.parse("$.wire")._eval(object));
    }

    @Test
    void schemaValidationRejectsWireValueWithoutInspectingItsPayload() {
        SchemaPlan plan = new SchemaRegistry().register(
                URI.create("https://example.test/wire-schema"),
                JsonSchema.fromJson("{\"type\":\"object\",\"properties\":{\"wire\":{\"type\":\"object\"}}}"));

        assertThrows(NodeException.class, () -> plan.validate(WIRE));
        assertThrows(NodeException.class, () -> plan.isValid(WIRE));
        assertThrows(NodeException.class, () -> plan.requireValid(WIRE));

        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);
        assertThrows(NodeException.class, () -> plan.validate(object));
        assertThrows(NodeException.class, () -> new RuntimeValidator().validate(WIRE));
    }

    @Test
    void patchAndDiffOperationsRejectWireValue() {
        JsonPointer root = JsonPointer.parse("");
        PatchOperation operation = new PatchOperation(PatchOperation.STD_ADD, root, WIRE, null);
        assertThrows(NodeException.class, operation::getValue);
        assertThrows(NodeException.class, operation::validate);
        assertThrows(NodeException.class, () -> operation.apply(new JsonObject()));

        JsonPatch patch = new JsonPatch();
        assertThrows(NodeException.class, () -> patch.add(operation));
        assertThrows(NodeException.class, () -> patch.apply(WIRE));
        assertThrows(NodeException.class, () -> patch.copyApply(WIRE));
        assertThrows(NodeException.class, () -> Patches.diff(WIRE, new JsonObject()));
        assertThrows(NodeException.class, () -> Patches.merge(new JsonObject(), WIRE));
        assertThrows(NodeException.class, () -> Patches.mergeIndexed(new JsonObject(), WIRE, true, false));

        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("wire", WIRE);
        assertThrows(NodeException.class, () -> Patches.diff(nested, new JsonObject()));
        assertThrows(NodeException.class, () -> Patches.merge(new JsonObject(), nested));

        JsonPatch removeNested = new JsonPatch();
        removeNested.add(new PatchOperation(PatchOperation.STD_REMOVE,
                JsonPointer.parse("/wire"), null, null));
        assertThrows(NodeException.class, () -> removeNested.apply(nested));
    }
}
