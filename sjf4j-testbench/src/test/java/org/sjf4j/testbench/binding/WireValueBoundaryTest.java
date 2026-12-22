package org.sjf4j.testbench.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.binding.WireValue;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.node.NodeWalker;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WireValueBoundaryTest {

    private static final WireValue WIRE = new WireValue("{ \"opaque\" : [1, true] }");

    @Test
    void wireValueRemainsOutsideObntAndKeepsItsIdentityOnCopy() {
        assertEquals(NodeKind.WIRE_VALUE, NodeKind.of(WIRE));
        assertEquals(JsonType.UNKNOWN, JsonType.of(WIRE));
        assertSame(WIRE, NodeMapper.copy(WIRE));
    }

    @Test
    void shallowContainerCopiesPreserveWireValueReferences() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("wire", WIRE);

        Map<String, Object> copiedMap = NodeMapper.copy(map);
        assertNotSame(map, copiedMap);
        assertSame(WIRE, copiedMap.get("wire"));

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
    }
}
