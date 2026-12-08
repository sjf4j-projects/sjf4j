package org.sjf4j.path;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.annotation.node.NodeProperty;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeAccessBoundaryTest {
    public static final class NumericMember {
        @NodeProperty("0")
        public Object zero;
    }

    @Test
    void numericPointerReusesPojoMetadataAndPreservesPresence() {
        NumericMember owner = new NumericMember();
        Object root = Optional.of(Optional.of(owner));
        JsonPointer pointer = JsonPointer.parse("/0");
        assertTrue(pointer.contains(root));
        assertNull(pointer.getNode(root));
        assertEquals(Collections.singletonList(null), pointer.find(root, Object.class));
        Optional<String> value = Optional.of("stored");
        owner.zero = value;
        assertSame(value, pointer.getNode(root));
        assertSame(value, JsonPath.parse("$['0']").getNode(root));
        assertFalse(JsonPointer.parse("/1").contains(root));
        assertNull(JsonPointer.parse("/1").getNode(root));
    }

    @Test
    void firstAndLastRequireIndexedArrays() {
        JsonPath first = JsonPath.parse("$.first()");
        JsonPath last = JsonPath.parse("$.last()");
        Set<Object> set = new LinkedHashSet<>(Arrays.asList("a", "b"));
        for (Object value : Arrays.asList(set, Collections.emptySet(),
                Optional.of(Optional.of(set)), Optional.of(Collections.emptySet()),
                Collections.emptyList(), Optional.empty(), "scalar")) {
            assertNull(first.eval(value));
            assertNull(last.eval(value));
        }
        Optional<String> stored = Optional.of("stored");
        Object list = Optional.of(Arrays.asList(stored, "last"));
        assertSame(stored, first.eval(list));
        assertEquals("last", last.eval(list));
        assertEquals(Integer.valueOf(1), first.eval(new int[]{1, 2}, Object.class));
        assertEquals(Integer.valueOf(2), last.eval(JsonArray.of(1, 2), Object.class));
        assertNull(first.eval(Arrays.asList(null, "last")));
        assertNull(last.eval(Arrays.asList("first", null)));
    }
}
