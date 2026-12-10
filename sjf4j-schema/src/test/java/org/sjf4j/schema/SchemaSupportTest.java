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
        assertEquals(2_000L, SchemaSupport.scalarValueInObject(
                event, "declared", NodeConfig.DEFAULT));
        assertEquals(instant.toString(), SchemaSupport.scalarValueInObject(
                event, "dynamic", NodeConfig.DEFAULT));
        assertEquals(2_000L, SchemaSupport.scalarValueInObject(
                event, "dynamic", epochMillis));

        Map<String, Object> map = Map.of("when", instant);
        assertEquals(instant.toString(), SchemaSupport.scalarValueInObject(
                map, "when", NodeConfig.DEFAULT));
        assertEquals(2_000L, SchemaSupport.scalarValueInObject(
                map, "when", epochMillis));

        Jojo jojo = new Jojo();
        jojo.declared = instant;
        jojo.put("dynamic", instant);
        assertEquals(2_000L, SchemaSupport.scalarValueInObject(
                jojo, "declared", NodeConfig.DEFAULT));
        assertEquals(instant.toString(), SchemaSupport.scalarValueInObject(
                jojo, "dynamic", NodeConfig.DEFAULT));
        assertEquals(2_000L, SchemaSupport.scalarValueInObject(
                jojo, "dynamic", epochMillis));
        assertNull(SchemaSupport.scalarValueInObject(
                jojo, "missing", epochMillis));
    }

    @Test
    void objectAndArrayEncodedValuesRemainAtomic() {
        MapValue mapValue = new MapValue(Map.of("member", 1));
        ListValue listValue = new ListValue();
        Map<String, Object> values = Map.of("map", mapValue, "list", listValue);
        assertSame(mapValue, SchemaSupport.scalarValueInObject(
                values, "map", NodeConfig.DEFAULT));
        assertSame(listValue, SchemaSupport.scalarValueInObject(
                values, "list", NodeConfig.DEFAULT));

        Object plain = new Event();
        assertSame(plain, SchemaSupport.scalarValueInObject(
                Map.of("plain", plain), "plain", NodeConfig.DEFAULT));
    }

    @Test
    void fusedAccessPreservesPresenceAndPropertyCodecs() {
        NodeWalker.Access access = new NodeWalker.Access();
        Event event = new Event();
        event.declared = Instant.ofEpochMilli(2000);
        SchemaSupport.accessScalarInObject(Optional.of(event), "declared", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertEquals(2000L, access.node);
        SchemaSupport.accessScalarInObject(event, "dynamic", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertNull(access.node);
        SchemaSupport.accessScalarInObject(event, "missing", NodeConfig.DEFAULT, access);
        assertFalse(access.present);
        assertNull(access.node);
        SchemaSupport.accessScalarInObject(Collections.singletonMap("nil", null), "nil", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertNull(access.node);
        MapValue atomic = new MapValue(Map.of("x", 1));
        SchemaSupport.accessScalarInObject(Map.of("value", atomic), "value", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertSame(atomic, access.node);
        Jojo jojo = new Jojo();
        jojo.declared = event.declared;
        jojo.put("dynamic", event.declared);
        SchemaSupport.accessScalarInObject(jojo, "declared", NodeConfig.DEFAULT, access);
        assertEquals(2000L, access.node);
        SchemaSupport.accessScalarInObject(jojo, "dynamic", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertEquals(event.declared.toString(), access.node);
    }

    @Test
    void directMemberReadsPreservePresenceAndReadEachGetterOnce() {
        NodeWalker.Access access = new NodeWalker.Access();
        CountingBean bean = new CountingBean();
        assertEquals(2000L, SchemaSupport.scalarValueInObject(bean, "when", NodeConfig.DEFAULT));
        assertEquals(1, bean.calls);
        SchemaSupport.accessScalarInObject(bean, "when", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertEquals(2000L, access.node);
        assertEquals(2, bean.calls);
        SchemaSupport.accessScalarInObject(bean, "absent", NodeConfig.DEFAULT, access);
        assertFalse(access.present);
        assertNull(access.node);
        assertEquals(2, bean.calls);
        bean.when = null;
        SchemaSupport.accessScalarInObject(Optional.of(bean), "when", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertNull(access.node);
        assertEquals(3, bean.calls);

        CountingMap map = new CountingMap();
        map.put("value", Optional.of(7));
        map.put("nil", null);
        SchemaSupport.accessScalarInObject(map, "value", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertEquals(7, access.node);
        assertEquals(1, map.gets);
        assertEquals(0, map.contains);
        SchemaSupport.accessScalarInObject(map, "nil", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertNull(access.node);
        SchemaSupport.accessScalarInObject(map, "absent", NodeConfig.DEFAULT, access);
        assertFalse(access.present);
        assertNull(access.node);
        assertEquals(3, map.gets);
        assertEquals(2, map.contains);

        JsonObject object = new JsonObject();
        object.put("nil", null);
        object.put("when", Instant.ofEpochMilli(2000));
        SchemaSupport.accessScalarInObject(object, "when", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertEquals(Instant.ofEpochMilli(2000).toString(), access.node);
        SchemaSupport.accessScalarInObject(object, "nil", NodeConfig.DEFAULT, access);
        assertTrue(access.present);
        assertNull(access.node);
        SchemaSupport.accessScalarInObject(object, "absent", NodeConfig.DEFAULT, access);
        assertFalse(access.present);
        assertNull(access.node);
    }

    public static final class CountingBean {
        private Instant when = Instant.ofEpochMilli(2000);
        private int calls;

        @NodeProperty(valueFormat = "epochMillis")
        public Instant getWhen() {
            calls++;
            return when;
        }
    }

    static final class CountingMap extends java.util.LinkedHashMap<String, Object> {
        int gets;
        int contains;
        @Override public Object get(Object key) {
            gets++;
            return super.get(key);
        }
        @Override public boolean containsKey(Object key) {
            contains++;
            return super.containsKey(key);
        }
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
