package org.sjf4j.patch;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.exception.NodeException;
import org.sjf4j.exception.PatchException;
import org.sjf4j.path.JsonPath;
import org.sjf4j.path.JsonPointer;
import org.sjf4j.path.PathSegment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PatchReviewTest {
    @Test
    void appendToSetFailsWithoutLosingMovedValue() {
        Set<Object> items = new LinkedHashSet<>(Arrays.asList("a", "b"));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("source", "a");
        root.put("items", Optional.of(Optional.of(items)));
        for (String op : Arrays.asList("add", "ensurePut", "copy", "move")) {
            PatchOperation operation = new PatchOperation(op, JsonPointer.parse("/items/-"),
                    "a", JsonPointer.parse("/source"));
            assertThrows(PatchException.class, () -> operation.apply(root));
            assertEquals("a", root.get("source"));
            assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), items);
        }
        assertThrows(PatchException.class, () -> new PatchOperation("add",
                JsonPointer.parse("/-"), "c", null).apply(items));
        assertThrows(PatchException.class, () -> new PatchOperation("ensurePut",
                JsonPointer.parse("/items/-/name"), "c", null).apply(root));
        assertEquals(new LinkedHashSet<>(Arrays.asList("a", "b")), items);
        JsonPath.parse("$[+]").ensurePut(items, "c");
        assertTrue(items.contains("c"));
    }

    static class SetOwner {
        public Set<String> items;
    }

    @Test
    void ensureDoesNotInstallNewSetForAppend() {
        SetOwner owner = new SetOwner();
        assertThrows(PatchException.class, () -> new PatchOperation("ensurePut",
                JsonPointer.parse("/items/-"), "a", null).apply(owner));
        assertNull(owner.items);
    }

    static class Event {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = Instant.ofEpochMilli(1234);
        @NodeProperty(valueFormat = "epochMillis", value = "0")
        public Instant numeric = Instant.ofEpochMilli(2345);
        @NodeProperty(valueFormat = "epochMillis", value = "-")
        public Instant dash = Instant.ofEpochMilli(3456);
    }

    @Test
    void testHonorsPropertyCodecAndPhysicalValuesStayUnchanged() {
        Event event = new Event();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("event", Optional.of(event));
        JsonPatch.fromJson("[{\"op\":\"test\",\"path\":\"/event/when\",\"value\":1234},"
                + "{\"op\":\"test\",\"path\":\"/event/0\",\"value\":2345},"
                + "{\"op\":\"test\",\"path\":\"/event/-\",\"value\":3456}]").apply(root);
        assertThrows(PatchException.class, () -> new PatchOperation("test",
                JsonPointer.parse("/event/when"), event.when.toString(), null).apply(root));
        Instant old = event.when;
        new PatchOperation("copy", JsonPointer.parse("/copied"), null,
                JsonPointer.parse("/event/when")).apply(root);
        assertEquals(old, root.get("copied"));
        assertSame(old, event.when);
        event.when = null;
        new PatchOperation("test", JsonPointer.parse("/event/when"), null, null).apply(root);
        assertThrows(PatchException.class, () -> new PatchOperation("test",
                JsonPointer.parse("/event/missing"), null, null).apply(root));
    }

    @Test
    void malformedProgrammaticPointersAreRejectedAtConstruction() {
        PathSegment root = PathSegment.Root.INSTANCE;
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Name(null, "x")));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(PathSegment.Current.INSTANCE));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Wildcard(root)));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Name(root, null)));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Index(root, -1)));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Index(root, 1, "0")));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(new PathSegment.Append(root, "x")));
        assertThrows(NodeException.class, () -> JsonPointer.fromLast(
                new PathSegment.Name(new PathSegment.Append(root), "x")));
        assertThrows(NodeException.class, () -> JsonPointer.parse("").childIndex(-1));
        assertThrows(NodeException.class, () -> JsonPointer.parse("/-").childIndex(0));
        assertEquals("/0", JsonPointer.fromLast(new PathSegment.Name(root, "0")).toString());
        assertEquals("/-/-", JsonPointer.parse("/-/-").toString());
    }

    @Test
    void moveUsesPointerTokenIdentityWithoutChangingTypedPointerEquality() {
        PathSegment root = PathSegment.Root.INSTANCE;
        JsonPointer name = JsonPointer.fromLast(new PathSegment.Name(root, "0"));
        JsonPointer parsed = JsonPointer.parse("/0");
        assertNotEquals(name, parsed);
        Map<String, Object> object = new LinkedHashMap<>();
        Map<String, Object> child = new LinkedHashMap<>();
        child.put("x", 1);
        object.put("0", child);
        object.put("other", 2);
        new PatchOperation("move", parsed, null, name).apply(object);
        assertSame(child, object.get("0"));
        assertEquals(Arrays.asList("0", "other"), new ArrayList<>(object.keySet()));
        assertThrows(PatchException.class, () -> new PatchOperation("move",
                JsonPointer.parse("/0/x"), null, name).apply(object));
        assertSame(child, object.get("0"));
        List<Object> array = new ArrayList<>(Arrays.asList("a", "b"));
        assertThrows(PatchException.class, () -> new PatchOperation("move", name, null, parsed).apply(array));
        assertEquals(Arrays.asList("a", "b"), array);
    }

    @Test
    void moveDistinguishesTokenBoundariesAndLeadingZeros() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("a", 1);
        object.put("a/b", 2);
        object.put("01", 3);
        object.put("1", 4);
        new PatchOperation("move", JsonPointer.parse("/a~1b"), null,
                JsonPointer.parse("/a")).apply(object);
        assertEquals(1, object.get("a/b"));
        assertFalse(object.containsKey("a"));
        new PatchOperation("move", JsonPointer.parse("/1"), null,
                JsonPointer.parse("/01")).apply(object);
        assertEquals(3, object.get("1"));
        assertFalse(object.containsKey("01"));
        object.put("-", new LinkedHashMap<String, Object>());
        assertThrows(PatchException.class, () -> new PatchOperation("move",
                JsonPointer.parse("/-/child"), null, JsonPointer.parse("/-")).apply(object));
        assertTrue(object.containsKey("-"));
    }

    @Test
    void testRespectsTypedTokensAndPresence() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("0", null);
        object.put("-", null);
        for (String token : Arrays.asList("/0", "/-")) {
            new PatchOperation("test", JsonPointer.parse(token), null, null).apply(object);
        }
        assertThrows(PatchException.class, () -> new PatchOperation("test",
                JsonPointer.parse("").childIndex(0), null, null).apply(object));
        assertThrows(PatchException.class, () -> new PatchOperation("test",
                JsonPointer.fromLast(new PathSegment.Append(PathSegment.Root.INSTANCE)), null, null).apply(object));
        new PatchOperation("test", JsonPointer.parse("/0"), null, null).apply(Arrays.asList((Object) null));
        assertThrows(PatchException.class, () -> new PatchOperation("test",
                JsonPointer.parse("/-"), null, null).apply(Arrays.asList((Object) null)));
        new PatchOperation("test", JsonPointer.parse(""), null, null).apply(null);
    }
}
