package org.sjf4j.testbench.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.PatchException;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.patch.PatchOperation;
import org.sjf4j.schema.JsonSchema;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WireValueBoundaryTest {

    private static final WireValue WIRE = new WireValue("{ \"opaque\" : [1, true] }");

    @Test
    void wireValueRemainsOutsideObntAndKeepsItsIdentityOnCopy() {
        NodeKind kind = NodeKind.of(WIRE);
        assertEquals(NodeKind.WIRE_VALUE, kind);
        assertEquals(JsonType.UNKNOWN, JsonType.of(WIRE));
        assertFalse(kind.isValue());
        assertFalse(kind.isContainer());
        assertFalse(kind.isRaw());
        assertSame(WIRE, NodeMapper.copy(WIRE));
    }

    @Test
    void shallowContainerCopiesPreserveWireValueReferences() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("wire", WIRE);

        Map<String, Object> copiedMap = NodeMapper.copy(map);
        assertNotSame(map, copiedMap);
        assertSame(WIRE, copiedMap.get("wire"));

        List<Object> list = new ArrayList<>();
        list.add(WIRE);
        List<Object> copiedList = NodeMapper.copy(list);
        assertNotSame(list, copiedList);
        assertSame(WIRE, copiedList.get(0));

        JsonObject object = new JsonObject();
        object.put("wire", WIRE);
        assertSame(WIRE, object.toMap().get("wire"));
        assertSame(WIRE, object.copy().getNode("wire"));

        JsonArray array = new JsonArray();
        array.add(WIRE);
        assertSame(WIRE, array.toList().get(0));
        assertSame(WIRE, array.copy().getNode(0));
    }

    @Test
    void nodeWalkerTraversesWireValueAsAnOpaqueChild() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);
        Object[] objectValue = new Object[1];
        NodeWalker.forEachObject(object, (key, value) -> objectValue[0] = value);
        assertSame(WIRE, objectValue[0]);

        JsonArray array = new JsonArray();
        array.add(WIRE);
        Object[] arrayValue = new Object[1];
        NodeWalker.forEachArray(array, (index, value) -> arrayValue[0] = value);
        assertSame(WIRE, arrayValue[0]);

        assertThrows(NodeException.class, () -> NodeWalker.forEachObject(WIRE, (key, value) -> {}));
        assertThrows(NodeException.class, () -> NodeWalker.forEachArray(WIRE, (index, value) -> {}));
    }

    @Test
    void pathTreatsWireValueAsAnOpaqueLeaf() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);

        assertSame(WIRE, JsonPath.parse("$.wire").getNode(object));
        assertThrows(NodeException.class,
                () -> JsonPath.parse("$.wire.opaque").getNode(object));
    }

    @Test
    void schemaUsesTheExistingUnknownShapeSemantics() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);

        assertFalse(JsonSchema.fromJson("{\"type\":\"object\"}")
                .formulate().isValid(WIRE));
        assertFalse(JsonSchema.fromJson(
                "{\"type\":\"object\",\"properties\":{\"wire\":{\"type\":\"object\"}}}")
                .formulate().isValid(object));
    }

    @Test
    void patchCanReplaceOpaqueChildButCannotTraverseInsideIt() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("wire", WIRE);

        assertThrows(PatchException.class,
                () -> new PatchOperation("add", JsonPointer.parse("/wire/opaque"),
                        true, null).apply(object));

        Object result = new PatchOperation("replace", JsonPointer.parse("/wire"),
                "replacement", null).apply(object);
        assertSame(object, result);
        assertEquals("replacement", object.get("wire"));
    }
}
