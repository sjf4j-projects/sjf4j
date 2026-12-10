package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.exception.NodeException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.*;

class NodeValueRawTest {
    private static final NodeConfig DEFAULT = NodeConfig.DEFAULT;
    private static final Instant WHEN = Instant.ofEpochMilli(2000);
    private static final NodeConfig EPOCH = new NodeConfig(
            Collections.<Class<?>, String>singletonMap(Instant.class, "epochMillis"));

    enum State { READY }

    @Test
    void projectsValuesAndRetainsStructuralNodes() {
        String text = new String("x");
        assertSame(text, NodeMapper.toValueRaw(text, DEFAULT));
        assertEquals(3, NodeMapper.toValueRaw(3, DEFAULT));
        assertEquals(true, NodeMapper.toValueRaw(true, DEFAULT));
        assertEquals("c", NodeMapper.toValueRaw('c', DEFAULT));
        assertEquals("READY", NodeMapper.toValueRaw(State.READY, DEFAULT));
        assertEquals(WHEN.toString(), NodeMapper.toValueRaw(WHEN, DEFAULT));
        assertEquals(2000L, NodeMapper.toValueRaw(WHEN, EPOCH));
        assertNull(NodeMapper.toValueRaw(null, DEFAULT));
        assertNull(NodeMapper.toValueRaw(Optional.of(Optional.empty()), DEFAULT));
        assertEquals(2, NodeMapper.toValueRaw(OptionalInt.of(2), DEFAULT));
        assertEquals(2L, NodeMapper.toValueRaw(OptionalLong.of(2), DEFAULT));
        assertEquals(2.5, NodeMapper.toValueRaw(OptionalDouble.of(2.5), DEFAULT));
        assertNull(NodeMapper.toValueRaw(OptionalDouble.empty(), DEFAULT));
        assertEquals(2000L, NodeMapper.toValueRaw(Optional.of(Optional.of(WHEN)), EPOCH));

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("items", Arrays.asList(1, 2));
        Encoded encoded = new Encoded(raw);
        assertSame(raw, NodeMapper.toValueRaw(encoded, DEFAULT));
        assertSame(raw, NodeMapper.convertToRaw(encoded, DEFAULT));
        for (Object container : new Object[]{raw, Arrays.asList(1), new int[]{1},
                Collections.singleton(1), new JsonObject(), new JsonArray(), new Event(),
                new DynamicEvent()}) {
            assertSame(container, NodeMapper.toValueRaw(container, DEFAULT));
            assertSame(container, NodeMapper.toValueRaw(Optional.of(container), DEFAULT));
        }
        assertThrows(NodeException.class, () -> NodeMapper.toValueRaw(new Object(), DEFAULT));
        assertThrows(NullPointerException.class, () -> NodeMapper.toValueRaw(null, null));
    }

    @Test
    void readsDeclaredPropertyFormatWithoutChangingStoredAccess() {
        Event event = new Event();
        assertEquals(2000L, NodeWalker.valueRawInObject(event, "when", DEFAULT));
        assertEquals(1, event.reads);
        assertSame(WHEN, NodeWalker.getInObject(event, "when"));
        assertEquals("20261210", NodeWalker.valueRawInObject(event, "date", DEFAULT));
        assertEquals(WHEN.toString(), NodeWalker.valueRawInObject(event, "plain", DEFAULT));
        assertEquals(2000L, NodeWalker.valueRawInObject(event, "plain", EPOCH));
        assertNull(NodeWalker.valueRawInObject(event, "alias", DEFAULT));
        assertNull(NodeWalker.valueRawInObject(event, "missing", DEFAULT));
        assertNull(NodeWalker.valueRawInObject(event, "empty", DEFAULT));
        assertSame(event.items, NodeWalker.valueRawInObject(event, "items", DEFAULT));
        assertEquals(2000L, NodeWalker.valueRawInObject(Optional.of(Optional.of(event)), "when", DEFAULT));

        DynamicEvent jojo = new DynamicEvent();
        jojo.put("extra", WHEN);
        assertEquals(2000L, NodeWalker.valueRawInObject(jojo, "when", DEFAULT));
        assertSame(WHEN, NodeWalker.getInObject(jojo, "when"));
        assertEquals(WHEN.toString(), NodeWalker.valueRawInObject(jojo, "extra", DEFAULT));
        assertEquals(2000L, NodeWalker.valueRawInObject(jojo, "extra", EPOCH));
        assertNull(NodeWalker.valueRawInObject(jojo, "missing", DEFAULT));
        assertEquals(2000L, NodeWalker.valueRawInObject(
                Collections.singletonMap("when", WHEN), "when", EPOCH));
        assertEquals(2000L, NodeWalker.valueRawInObject(
                JsonObject.of("when", WHEN), "when", EPOCH));
        assertThrows(NodeException.class, () -> NodeWalker.valueRawInObject("x", "when", DEFAULT));
    }

    @Test
    void arrayProjectionUsesExistingIndexedAccess() {
        List<Object> list = Arrays.asList(WHEN, Optional.empty(), 3);
        assertEquals(2000L, NodeWalker.valueRawInArray(list, 0, EPOCH));
        assertEquals(3, NodeWalker.valueRawInArray(list, -1, DEFAULT));
        assertNull(NodeWalker.valueRawInArray(list, 1, DEFAULT));
        assertNull(NodeWalker.valueRawInArray(list, 100, DEFAULT));
        assertEquals(4, NodeWalker.valueRawInArray(new int[]{4}, 0, DEFAULT));
        assertEquals("x", NodeWalker.valueRawInArray(JsonArray.of("x"), 0, DEFAULT));
        assertEquals(3, NodeWalker.valueRawInArray(Optional.of(list), -1, DEFAULT));
        assertThrows(NodeException.class, () -> NodeWalker.valueRawInArray(Collections.singleton(1), 0, DEFAULT));
        assertSame(list, NodeWalker.valueRawInArray(Collections.singletonList(list), 0, DEFAULT));
    }

    static class Event {
        public int reads;
        @NodeProperty(valueFormat = "epochMillis", aliases = {"alias"})
        public Instant getWhen() { reads++; return WHEN; }
        @NodeProperty(valuePattern = "yyyyMMdd")
        public LocalDate date = LocalDate.of(2026, 12, 10);
        public Instant plain = WHEN;
        public Optional<Instant> empty = Optional.empty();
        public List<Integer> items = Arrays.asList(1, 2);
    }

    static class DynamicEvent extends JsonObject {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = WHEN;
    }

    @NodeValue
    static class Encoded {
        final Map<String, Object> raw;
        Encoded(Map<String, Object> raw) { this.raw = raw; }
        @ValueToRaw Map<String, Object> encode() { return raw; }
        @RawToValue static Encoded decode(Map<String, Object> raw) { return new Encoded(raw); }
    }
}
