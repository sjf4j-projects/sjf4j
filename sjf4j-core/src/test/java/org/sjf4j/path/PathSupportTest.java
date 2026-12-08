package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.exception.NodeException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PathSupportTest {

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
