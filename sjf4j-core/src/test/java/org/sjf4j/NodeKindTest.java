package org.sjf4j;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeKind;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeKindTest {

    enum SampleEnum { A, B { @Override public String toString() { return "b"; } } }

    static class SampleJojo extends JsonObject {}

    static class SampleJajo extends JsonArray {}

    static class PlainPojo {
        public String name;
    }

    @Test
    void classifiesPlainJavaTypes() {
        assertEquals(NodeKind.VALUE_NULL, NodeKind.plainOf(void.class));
        assertEquals(NodeKind.VALUE_NULL, NodeKind.plainOf(Void.class));
        assertEquals(NodeKind.VALUE_STRING_CHARACTER, NodeKind.plainOf(char.class));
        assertEquals(NodeKind.VALUE_BOOLEAN, NodeKind.plainOf(boolean.class));
        assertEquals(NodeKind.VALUE_NUMBER, NodeKind.plainOf(int.class));
        assertEquals(NodeKind.VALUE_STRING, NodeKind.plainOf(String.class));
        assertEquals(NodeKind.VALUE_STRING_CHARACTER, NodeKind.plainOf(Character.class));
        assertEquals(NodeKind.VALUE_STRING_ENUM, NodeKind.plainOf(SampleEnum.class));
        assertEquals(NodeKind.VALUE_STRING_ENUM, NodeKind.plainOf(SampleEnum.B.getClass()));
        assertEquals(NodeKind.VALUE_STRING_CHARACTER, NodeKind.of('c'));
        assertEquals(NodeKind.VALUE_STRING_ENUM, NodeKind.of(SampleEnum.B));
        assertEquals(NodeKind.VALUE_NUMBER, NodeKind.plainOf(Integer.class));
        assertEquals(NodeKind.VALUE_BOOLEAN, NodeKind.plainOf(Boolean.class));
        assertEquals(NodeKind.OBJECT_MAP, NodeKind.plainOf(Collections.emptyMap().getClass()));
        assertEquals(NodeKind.OBJECT_JSON_OBJECT, NodeKind.plainOf(JsonObject.class));
        assertEquals(NodeKind.OBJECT_JOJO, NodeKind.plainOf(SampleJojo.class));
        assertEquals(NodeKind.ARRAY_LIST, NodeKind.plainOf(Arrays.asList(1).getClass()));
        assertEquals(NodeKind.ARRAY_JSON_ARRAY, NodeKind.plainOf(JsonArray.class));
        assertEquals(NodeKind.ARRAY_JAJO, NodeKind.plainOf(SampleJajo.class));
        assertEquals(NodeKind.ARRAY_ARRAY, NodeKind.plainOf(String[].class));
        assertEquals(NodeKind.ARRAY_SET, NodeKind.plainOf(Collections.singleton("x").getClass()));
        assertEquals(NodeKind.UNKNOWN, NodeKind.plainOf(Object.class));
        assertTrue(NodeKind.UNKNOWN.isUnknown());
        assertTrue(NodeKind.VALUE_CODEC_STRING.isValueCodec());
        assertTrue(NodeKind.VALUE_CODEC_MAP.isValue());
        assertTrue(NodeKind.VALUE_CODEC_LIST.isValue());
        assertFalse(NodeKind.VALUE_CODEC_MAP.isObject());
        assertFalse(NodeKind.VALUE_CODEC_LIST.isArray());
        assertFalse(NodeKind.VALUE_CODEC_MAP.isRaw());
        assertTrue(NodeKind.VALUE_STRING.isRaw());
        assertTrue(NodeKind.OBJECT_MAP.isRaw());
        assertFalse(NodeKind.OBJECT_POJO.isRaw());
    }

    @Test
    void declaresAllJsonShapesAndPreservesKindPredicates() {
        EnumSet<NodeKind> seen = EnumSet.noneOf(NodeKind.class);
        assertKinds(seen, JsonType.NULL, NodeKind.VALUE_NULL);
        assertKinds(seen, JsonType.STRING, NodeKind.VALUE_STRING, NodeKind.VALUE_STRING_CHARACTER,
                NodeKind.VALUE_STRING_ENUM, NodeKind.VALUE_STRING_EXTERNAL, NodeKind.VALUE_CODEC_STRING);
        assertKinds(seen, JsonType.NUMBER, NodeKind.VALUE_NUMBER, NodeKind.VALUE_NUMBER_EXTERNAL,
                NodeKind.VALUE_CODEC_NUMBER);
        assertKinds(seen, JsonType.BOOLEAN, NodeKind.VALUE_BOOLEAN, NodeKind.VALUE_BOOLEAN_EXTERNAL,
                NodeKind.VALUE_CODEC_BOOLEAN);
        assertKinds(seen, JsonType.OBJECT, NodeKind.OBJECT_MAP, NodeKind.OBJECT_JSON_OBJECT, NodeKind.OBJECT_JOJO,
                NodeKind.OBJECT_POJO, NodeKind.OBJECT_EXTERNAL);
        assertKinds(seen, JsonType.ARRAY, NodeKind.ARRAY_LIST, NodeKind.ARRAY_JSON_ARRAY, NodeKind.ARRAY_JAJO,
                NodeKind.ARRAY_ARRAY, NodeKind.ARRAY_SET, NodeKind.ARRAY_EXTERNAL);
        assertKinds(seen, JsonType.UNKNOWN, NodeKind.VALUE_CODEC_MAP, NodeKind.VALUE_CODEC_LIST, NodeKind.UNKNOWN,
                NodeKind.OPTIONAL, NodeKind.OPTIONAL_INT, NodeKind.OPTIONAL_LONG, NodeKind.OPTIONAL_DOUBLE);
        assertEquals(EnumSet.allOf(NodeKind.class), seen);
    }

    private static void assertKinds(EnumSet<NodeKind> seen, JsonType shape, NodeKind... kinds) {
        for (NodeKind kind : kinds) {
            assertTrue(seen.add(kind), kind.name());
            assertEquals(shape, kind.jsonType(), kind.name());
            assertEquals(shape == JsonType.STRING, kind.isString(), kind.name());
            assertEquals(shape == JsonType.NUMBER, kind.isNumber(), kind.name());
            assertEquals(shape == JsonType.BOOLEAN, kind.isBoolean(), kind.name());
            assertEquals(shape == JsonType.NULL, kind.isNull(), kind.name());
            assertEquals(shape == JsonType.OBJECT, kind.isObject(), kind.name());
            assertEquals(shape == JsonType.ARRAY, kind.isArray(), kind.name());
            assertEquals(shape == JsonType.OBJECT || shape == JsonType.ARRAY, kind.isContainer(), kind.name());
            boolean codec = kind.name().startsWith("VALUE_CODEC_");
            assertEquals(codec, kind.isValueCodec(), kind.name());
            assertEquals(shape.isValue() || codec, kind.isValue(), kind.name());
            assertEquals(kind == NodeKind.UNKNOWN, kind.isUnknown(), kind.name());
            assertEquals(kind.name().startsWith("OPTIONAL"), kind.isOptional(), kind.name());
            assertEquals(kind == NodeKind.VALUE_STRING || kind == NodeKind.VALUE_NUMBER
                    || kind == NodeKind.VALUE_BOOLEAN || kind == NodeKind.VALUE_NULL
                    || kind == NodeKind.OBJECT_MAP || kind == NodeKind.ARRAY_LIST, kind.isRaw(), kind.name());
        }
    }

    @Test
    void classifiesOptionalRepresentationsIndependentlyOfPresence() {
        assertEquals(NodeKind.UNKNOWN, NodeKind.plainOf(Optional.class));
        assertEquals(NodeKind.UNKNOWN, NodeKind.plainOf(OptionalInt.class));
        assertEquals(NodeKind.UNKNOWN, NodeKind.plainOf(OptionalLong.class));
        assertEquals(NodeKind.UNKNOWN, NodeKind.plainOf(OptionalDouble.class));
        assertEquals(NodeKind.OPTIONAL, NodeKind.of(Optional.of("x")));
        assertEquals(NodeKind.OPTIONAL, NodeKind.of(Optional.empty()));
        assertEquals(NodeKind.OPTIONAL_INT, NodeKind.of(OptionalInt.of(1)));
        assertEquals(NodeKind.OPTIONAL_INT, NodeKind.of(OptionalInt.empty()));
        assertEquals(NodeKind.OPTIONAL_LONG, NodeKind.of(OptionalLong.of(1L)));
        assertEquals(NodeKind.OPTIONAL_LONG, NodeKind.of(OptionalLong.empty()));
        assertEquals(NodeKind.OPTIONAL_DOUBLE, NodeKind.of(OptionalDouble.of(1.5)));
        assertEquals(NodeKind.OPTIONAL_DOUBLE, NodeKind.of(OptionalDouble.empty()));
    }

    @Test
    void derivesAtomicCodecKindsFromRawShapes() {
        assertEquals(NodeKind.VALUE_CODEC_STRING, NodeKind.ofCodec(JsonType.STRING));
        assertEquals(NodeKind.VALUE_CODEC_NUMBER, NodeKind.ofCodec(JsonType.NUMBER));
        assertEquals(NodeKind.VALUE_CODEC_BOOLEAN, NodeKind.ofCodec(JsonType.BOOLEAN));
        assertEquals(NodeKind.VALUE_CODEC_MAP, NodeKind.ofCodec(JsonType.OBJECT));
        assertEquals(NodeKind.VALUE_CODEC_LIST, NodeKind.ofCodec(JsonType.ARRAY));
        for (JsonType shape : new JsonType[]{JsonType.INTEGER, JsonType.NULL, JsonType.UNKNOWN}) {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> NodeKind.ofCodec(shape));
        }
    }

    @Test
    void classifiesManagedValues() {
        assertEquals(NodeKind.VALUE_NULL, NodeKind.of(null));
        assertEquals(NodeKind.OBJECT_POJO, NodeKind.of(new PlainPojo()));
        assertEquals(NodeKind.VALUE_CODEC_STRING, NodeKind.of(URI.create("https://example.com")));
    }

}
