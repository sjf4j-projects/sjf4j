package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class EnsurePathTest {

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
        JsonPath path = JsonPath.parse("$.children[0].name");
        path.ensurePut(wrapped, "first");
        Child child = children.get(0).get();
        assertEquals("first", child.name);
        path.ensurePut(wrapped, "second");
        assertSame(child, children.get(0).get());
        assertEquals("second", child.name);
        assertThrows(NodeException.class,
                () -> JsonPath.parse("$.children[3].name").ensurePut(wrapped, "invalid"));
    }

    @Test
    void ensureCreatesMissingChildrenOnly() {
        Map<String,Object> root = new LinkedHashMap<>();
        JsonPath.parse("$.items[0].name").ensurePut(root, "first");
        Object child = ((List<?>) root.get("items")).get(0);
        JsonPath.parse("$.items[-1].name").ensurePut(root, "second");
        assertSame(child, ((List<?>) root.get("items")).get(0));
        assertEquals("second", ((Map<?,?>) child).get("name"));
        JsonPath.parse("$.items[+].name").ensurePut(root, "third");
        assertEquals(2, ((List<?>) root.get("items")).size());
    }
}
