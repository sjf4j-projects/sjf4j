package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;
import org.sjf4j.node.NodeWalker;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PathSupportTest {

    static class TypedMap extends LinkedHashMap<String, List<Optional<Child>>> {}
    public static class Child {
        public String name;
    }

    @Test
    void ensurePreservesGenericChildrenAndExistingOwners() {
        TypedMap map = new TypedMap();
        List<Optional<Child>> children = new ArrayList<>();
        map.put("children", children);
        Object wrapped = Optional.of(Optional.of(map));
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.putAccessInObject(wrapped, wrapped.getClass(), "children", access);
        assertSame(children, PathSupport.ensureChild(wrapped, "children", false, access));
        NodeWalker.putAccessInArray(children, access.type, 0, access);
        Object child = PathSupport.ensureChild(children, 0, true, access);
        assertSame(children.get(0), child);
        assertInstanceOf(Child.class, children.get(0).get());
        NodeWalker.putAccessInArray(children, access.type, 3, access);
        assertThrows(NodeException.class, () -> PathSupport.ensureChild(children, 3, true, access));
    }

    @Test
    void ensureCreatesMissingChildrenOnly() {
        Map<String,Object> root = new LinkedHashMap<>();
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.putAccessInObject(root, root.getClass(), "items", access);
        Object items = PathSupport.ensureChild(root, "items", false, access);
        NodeWalker.putAccessInArray(items, items.getClass(), 0, access);
        Object child = PathSupport.ensureChild(items, 0, true, access);
        assertSame(((List<?>) root.get("items")).get(0), child);
        NodeWalker.putAccessInArray(items, items.getClass(), -1, access);
        assertSame(child, PathSupport.ensureChild(items, -1, true, access));
    }
}
