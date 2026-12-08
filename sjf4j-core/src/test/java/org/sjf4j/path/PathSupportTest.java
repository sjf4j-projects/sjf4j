package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PathSupportTest {

    @Test
    void existingReadsPreserveStoredRepresentations() {
        Map<String, Object> map = new LinkedHashMap<>();
        Optional<String> value = Optional.of("value");
        map.put("value", value);
        map.put("empty", Optional.empty());
        assertSame(value, NodeWalker.getExistingInObject(Optional.of(Optional.of(map)), "value"));
        assertNull(NodeWalker.getExistingInObject(map, "empty"));
        assertNull(NodeWalker.getExistingInObject(map, "missing"));
        assertThrows(NodeException.class, () -> NodeWalker.getExistingInObject(null, "value"));

        JsonObject object = new JsonObject();
        object.put("value", value);
        assertSame(value, NodeWalker.getExistingInObject(object, "value"));
        JsonArray array = new JsonArray();
        array.add(value);
        assertSame(value, NodeWalker.getExistingInArray(array, -1));
        assertSame(value, NodeWalker.getExistingInArray(Optional.of(List.of(value)), -1));
        assertEquals(3, NodeWalker.getExistingInArray(new int[]{3}, 0));
        assertNull(NodeWalker.getExistingInArray(List.of(value), 1));
        assertNull(NodeWalker.getExistingInArray(new int[0], 0));
        assertThrows(NodeException.class, () -> NodeWalker.getExistingInArray(Set.of(value), 0));
        assertThrows(NodeException.class, () -> NodeWalker.getExistingInArray(Optional.empty(), 0));
    }

    static class TypedMap extends LinkedHashMap<String, List<Optional<Child>>> {}
    public static class Child {
        public String name;
    }

    @Test
    void coldContinuationPreservesGenericTypesAndExistingOwners() {
        TypedMap map = new TypedMap();
        List<Optional<Child>> children = new ArrayList<>();
        map.put("children", children);
        Object wrapped = Optional.of(Optional.of(map));
        Object child = PathSupport.ensurePath(new Object[]{wrapped, children},
                new Object[]{"children", 0}, 1, true);
        assertSame(children.get(0), child);
        assertInstanceOf(Child.class, children.get(0).get());
        assertThrows(NodeException.class, () -> PathSupport.ensurePath(
                new Object[]{wrapped, children}, new Object[]{"children", 3}, 1, true));
    }

    @Test
    void coldContinuationCreatesOnlyMissingSuffix() {
        Map<String,Object> root = new LinkedHashMap<>();
        Object child = PathSupport.ensurePath(new Object[]{root, null},
                new Object[]{"items", PathSupport.APPEND}, 0, true);
        assertSame(((List<?>) root.get("items")).get(0), child);
        Object appended = PathSupport.ensurePath(new Object[]{root, root.get("items")},
                new Object[]{"items", PathSupport.APPEND}, 1, true);
        assertSame(((List<?>) root.get("items")).get(1), appended);
        assertThrows(NodeException.class, () -> PathSupport.ensurePath(
                new Object[]{Set.of()}, new Object[]{0}, 0, true));
    }
}
