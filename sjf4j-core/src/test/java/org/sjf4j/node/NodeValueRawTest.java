package org.sjf4j.node;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.NodeKind;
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
    void convertsValuesAndRetainsStructuralNodes() {
        String text = new String("x");
        assertSame(text, NodeMapper.toValueRaw(text, DEFAULT));
        assertEquals(3, NodeMapper.toValueRaw(3, DEFAULT));
        assertEquals(true, NodeMapper.toValueRaw(true, DEFAULT));
        Character letter = 'c';
        assertSame(letter, NodeMapper.toValueRaw(letter, DEFAULT));
        assertSame(State.READY, NodeMapper.toValueRaw(State.READY, DEFAULT));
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
        Object unknown = new Object();
        assertSame(unknown, NodeMapper.toValueRaw(unknown, DEFAULT));
        assertSame(unknown, NodeMapper.toValueRaw(Optional.of(unknown), DEFAULT));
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
    void tryValueRawAccessPreservesCodecSelectionAndPresence() {
        NodeWalker.Access access = new NodeWalker.Access();
        Event event = new Event();
        NodeWalker.tryAccessForValueRawInObject(event, "when", access, DEFAULT);
        assertEquals(1, event.reads);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        NodeWalker.tryAccessForValueRawInObject(event, "empty", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        NodeWalker.tryAccessForValueRawInObject(event, "absent", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
        Map<String, Object> raw = new LinkedHashMap<>();
        assertSame(raw, NodeMapper.toValueRaw(Optional.of(new Encoded(raw)), null, access, DEFAULT));
        assertValueRaw(access, false, raw, NodeKind.VALUE_CODEC_MAP);
        assertSame(raw, access.node);
    }

    @Test
    void valueAccessKeepsPresenceAndSelectedKind() {
        NodeWalker.Access access = new NodeWalker.Access();
        Event event = new Event();
        NodeWalker.accessForValueRawInObject(event, "when", access, DEFAULT);
        assertEquals(1, event.reads);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        NodeWalker.accessForValueRawInObject(event, "plain", access, DEFAULT);
        assertValueRaw(access, true, WHEN.toString(), NodeKind.VALUE_CODEC_STRING);
        NodeWalker.accessForValueRawInObject(event, "plain", access, EPOCH);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        NodeWalker.accessForValueRawInObject(event, "date", access, DEFAULT);
        assertValueRaw(access, true, "20261210", NodeKind.VALUE_CODEC_STRING);
        NodeWalker.accessForValueRawInObject(event, "empty", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        NodeWalker.accessForValueRawInObject(event, "alias", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);

        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("x", 1);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("point", new Encoded(raw));
        root.put("object", raw);
        root.put("listValue", new EncodedList(Arrays.asList(1, 2)));
        root.put("array", Arrays.asList(1, 2));
        root.put("nil", null);
        NodeWalker.accessForValueRawInObject(root, "point", access, DEFAULT);
        assertValueRaw(access, true, raw, NodeKind.VALUE_CODEC_MAP);
        assertSame(raw, access.node);
        assertFalse(access.kind.isContainer());
        NodeWalker.accessForValueRawInObject(root, "object", access, DEFAULT);
        assertValueRaw(access, true, raw, NodeKind.OBJECT_MAP);
        assertTrue(access.kind.isContainer());
        NodeWalker.accessForValueRawInObject(root, "listValue", access, DEFAULT);
        assertValueRaw(access, true, Arrays.asList(1, 2), NodeKind.VALUE_CODEC_LIST);
        assertFalse(access.kind.isContainer());
        NodeWalker.accessForValueRawInObject(root, "array", access, DEFAULT);
        assertValueRaw(access, true, Arrays.asList(1, 2), NodeKind.ARRAY_LIST);
        NodeWalker.accessForValueRawInObject(root, "nil", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        NodeWalker.tryAccessForValueRawInObject(root, "absent", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
        NodeWalker.tryAccessForValueRawInObject("x", "nil", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
        NodeWalker.tryAccessForValueRawInObject(Optional.empty(), "nil", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
        NodeWalker.tryAccessForValueRawInObject(Optional.of(event), "when", access, DEFAULT);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        assertThrows(NodeException.class, () -> NodeWalker.accessForValueRawInObject("x", "nil", access, DEFAULT));
        NodeWalker.accessForValueRawInObject(JsonObject.of("x", null), "x", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);

        DynamicEvent jojo = new DynamicEvent();
        jojo.put("extra", WHEN);
        NodeWalker.accessForValueRawInObject(jojo, "when", access, DEFAULT);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        NodeWalker.accessForValueRawInObject(jojo, "extra", access, DEFAULT);
        assertValueRaw(access, true, WHEN.toString(), NodeKind.VALUE_CODEC_STRING);
        NodeWalker.accessForValueRawInObject(jojo, "absent", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
    }

    @Test
    void missingValueRawPreservesSentinelAndDistinguishesUnknown() {
        NodeWalker.Access access = new NodeWalker.Access();
        access.present = true;
        assertSame(NodeWalker.MISSING, NodeMapper.toValueRaw(NodeWalker.MISSING, DEFAULT));
        assertSame(NodeWalker.MISSING, NodeMapper.toValueRaw(NodeWalker.MISSING, null, access, DEFAULT));
        assertValueRaw(access, false, null, NodeKind.MISSING);
        assertTrue(NodeWalker.equals(null, NodeKind.MISSING, NodeWalker.MISSING, NodeKind.MISSING, DEFAULT));
        assertFalse(NodeWalker.equals(null, NodeKind.MISSING, null, NodeKind.UNKNOWN, DEFAULT));
        assertFalse(NodeWalker.equals(null, NodeKind.UNKNOWN, null, NodeKind.MISSING, DEFAULT));
        assertFalse(NodeWalker.equals(null, NodeKind.MISSING, null, NodeKind.VALUE_NULL, DEFAULT));
        assertEquals(NodeWalker.hash(null, NodeKind.MISSING, DEFAULT),
                NodeWalker.hash(NodeWalker.MISSING, DEFAULT));
        assertEquals(NodeKind.VALUE_STRING_ENUM, NodeKind.of(NodeKind.MISSING));
    }

    @Test
    void memberAccessReadsOnceAndOnlyChecksPresenceForNull() {
        int[] calls = new int[2];
        Map<String, Object> map = new LinkedHashMap<String, Object>() {
            @Override
            public Object get(Object key) {
                calls[0]++;
                return super.get(key);
            }

            @Override
            public boolean containsKey(Object key) {
                calls[1]++;
                return super.containsKey(key);
            }
        };
        map.put("value", WHEN);
        map.put("nil", null);
        map.put("empty", Optional.empty());
        NodeWalker.Access access = new NodeWalker.Access();
        access.type = Instant.class;
        access.puttable = true;

        NodeWalker.tryAccessForValueRawInObject(Optional.of(map), "value", access, EPOCH);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        assertArrayEquals(new int[]{1, 0}, calls);
        NodeWalker.accessForValueRawInObject(map, "nil", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        assertArrayEquals(new int[]{2, 1}, calls);
        NodeWalker.tryAccessForValueRawInObject(map, "missing", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
        assertArrayEquals(new int[]{3, 2}, calls);
        NodeWalker.accessForValueRawInObject(map, "empty", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        assertArrayEquals(new int[]{4, 2}, calls);
        assertNull(NodeWalker.valueRawInObject(map, "missing", DEFAULT));
        assertArrayEquals(new int[]{5, 2}, calls);
        assertSame(Instant.class, access.type);
        assertTrue(access.puttable);

        DynamicEvent jojo = new DynamicEvent();
        jojo.put("nil", null);
        NodeWalker.tryAccessForValueRawInObject(Optional.of(jojo), "nil", access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        NodeWalker.tryAccessForValueRawInObject(jojo, "missing", access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.MISSING);
    }

    @Test
    void arrayAndRootValueRawReuseOrdinaryAccess() {
        NodeWalker.Access access = new NodeWalker.Access();
        List<Object> list = Arrays.asList(WHEN, Optional.empty(), 3);
        NodeWalker.tryAccessForGetInArray(list, 0, access);
        NodeMapper.toValueRaw(access.node, null, access, EPOCH);
        assertValueRaw(access, true, 2000L, NodeKind.VALUE_CODEC_NUMBER);
        NodeWalker.tryAccessForGetInArray(list, -1, access);
        NodeMapper.toValueRaw(access.node, null, access, DEFAULT);
        assertValueRaw(access, true, 3, NodeKind.VALUE_NUMBER);
        NodeWalker.tryAccessForGetInArray(list, 1, access);
        NodeMapper.toValueRaw(access.node, null, access, DEFAULT);
        assertValueRaw(access, true, null, NodeKind.VALUE_NULL);
        NodeWalker.tryAccessForGetInArray(list, 100, access);
        assertFalse(access.present);
        NodeMapper.toValueRaw(Optional.of(list), null, access, DEFAULT);
        assertValueRaw(access, false, list, NodeKind.ARRAY_LIST);
        assertSame(list, access.node);
        NodeMapper.toValueRaw(State.READY, null, access, DEFAULT);
        assertValueRaw(access, false, State.READY, NodeKind.VALUE_STRING_ENUM);
        NodeMapper.toValueRaw('c', null, access, DEFAULT);
        assertValueRaw(access, false, 'c', NodeKind.VALUE_STRING_CHARACTER);
        NodeMapper.toValueRaw(new Encoded(null), null, access, DEFAULT);
        assertValueRaw(access, false, null, NodeKind.VALUE_CODEC_MAP);
        assertEquals(4, NodeMapper.toValueRaw(NodeWalker.getInArray(new int[]{4}, 0), DEFAULT));
        assertEquals("x", NodeMapper.toValueRaw(NodeWalker.getInArray(JsonArray.of("x"), 0), DEFAULT));
        assertThrows(NodeException.class, () -> NodeWalker.getInArray(Collections.singleton(1), 0));
    }

    @Test
    void equalityAndHashHonorSelectedPropertyCodecs() {
        EqualityEvent event = new EqualityEvent();
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("when", 2000);
        raw.put("plain", WHEN.toString());
        raw.put("date", "20261210");
        assertEquivalent(event, raw, DEFAULT);
        assertEquivalent(Optional.of(event), JsonObject.of("when", 2000, "plain", WHEN.toString(),
                "date", "20261210"), DEFAULT);
        assertFalse(NodeWalker.equals(event, raw, EPOCH));
        raw.put("plain", 2000L);
        assertEquivalent(event, raw, EPOCH);
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(event, raw), EPOCH));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(event, raw), DEFAULT));

        DynamicEvent jojo = new DynamicEvent();
        jojo.put("extra", WHEN);
        Map<String, Object> dynamic = new LinkedHashMap<>();
        dynamic.put("when", 2000L);
        dynamic.put("extra", WHEN.toString());
        assertEquivalent(jojo, dynamic, DEFAULT);
        dynamic.put("extra", 2000L);
        assertEquivalent(jojo, dynamic, EPOCH);
    }

    @Test
    void opaqueCodecEqualityUsesEncodedValuesWithoutLosingKind() {
        Map<String, Object> left = Collections.<String, Object>singletonMap("x", 1);
        Map<String, Object> right = Collections.<String, Object>singletonMap("x", 1L);
        Encoded a = new Encoded(left);
        Encoded b = new Encoded(right);
        assertEquivalent(a, b, DEFAULT);
        assertEquivalent(Optional.of(a), b, DEFAULT);
        assertFalse(NodeWalker.equals(a, left, DEFAULT));
        assertFalse(NodeWalker.equals(left, a, DEFAULT));
        assertFalse(NodeWalker.equals(a, new Encoded(Collections.emptyMap()), DEFAULT));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(a, b), DEFAULT));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(a, left), DEFAULT));

        EncodedList list = new EncodedList(Arrays.asList(1, 2));
        assertEquivalent(list, new EncodedList(Arrays.asList(1, 2)), DEFAULT);
        assertFalse(NodeWalker.equals(list, Arrays.asList(1, 2), DEFAULT));
        assertFalse(NodeWalker.equals(list, new EncodedList(Arrays.asList(2, 1)), DEFAULT));

        assertEquivalent(new Encoded(null), new Encoded(null), DEFAULT);
        assertFalse(NodeWalker.equals(new Encoded(null), null, DEFAULT));
        assertFalse(NodeWalker.equals(new Encoded(null), new EncodedList(null), DEFAULT));
        assertEquivalent(new NullableText(null), new NullableText(null), DEFAULT);
        assertFalse(NodeWalker.equals(new NullableText(null), null, DEFAULT));
        assertFalse(NodeWalker.equals(new NullableText(null), new Encoded(null), DEFAULT));
        assertEquivalent(new NullableText("x"), "x", DEFAULT);

        NodeWalker.Access first = new NodeWalker.Access();
        NodeWalker.Access second = new NodeWalker.Access();
        NodeMapper.toValueRaw(a, null, first, DEFAULT);
        NodeMapper.toValueRaw(b, null, second, DEFAULT);
        assertTrue(NodeWalker.equals(first.node, first.kind, second.node, second.kind, DEFAULT));
        assertEquals(NodeWalker.hash(a, DEFAULT), NodeWalker.hash(first.node, first.kind, DEFAULT));
        assertFalse(NodeWalker.equals(first.node, first.kind, left, NodeKind.OBJECT_MAP, DEFAULT));
    }

    @Test
    void duplicateDetectionEncodesEachVisitedCodecOnce() {
        NullableText first = new NullableText("Aa");
        NullableText collision = new NullableText("BB"); // same String hash
        NullableText duplicate = new NullableText("Aa");
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(first, collision,
                Optional.of(duplicate)), DEFAULT));
        assertEquals(1, first.encodes);
        assertEquals(1, collision.encodes);
        assertEquals(1, duplicate.encodes);

        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList("x", new NullableText("x")), DEFAULT));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(new NullableText("x"), "x"), DEFAULT));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(new NullableText(null),
                new NullableText(null)), DEFAULT));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(new NullableText(null), null), DEFAULT));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(null, new NullableText(null)), DEFAULT));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(Optional.of(WHEN), 2000L), EPOCH));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(Optional.of(WHEN), 2000L), DEFAULT));
        assertTrue(NodeWalker.hasDuplicateInArray(Arrays.asList(new EncodedList(Arrays.asList(1, 2)),
                new EncodedList(Arrays.asList(1, 2))), DEFAULT));
        assertFalse(NodeWalker.hasDuplicateInArray(Arrays.asList(new EncodedList(Arrays.asList(1, 2)),
                Arrays.asList(1, 2)), DEFAULT));
    }

    @Test
    void equalityRetainsPresenceAndTransparentOptionalSemantics() {
        Map<String, Object> present = Collections.singletonMap("x", Optional.empty());
        assertEquivalent(present, Collections.singletonMap("x", null), DEFAULT);
        assertFalse(NodeWalker.equals(present, Collections.singletonMap("y", null), DEFAULT));
        assertEquivalent(Optional.of(Optional.of(WHEN)), 2000L, EPOCH);
        assertEquivalent(OptionalInt.of(2), 2L, DEFAULT);
        assertEquivalent(OptionalDouble.empty(), null, DEFAULT);
        assertEquivalent(new int[]{1, 2}, Arrays.asList(1L, 2L), DEFAULT);
    }

    @Test
    void objectEqualityReusesValueRawAccessWithoutChangingUnknownFallback() {
        CountingEvent counted = new CountingEvent();
        Map<String, Object> raw = Collections.<String, Object>singletonMap("when", 2000L);
        assertTrue(NodeWalker.equals(counted, raw, DEFAULT));
        assertEquals(1, counted.reads());
        assertEquals(NodeWalker.hash(raw, DEFAULT), NodeWalker.hash(counted, DEFAULT));
        assertEquals(2, counted.reads());

        Object unknown = new Object();
        UnknownMember member = new UnknownMember();
        member.value = unknown;
        Map<String, Object> unknownMap = Collections.singletonMap("value", unknown);
        assertEquivalent(member, unknownMap, DEFAULT);
        assertEquivalent(Optional.of(member), unknownMap, DEFAULT);
        assertFalse(NodeWalker.equals(member, Collections.singletonMap("value", new Object()), DEFAULT));
        NodeWalker.Access access = new NodeWalker.Access();
        access.present = true;
        NodeMapper.toValueRaw(unknown, null, access, DEFAULT);
        assertValueRaw(access, true, unknown, NodeKind.UNKNOWN);
        assertSame(unknown, access.node);
        NodeMapper.toValueRaw(Optional.of(unknown), null, access, DEFAULT);
        assertValueRaw(access, true, unknown, NodeKind.UNKNOWN);
        assertSame(unknown, access.node);

        for (Object owner : Arrays.asList(member, unknownMap)) {
            assertSame(unknown, NodeWalker.valueRawInObject(owner, "value", DEFAULT));
            NodeWalker.accessForValueRawInObject(owner, "value", access, DEFAULT);
            assertValueRaw(access, true, unknown, NodeKind.UNKNOWN);
            assertSame(unknown, access.node);
            NodeWalker.tryAccessForValueRawInObject(owner, "value", access, DEFAULT);
            assertValueRaw(access, true, unknown, NodeKind.UNKNOWN);
            NodeWalker.tryAccessForValueRawInObject(owner, "missing", access, DEFAULT);
            assertValueRaw(access, false, null, NodeKind.MISSING);
        }
    }

    static class CountingEvent {
        private int reads;
        @NodeProperty(valueFormat = "epochMillis")
        public Instant getWhen() { reads++; return WHEN; }
        int reads() { return reads; }
    }

    static class UnknownMember {
        public Object value;
    }

    private static void assertEquivalent(Object left, Object right, NodeConfig config) {
        assertTrue(NodeWalker.equals(left, right, config));
        assertTrue(NodeWalker.equals(right, left, config));
        assertEquals(NodeWalker.hash(left, config), NodeWalker.hash(right, config));
    }

    static class EqualityEvent {
        @NodeProperty(valueFormat = "epochMillis")
        public Instant when = WHEN;
        public Instant plain = WHEN;
        @NodeProperty(valuePattern = "yyyyMMdd")
        public LocalDate date = LocalDate.of(2026, 12, 10);
    }

    @NodeValue
    static class NullableText {
        final String raw;
        int encodes;
        NullableText(String raw) { this.raw = raw; }
        @ValueToRaw String encode() { encodes++; return raw; }
        @RawToValue static NullableText decode(String raw) { return new NullableText(raw); }
    }

    private static void assertValueRaw(NodeWalker.Access access, boolean present, Object raw, NodeKind kind) {
        assertEquals(present, access.present);
        assertEquals(raw, access.node);
        assertEquals(kind, access.kind);
    }

    @NodeValue
    static class EncodedList {
        final List<Integer> raw;
        EncodedList(List<Integer> raw) { this.raw = raw; }
        @ValueToRaw List<Integer> encode() { return raw; }
        @RawToValue static EncodedList decode(List<Integer> raw) { return new EncodedList(raw); }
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
