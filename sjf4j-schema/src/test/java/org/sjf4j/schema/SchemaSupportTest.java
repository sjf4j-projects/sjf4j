package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeWalker;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SchemaSupportTest {
    @Test
    void scalarMemberCodecRespectsPropertyAndContextFormats() {
        Instant instant = Instant.ofEpochMilli(2_000);
        NodeConfig epochMillis = new NodeConfig(Map.of(Instant.class, "epochMillis"));

        Event event = new Event();
        event.declared = instant;
        event.dynamic = instant;
        assertEquals(2_000L, NodeWalker.scalarValueRawInObject(
                event, "declared", NodeConfig.DEFAULT));
        assertEquals(instant.toString(), NodeWalker.scalarValueRawInObject(
                event, "dynamic", NodeConfig.DEFAULT));
        assertEquals(2_000L, NodeWalker.scalarValueRawInObject(
                event, "dynamic", epochMillis));

        Map<String, Object> map = Map.of("when", instant);
        assertEquals(instant.toString(), NodeWalker.scalarValueRawInObject(
                map, "when", NodeConfig.DEFAULT));
        assertEquals(2_000L, NodeWalker.scalarValueRawInObject(
                map, "when", epochMillis));

        Jojo jojo = new Jojo();
        jojo.declared = instant;
        jojo.put("dynamic", instant);
        assertEquals(2_000L, NodeWalker.scalarValueRawInObject(
                jojo, "declared", NodeConfig.DEFAULT));
        assertEquals(instant.toString(), NodeWalker.scalarValueRawInObject(
                jojo, "dynamic", NodeConfig.DEFAULT));
        assertEquals(2_000L, NodeWalker.scalarValueRawInObject(
                jojo, "dynamic", epochMillis));
        assertNull(NodeWalker.scalarValueRawInObject(
                jojo, "missing", epochMillis));
    }

    @Test
    void objectAndArrayEncodedValuesRemainAtomic() {
        MapValue mapValue = new MapValue(Map.of("member", 1));
        ListValue listValue = new ListValue();
        Map<String, Object> values = Map.of("map", mapValue, "list", listValue);
        assertSame(mapValue, NodeWalker.scalarValueRawInObject(
                values, "map", NodeConfig.DEFAULT));
        assertSame(listValue, NodeWalker.scalarValueRawInObject(
                values, "list", NodeConfig.DEFAULT));
        assertSame(mapValue, NodeWalker.scalarValueRawInObject(
                Map.of("wrapped", Optional.of(Optional.of(mapValue))), "wrapped", NodeConfig.DEFAULT));
        assertEquals(0, mapValue.encodes);
        assertEquals(0, listValue.encodes);

        // The ordinary ValueRaw API still encodes atomic values.
        assertEquals(Map.of("member", 1), NodeWalker.valueRawInObject(values, "map", NodeConfig.DEFAULT));
        assertEquals(List.of(1), NodeWalker.valueRawInObject(values, "list", NodeConfig.DEFAULT));
        assertEquals(1, mapValue.encodes);
        assertEquals(1, listValue.encodes);

        Object plain = new Event();
        assertSame(plain, NodeWalker.scalarValueRawInObject(
                Map.of("plain", plain), "plain", NodeConfig.DEFAULT));
    }

    @Test
    void memberReadsUsePublicPresenceAndRetainPropertyCodecs() {
        Event event = new Event();
        event.declared = Instant.ofEpochMilli(2000);
        Optional<Event> wrapped = Optional.of(event);
        assertTrue(NodeWalker.containsInObject(wrapped, "declared"));
        assertEquals(2000L, NodeWalker.scalarValueRawInObject(wrapped, "declared", NodeConfig.DEFAULT));
        assertTrue(NodeWalker.containsInObject(event, "dynamic"));
        assertNull(NodeWalker.scalarValueRawInObject(event, "dynamic", NodeConfig.DEFAULT));
        assertFalse(NodeWalker.containsInObject(event, "missing"));
        Map<String, Object> nil = Collections.singletonMap("nil", null);
        assertTrue(NodeWalker.containsInObject(nil, "nil"));
        assertNull(NodeWalker.scalarValueRawInObject(nil, "nil", NodeConfig.DEFAULT));
        MapValue atomic = new MapValue(Map.of("x", 1));
        assertSame(atomic, NodeWalker.scalarValueRawInObject(Map.of("value", atomic), "value", NodeConfig.DEFAULT));
        Jojo jojo = new Jojo();
        jojo.declared = event.declared;
        jojo.put("dynamic", event.declared);
        assertEquals(2000L, NodeWalker.scalarValueRawInObject(jojo, "declared", NodeConfig.DEFAULT));
        assertTrue(NodeWalker.containsInObject(jojo, "dynamic"));
        assertEquals(event.declared.toString(), NodeWalker.scalarValueRawInObject(jojo, "dynamic", NodeConfig.DEFAULT));
    }

    static final class Event {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant declared;
        public Instant dynamic;
    }

    static final class Jojo extends JsonObject {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant declared;
    }

    @NodeValue
    public static final class MapValue {
        private final Map<String, Object> raw;
        private int encodes;
        public MapValue(Map<String, Object> raw) { this.raw = raw; }
        @ValueToRaw public Map<String, Object> toRaw() { encodes++; return raw; }
        @RawToValue public static MapValue fromRaw(Map<String, Object> raw) {
            return new MapValue(raw);
        }
    }

    @NodeValue
    public static final class ListValue {
        private int encodes;
        @ValueToRaw public List<Object> toRaw() { encodes++; return List.of(1); }
        @RawToValue public static ListValue fromRaw(List<Object> raw) {
            return new ListValue();
        }
    }
}
