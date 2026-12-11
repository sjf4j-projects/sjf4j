package org.sjf4j.value;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.exception.BindingException;
import org.sjf4j.Sjf4j;
import org.sjf4j.NodeConfig;
import org.sjf4j.node.NodeMapper;
import org.sjf4j.annotation.node.NodeCreator;
import org.sjf4j.annotation.node.NodeProperty;
import org.sjf4j.annotation.node.NodeValue;

import java.util.Map;
import java.util.List;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class ValueSetTest {

    public static final class InstantCreator {
        public final Instant time;

        @NodeCreator
        public InstantCreator(@NodeProperty("time") Instant time) {
            this.time = time;
        }
    }

    @Test
    void creatorArgumentWithoutExplicitCodecUsesIncomingShape() {
        Instant expected = Instant.parse("2024-01-01T10:00:00Z");
        NodeConfig preferredEpoch = new NodeConfig(Map.of(Instant.class, "epochMillis"));

        InstantCreator fromString = (InstantCreator) NodeMapper.convert(
                Map.of("time", expected.toString()), InstantCreator.class, false, preferredEpoch);
        InstantCreator fromNumber = (InstantCreator) NodeMapper.convert(
                Map.of("time", expected.toEpochMilli()), InstantCreator.class, false, NodeConfig.DEFAULT);

        assertEquals(expected, fromString.time);
        assertEquals(expected, fromNumber.time);
    }

    private static ValueInfo info(String format, Class<?> rawClass) {
        return new ValueInfo(format, Instant.class, rawClass, null, null, null, null);
    }

    @Test
    void derivesAndRetainsAtomicCodecKind() {
        Class<?>[] rawClasses = {String.class, Long.class, Boolean.class, Map.class, List.class};
        JsonType[] rawTypes = {JsonType.STRING, JsonType.NUMBER, JsonType.BOOLEAN, JsonType.OBJECT, JsonType.ARRAY};
        NodeKind[] kinds = {NodeKind.VALUE_CODEC_STRING, NodeKind.VALUE_CODEC_NUMBER,
                NodeKind.VALUE_CODEC_BOOLEAN, NodeKind.VALUE_CODEC_MAP, NodeKind.VALUE_CODEC_LIST};
        for (int i = 0; i < rawClasses.length; i++) {
            ValueInfo value = info("format", rawClasses[i]);
            assertEquals(rawTypes[i], value.rawJsonType);
            assertEquals(kinds[i], value.nodeKind);
            assertTrue(value.nodeKind.isValueCodec());
            assertFalse(value.nodeKind.isContainer());
            ValueInfo adapted = new ValueInfo(Instant.class, value);
            assertSame(value.nodeKind, adapted.nodeKind);
            assertSame(value.rawJsonType, adapted.rawJsonType);
        }
        assertEquals(NodeKind.UNKNOWN, info("invalid", Object.class).nodeKind);
    }

    @Test
    void selectsFirstInShapeWhenPreferredFormatIsAbsentOrUnmatched() {
        ValueInfo iso = info("iso", String.class);
        ValueInfo millis = info("epochMillis", Long.class);
        ValueInfo seconds = info("epochSeconds", Long.class);
        ValueSet set = new ValueSet(iso).append(millis, false).append(seconds, false);

        assertSame(iso, set.defaultInfo);
        assertTrue(set.multiples);
        assertArrayEquals(new ValueInfo[]{iso}, set.stringInfos);
        assertArrayEquals(new ValueInfo[]{millis, seconds}, set.numberInfos);
        assertSame(iso, set.selectForRead(JsonType.STRING, "epochMillis"));
        assertSame(millis, set.selectForRead(JsonType.NUMBER, "missing"));
        assertSame(millis, set.selectForRead(JsonType.NUMBER, null));
        assertSame(seconds, set.selectForRead(JsonType.NUMBER, "epochSeconds"));
        assertSame(iso, set.forWrite(null));
        assertSame(seconds, set.forWrite("epochSeconds"));
        assertThrows(BindingException.class, () -> set.forWrite("missing"));
        assertThrows(BindingException.class, () -> set.selectForRead(JsonType.BOOLEAN, null));
    }

    @Test
    void registeredDefaultPrecedesFirstWithinSameRawShape() {
        ValueInfo seconds = info("seconds", Long.class);
        ValueInfo millis = info("millis", Long.class);
        ValueSet set = new ValueSet(seconds).append(millis, true);
        assertFalse(set.multiples);
        assertSame(millis, set.defaultInfo);
        assertSame(millis, set.selectForRead(JsonType.NUMBER, null));
        assertSame(millis, set.selectForRead(JsonType.INTEGER, "unknown"));
        assertSame(millis, set.selectForRead(JsonType.NUMBER, "unknown"));
        assertSame(seconds, set.selectForRead(JsonType.NUMBER, "seconds"));
        assertSame(millis, set.selectForRead(JsonType.NUMBER, "millis"));
        assertThrows(BindingException.class,
                () -> set.append(info("millis", String.class), false));
    }

    @Test
    void registeredDefaultIsUsedOnlyForMatchingInputShape() {
        ValueInfo text = info("text", String.class);
        ValueInfo firstNumber = info("firstNumber", Long.class);
        ValueInfo defaultNumber = info("defaultNumber", Long.class);
        ValueSet set = new ValueSet(text).append(firstNumber, false).append(defaultNumber, true);

        assertTrue(set.multiples);
        assertSame(defaultNumber, set.selectForRead(JsonType.NUMBER, null));
        assertSame(defaultNumber, set.selectForRead(JsonType.NUMBER, "missing"));
        assertSame(firstNumber, set.selectForRead(JsonType.INTEGER, "firstNumber"));
        assertSame(text, set.selectForRead(JsonType.STRING, "defaultNumber"));
    }

    @Test
    void structuralRawRepresentationsAreIndexedByJsonType() {
        ValueInfo object = info("object", Map.class);
        ValueInfo array = info("array", List.class);
        ValueInfo bool = info("boolean", Boolean.class);
        ValueSet set = new ValueSet(object).append(array, false).append(bool, false);
        assertSame(object, set.selectForRead(JsonType.OBJECT, null));
        assertSame(array, set.selectForRead(JsonType.ARRAY, "object"));
        assertSame(bool, set.selectForRead(JsonType.BOOLEAN, null));
    }

    @Test
    void instantReadsEitherShapeAndConfigurationOnlyPrefersMatchingInput() {
        Instant expected = Instant.parse("2024-01-01T10:00:00Z");
        String iso = "\"" + expected + "\"";
        long millis = expected.toEpochMilli();
        Sjf4j defaults = Sjf4j.builder().build();
        Sjf4j epoch = Sjf4j.builder().valueFormat(Instant.class, "epochMillis").build();

        assertEquals(expected, defaults.fromJson(iso, Instant.class));
        assertEquals(expected, defaults.fromJson(String.valueOf(millis), Instant.class));
        assertEquals(expected, epoch.fromJson(iso, Instant.class));
        assertEquals(expected, epoch.fromJson(String.valueOf(millis), Instant.class));

        assertEquals(iso, defaults.toJsonString(expected));
        assertEquals(String.valueOf(millis), epoch.toJsonString(expected));

        assertEquals(expected, NodeMapper.convert(millis, Instant.class, false, NodeConfig.DEFAULT));
        assertEquals(expected, NodeMapper.convert(expected.toString(), Instant.class,
                false, new NodeConfig(Map.of(Instant.class, "epochMillis"))));
    }

    public static final class NullTagged {
        public final String origin;

        public NullTagged(String origin) {
            this.origin = origin;
        }
    }

    private static ValueCodec<NullTagged, Long> nullTaggedCodec(String name) {
        return new ValueCodec<NullTagged, Long>() {
            @Override
            public Long valueToRaw(NullTagged value) { return 1L; }

            @Override
            public NullTagged rawToValue(Long raw) {
                if (raw == null) throw new AssertionError("null reached codec");
                return new NullTagged(name + "-number");
            }

            @Override
            public Class<NullTagged> valueClazz() { return NullTagged.class; }

            @Override
            public Class<Long> rawClazz() { return Long.class; }
        };
    }

    public interface FirstNullCodec {
        @NodeValue(format = "first")
        public static final ValueCodec<NullTagged, Long> FIRST = nullTaggedCodec("first");
    }

    public interface DefaultNullCodec {
        @NodeValue(format = "second", defaultCodec = true)
        public static final ValueCodec<NullTagged, Long> SECOND = nullTaggedCodec("default");
    }

    @Test
    void singleShapeNullBypassesCodecAndNumberUsesLaterForcedDefault() {
        // Register in separate holders: defaultCodec wins only on the second registration.
        ValueRegistry.register(FirstNullCodec.FIRST, "first", false);
        ValueRegistry.register(DefaultNullCodec.SECOND, "second", true);

        Sjf4j defaults = Sjf4j.builder().build();
        assertNull(defaults.fromJson("null", NullTagged.class));
        assertEquals("default-number", defaults.fromJson("7", NullTagged.class).origin);

        Sjf4j preferred = Sjf4j.builder().valueFormat(NullTagged.class, "first").build();
        assertEquals("first-number", preferred.fromJson("7", NullTagged.class).origin);
        assertNull(preferred.fromJson("null", NullTagged.class));
    }
}
