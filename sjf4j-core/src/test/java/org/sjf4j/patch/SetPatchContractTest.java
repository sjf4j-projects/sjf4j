package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.Nodes;
import org.sjf4j.exception.NodeException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SetPatchContractTest {
    @Test
    void diffReplacesSetAsAWhole() {
        Object source = Optional.of(new LinkedHashSet<>(Arrays.asList("a", "b")));
        Object target = Optional.of(Optional.of(new LinkedHashSet<>(Arrays.asList("b", "a"))));
        List<PatchOperation> operations = Patches.diff(source, target);
        assertEquals(1, operations.size());
        assertEquals(PatchOperation.STD_REPLACE, operations.get(0).getOp());
        assertSame(target, operations.get(0).apply(source));
        assertTrue(Patches.diff(source, Arrays.asList("a", "b")).isEmpty());
        assertTrue(Patches.diff(Collections.emptySet(), Collections.emptyList()).isEmpty());

        Map<String, Object> object = new LinkedHashMap<>();
        object.put("items", new ArrayList<>(Arrays.asList("old")));
        Object replacement = new LinkedHashSet<>(Arrays.asList("new"));
        List<PatchOperation> nested = Patches.diff(object, Collections.singletonMap("items", replacement));
        assertEquals(1, nested.size());
        assertEquals(PatchOperation.STD_REPLACE, nested.get(0).getOp());
        nested.get(0).apply(object);
        assertSame(replacement, object.get("items"));
        assertTrue(Nodes.equals(object, Collections.singletonMap("items", replacement)));
        assertEquals(PatchOperation.STD_REPLACE,
                Patches.diff(replacement, Collections.emptyList()).get(0).getOp());
        assertEquals(PatchOperation.STD_REPLACE,
                Patches.diff(Collections.emptyList(), replacement).get(0).getOp());
    }

    @Test
    void indexedMergeRejectsSetsEvenWhenEmptyOrWrapped() {
        List<Object> list = new ArrayList<>(Arrays.asList("original"));
        Object set = Optional.of(Optional.of(Collections.emptySet()));
        assertThrows(NodeException.class, () -> Patches.indexedMerge(list, set, true, false));
        assertThrows(NodeException.class, () -> Patches.indexedMerge(set, Collections.emptyList(), true, false));
        assertThrows(NodeException.class, () -> Patches.indexedMerge(
                new LinkedHashSet<>(Arrays.asList("a")), Arrays.asList("b"), true, false));
        assertEquals(Collections.singletonList("original"), list);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("items", "old");
        assertThrows(NodeException.class, () -> Patches.indexedMerge(
                root, Collections.singletonMap("items", set), true, false));
        assertEquals("old", root.get("items"));
        Patches.mergePatch(root, Collections.singletonMap("items", set));
        assertSame(set, root.get("items"));
    }
}
