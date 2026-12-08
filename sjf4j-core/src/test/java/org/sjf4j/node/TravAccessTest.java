package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.exception.NodeException;
import org.sjf4j.path.TravAccess;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class TravAccessTest {

    @Test
    void bindsOptionalOwnersAndPreservesStoredValues() {
        TravAccess access = new TravAccess();
        Map<String, Object> object = new LinkedHashMap<>();
        Optional<String> stored = Optional.of("child");
        object.put("name", stored);
        object.put("nil", null);
        assertEquals(JsonType.OBJECT, access.bind(Optional.of(Optional.of(object))));
        access.accessInObject("name");
        assertTrue(access.present);
        assertSame(stored, access.node);
        access.accessInObject("nil");
        assertTrue(access.present);
        assertNull(access.node);
        access.accessInObject("missing");
        assertFalse(access.present);
        assertNull(access.node);
        List<Object> values = new ArrayList<>();
        access.forEachObject((key, value) -> values.add(value));
        assertEquals(Arrays.asList(stored, null), values);
    }

    @Test
    void childFramesPreserveParentBindingAndReuseReadFields() {
        TravAccess access = new TravAccess();
        Map<String, Object> object = new LinkedHashMap<>();
        List<Object> list = Arrays.asList("first", null);
        object.put("items", list);
        object.put("name", "parent");
        assertEquals(JsonType.OBJECT, access.bind(object));
        access.accessInObject("items");
        assertSame(list, access.node);

        // A direct read can share the result fields without rebinding.
        NodeWalker.tryAccessForGetInArray(list, 0, access);
        assertEquals("first", access.node);
        access.accessInObject("name");
        assertEquals("parent", access.node);

        TravAccess child = access.child();
        assertSame(child, access.child());
        assertEquals(JsonType.ARRAY, child.bind(Optional.of(list)));
        assertEquals(2, child.sizeInArray());
        child.accessInArray(-1);
        assertTrue(child.present);
        assertNull(child.node);
        assertEquals("first", child.getInArray(0));
        assertTrue(child.present);
        assertNull(child.node);
        child.accessInArray(2);
        assertFalse(child.present);
        assertNull(child.node);
        assertEquals(JsonType.NULL, child.bind(Optional.empty()));
        assertFalse(child.present);
        assertNull(child.node);

        access.accessInObject("name");
        assertTrue(access.present);
        assertEquals("parent", access.node);
    }

    @Test
    void rebindsPojoJojoAndNativeContainers() {
        TravAccess access = new TravAccess();
        Bean bean = new Bean();
        assertEquals(JsonType.OBJECT, access.bind(bean));
        access.accessInObject("name");
        assertTrue(access.present);
        assertEquals("pojo", access.node);
        List<Object> values = new ArrayList<>();
        access.forEachObject((key, value) -> values.add(value));
        assertEquals(Arrays.asList("pojo"), values);

        Jojo jojo = new Jojo();
        jojo.put("extra", null);
        assertEquals(JsonType.OBJECT, access.bind(jojo));
        access.accessInObject("name");
        assertTrue(access.present);
        assertEquals("jojo", access.node);
        access.accessInObject("extra");
        assertTrue(access.present);
        assertNull(access.node);
        values.clear();
        access.forEachObject((key, value) -> values.add(value));
        assertEquals(Arrays.asList("jojo", null), values);

        assertEquals(JsonType.OBJECT, access.bind(JsonObject.of("name", "plain")));
        access.accessInObject("name");
        assertEquals("plain", access.node);
        assertEquals(JsonType.ARRAY, access.bind(JsonArray.of(1, 2)));
        assertEquals(2, access.sizeInArray());
        assertEquals(2, access.getInArray(-1));
        assertEquals(JsonType.ARRAY, access.bind(new int[]{3, 4}));
        values.clear();
        access.forEachArray((index, value) -> values.add(value));
        assertEquals(Arrays.asList(3, 4), values);
        assertEquals(JsonType.ARRAY, access.bind(new LinkedHashSet<>(Arrays.asList(5, 6))));
        assertFalse(access.isIndexed());
        assertThrows(NodeException.class, () -> access.accessInArray(0));
        assertEquals(JsonType.ARRAY, access.bind(Arrays.asList(7, 8)));
        assertTrue(access.isIndexed());
        assertEquals(8, access.getInArray(1));
        assertFalse(access.bind(OptionalInt.of(3)).isArray());
        assertFalse(access.bind(OptionalInt.empty()).isObject());
        assertFalse(access.present);
        assertNull(access.node);
    }

    public static class Bean {
        public String name = "pojo";
    }

    public static class Jojo extends JsonObject {
        public String name = "jojo";
    }
}
