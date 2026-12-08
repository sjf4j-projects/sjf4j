package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.util.Types;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PathSupportTest {

    @Test
    void ensureReadsPreserveStoredRepresentationsAndDeferCreation() {
        Map<String, Object> map = new LinkedHashMap<>();
        Optional<String> value = Optional.of("value");
        map.put("value", value);
        map.put("empty", Optional.empty());
        assertSame(value, PathSupport.readEnsureInObject(Optional.of(Optional.of(map)), "value"));
        assertNull(PathSupport.readEnsureInObject(map, "empty"));
        assertNull(PathSupport.readEnsureInObject(map, "missing"));
        assertNull(PathSupport.readEnsureInObject(null, "value"));

        JsonObject object = new JsonObject();
        object.put("value", value);
        assertSame(value, PathSupport.readEnsureInObject(object, "value"));
        JsonArray array = new JsonArray();
        array.add(value);
        assertSame(value, PathSupport.readEnsureInArray(array, -1));
        assertSame(value, PathSupport.readEnsureInArray(Optional.of(List.of(value)), -1));
        assertEquals(3, PathSupport.readEnsureInArray(new int[]{3}, 0));
        assertNull(PathSupport.readEnsureInArray(List.of(value), 1));
        assertNull(PathSupport.readEnsureInArray(new int[0], 0));
        assertNull(PathSupport.readEnsureInArray(Set.of(value), 0));
        assertNull(PathSupport.readEnsureInArray(Optional.empty(), 0));
    }

    static class TypedMap extends LinkedHashMap<String, List<Optional<Child>>> {}
    public static class Child {
        public String name;
    }

    @Test
    void deferredTypesPreserveNestedOptionalAndGenericChildren() {
        TypedMap map = new TypedMap();
        List<Optional<Child>> children = new ArrayList<>();
        map.put("children", children);
        Type listType = PathSupport.ensureChildType(Optional.of(Optional.of(map)), Object.class, false);
        assertEquals(List.class, Types.rawClazz(listType));
        NodeWalker.Access access = PathSupport.ensureInArray(children, listType, 0, true, null);
        assertSame(children.get(0), access.node);
        assertInstanceOf(Child.class, children.get(0).get());
        Type arrayType = PathSupport.ensureChildType(new Child[0], Child[].class, true);
        assertEquals(Child.class, arrayType);
        assertEquals(Object.class, PathSupport.ensureChildType(new JsonArray(), Object.class, true));
        assertEquals(Object.class, PathSupport.ensureChildType(new JsonObject(), Object.class, false));
        assertThrows(NodeException.class, () -> PathSupport.ensureInArray(children, listType, 3, true, access));
        assertThrows(NodeException.class, () -> PathSupport.ensureInObject(Optional.empty(), Object.class, "x", true, null));
        assertThrows(NodeException.class, () -> PathSupport.ensureInArray(Optional.empty(), Object.class, 0, true, null));
    }

    @Test
    void coldEnsureReusesHolderAndCreatesNativeContainer() {
        Map<String,Object> root = new LinkedHashMap<>();
        NodeWalker.Access access = PathSupport.ensureInObject(root, Object.class, "items", false, null);
        assertSame(root.get("items"), access.node);
        Object items = access.node;
        assertSame(access, PathSupport.ensureInArray(items, Object.class, null, true, access));
        assertSame(((List<?>) items).get(0), access.node);
        assertSame(access, PathSupport.ensureInArray(items, Object.class, 0, true, access));
        assertSame(((List<?>) items).get(0), access.node);
        assertThrows(NodeException.class, () -> PathSupport.ensureInArray(Set.of(), Object.class, 0, true, null));
    }
}
