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
        JsonPatch operations = Patches.diff(source, target);
        assertEquals(1, operations.size());
        assertEquals(PatchOperation.STD_REPLACE, ((PatchOperation) operations.getNode(0)).getOp());
        assertSame(target, operations.apply(source));
        assertTrue(Patches.diff(source, Arrays.asList("a", "b")).isEmpty());
        assertTrue(Patches.diff(Collections.emptySet(), Collections.emptyList()).isEmpty());

        Map<String, Object> object = new LinkedHashMap<>();
        object.put("items", new ArrayList<>(Arrays.asList("old")));
        Object replacement = new LinkedHashSet<>(Arrays.asList("new"));
        JsonPatch nested = Patches.diff(object, Collections.singletonMap("items", replacement));
        assertEquals(1, nested.size());
        assertEquals(PatchOperation.STD_REPLACE, ((PatchOperation) nested.getNode(0)).getOp());
        nested.apply(object);
        assertSame(replacement, object.get("items"));
        assertTrue(Nodes.equals(object, Collections.singletonMap("items", replacement)));
        assertEquals(PatchOperation.STD_REPLACE,
                ((PatchOperation) Patches.diff(replacement, Collections.emptyList()).getNode(0)).getOp());
        assertEquals(PatchOperation.STD_REPLACE,
                ((PatchOperation) Patches.diff(Collections.emptyList(), replacement).getNode(0)).getOp());
    }

    @Test
    void indexedMergeRejectsSetsEvenWhenEmptyOrWrapped() {
        List<Object> list = new ArrayList<>(Arrays.asList("original"));
        Object set = Optional.of(Optional.of(Collections.emptySet()));
        assertThrows(NodeException.class, () -> Patches.mergeIndexed(list, set, true, false));
        assertThrows(NodeException.class, () -> Patches.mergeIndexed(set, Collections.emptyList(), true, false));
        assertThrows(NodeException.class, () -> Patches.mergeIndexed(
                new LinkedHashSet<>(Arrays.asList("a")), Arrays.asList("b"), true, false));
        assertEquals(Collections.singletonList("original"), list);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("items", "old");
        assertThrows(NodeException.class, () -> Patches.mergeIndexed(
                root, Collections.singletonMap("items", set), true, false));
        assertEquals("old", root.get("items"));
        Patches.merge(root, Collections.singletonMap("items", set));
        assertSame(set, root.get("items"));
    }
}
