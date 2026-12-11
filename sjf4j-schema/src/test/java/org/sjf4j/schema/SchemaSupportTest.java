package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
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
        assertEquals(2_000L, readValueRaw(
                event, "declared", NodeConfig.DEFAULT).node);
        assertEquals(instant.toString(), readValueRaw(
                event, "dynamic", NodeConfig.DEFAULT).node);
        assertEquals(2_000L, readValueRaw(
                event, "dynamic", epochMillis).node);

        Map<String, Object> map = Map.of("when", instant);
        assertEquals(instant.toString(), readValueRaw(
                map, "when", NodeConfig.DEFAULT).node);
        assertEquals(2_000L, readValueRaw(
                map, "when", epochMillis).node);

        Jojo jojo = new Jojo();
        jojo.declared = instant;
        jojo.put("dynamic", instant);
        assertEquals(2_000L, readValueRaw(
                jojo, "declared", NodeConfig.DEFAULT).node);
        assertEquals(instant.toString(), readValueRaw(
                jojo, "dynamic", NodeConfig.DEFAULT).node);
        assertEquals(2_000L, readValueRaw(
                jojo, "dynamic", epochMillis).node);
        assertNull(readValueRaw(
                jojo, "missing", epochMillis).node);
    }

    @Test
    void objectAndArrayEncodedValuesRemainAtomic() {
        MapValue mapValue = new MapValue(Map.of("member", 1));
        ListValue listValue = new ListValue();
        Map<String, Object> values = Map.of("map", mapValue, "list", listValue);
        NodeWalker.Access access = readValueRaw(values, "map", NodeConfig.DEFAULT);
        assertEquals(Map.of("member", 1), access.node);
        assertEquals(NodeKind.VALUE_CODEC_MAP, access.kind);
        assertTrue(access.present);
        NodeWalker.accessForValueRawInObject(values, "list", access, NodeConfig.DEFAULT);
        assertEquals(List.of(1), access.node);
        assertEquals(NodeKind.VALUE_CODEC_LIST, access.kind);
        NodeWalker.accessForValueRawInObject(values, "missing", access, NodeConfig.DEFAULT);
        assertFalse(access.present);
        assertEquals(NodeKind.MISSING, access.kind);

        Object plain = new Event();
        assertSame(plain, readValueRaw(
                Map.of("plain", plain), "plain", NodeConfig.DEFAULT).node);
    }

    @Test
    void memberReadsUsePublicPresenceAndRetainPropertyCodecs() {
        Event event = new Event();
        event.declared = Instant.ofEpochMilli(2000);
        Optional<Event> wrapped = Optional.of(event);
        assertTrue(NodeWalker.containsInObject(wrapped, "declared"));
        assertEquals(2000L, readValueRaw(wrapped, "declared", NodeConfig.DEFAULT).node);
        assertTrue(NodeWalker.containsInObject(event, "dynamic"));
        assertNull(readValueRaw(event, "dynamic", NodeConfig.DEFAULT).node);
        assertFalse(NodeWalker.containsInObject(event, "missing"));
        Map<String, Object> nil = Collections.singletonMap("nil", null);
        assertTrue(NodeWalker.containsInObject(nil, "nil"));
        assertNull(readValueRaw(nil, "nil", NodeConfig.DEFAULT).node);
        MapValue atomic = new MapValue(Map.of("x", 1));
        NodeWalker.Access access = readValueRaw(Map.of("value", atomic), "value", NodeConfig.DEFAULT);
        assertEquals(Map.of("x", 1), access.node);
        assertEquals(NodeKind.VALUE_CODEC_MAP, access.kind);
        Jojo jojo = new Jojo();
        jojo.declared = event.declared;
        jojo.put("dynamic", event.declared);
        assertEquals(2000L, readValueRaw(jojo, "declared", NodeConfig.DEFAULT).node);
        assertTrue(NodeWalker.containsInObject(jojo, "dynamic"));
        assertEquals(event.declared.toString(), readValueRaw(jojo, "dynamic", NodeConfig.DEFAULT).node);
    }

    private static NodeWalker.Access readValueRaw(Object owner, String key, NodeConfig config) {
        NodeWalker.Access access = new NodeWalker.Access();
        NodeWalker.accessForValueRawInObject(owner, key, access, config);
        return access;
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
        public MapValue(Map<String, Object> raw) { this.raw = raw; }
        @ValueToRaw public Map<String, Object> toRaw() { return raw; }
        @RawToValue public static MapValue fromRaw(Map<String, Object> raw) {
            return new MapValue(raw);
        }
    }

    @NodeValue
    public static final class ListValue {
        @ValueToRaw public List<Object> toRaw() { return List.of(1); }
        @RawToValue public static ListValue fromRaw(List<Object> raw) {
            return new ListValue();
        }
    }
}
