package org.sjf4j;

import org.junit.jupiter.api.Test;
import org.sjf4j.annotation.node.OneOf;
import org.sjf4j.annotation.node.OneOfCase;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.annotation.node.RawToValue;

import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;

import java.net.URI;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonTypeTest {
    static class PlainPojo { public String name; }

    @OneOf(cases = {@OneOfCase(type = PolyObj.class), @OneOfCase(type = PolyArr.class)})
    interface PolymorphicType {}

    static class PolyObj extends JsonObject implements PolymorphicType {}
    static class PolyArr extends JsonArray implements PolymorphicType {}

    @NodeValue
    static final class ScalarValue {
        @ValueToRaw public String toRaw() { return "abc"; }
        @RawToValue public static ScalarValue fromRaw(String raw) { return new ScalarValue(); }
    }

    @NodeValue
    static final class NumberValue {
        @ValueToRaw public Integer toRaw() { return 12; }
        @RawToValue public static NumberValue fromRaw(Integer raw) { return new NumberValue(); }
    }

    @NodeValue
    static final class BooleanValue {
        @ValueToRaw public Boolean toRaw() { return true; }
        @RawToValue public static BooleanValue fromRaw(Boolean raw) { return new BooleanValue(); }
    }

    @NodeValue
    static final class MapValue {
        @ValueToRaw public Map<String, Object> toRaw() { return Map.of("name", "Alice"); }
        @RawToValue public static MapValue fromRaw(Map<String, Object> raw) { return new MapValue(); }
    }

    @NodeValue
    static final class ListValue {
        @ValueToRaw public List<Object> toRaw() { return List.of("abc"); }
        @RawToValue public static ListValue fromRaw(List<Object> raw) { return new ListValue(); }
    }

    @Test
    void classifiesScalarValueBindingsWithoutExposingContainerEncodings() {
        assertEquals(NodeKind.VALUE_CODEC_STRING, NodeKind.of(new ScalarValue()));
        assertEquals(NodeKind.VALUE_CODEC_NUMBER, NodeKind.of(new NumberValue()));
        assertEquals(NodeKind.VALUE_CODEC_BOOLEAN, NodeKind.of(new BooleanValue()));
        assertEquals(NodeKind.VALUE_CODEC_MAP, NodeKind.of(new MapValue()));
        assertEquals(NodeKind.VALUE_CODEC_LIST, NodeKind.of(new ListValue()));
        assertEquals(JsonType.STRING, JsonType.of(new ScalarValue()));
        assertEquals(JsonType.NUMBER, JsonType.of(new NumberValue()));
        assertEquals(JsonType.BOOLEAN, JsonType.of(new BooleanValue()));
        assertEquals(JsonType.UNKNOWN, JsonType.of(new MapValue()));
        assertEquals(JsonType.UNKNOWN, JsonType.of(new ListValue()));
        assertEquals(JsonType.STRING, NodeKind.VALUE_CODEC_STRING.jsonType());
        assertEquals(JsonType.NUMBER, NodeKind.VALUE_CODEC_NUMBER.jsonType());
        assertEquals(JsonType.BOOLEAN, NodeKind.VALUE_CODEC_BOOLEAN.jsonType());
        assertEquals(JsonType.UNKNOWN, NodeKind.VALUE_CODEC_MAP.jsonType());
        assertEquals(JsonType.UNKNOWN, NodeKind.VALUE_CODEC_LIST.jsonType());
        assertEquals(JsonType.OBJECT, JsonType.rawOf(MapValue.class));
        assertEquals(JsonType.ARRAY, JsonType.rawOf(ListValue.class));
    }

    @Test
    void resolvesOptionalLogicalShapes() {
        assertEquals(JsonType.NULL, JsonType.of(Optional.empty()));
        assertEquals(JsonType.NULL, JsonType.of(Optional.of(Optional.empty())));
        assertEquals(JsonType.STRING, JsonType.of(Optional.of("x")));
        assertEquals(JsonType.OBJECT, JsonType.of(Optional.of(new PlainPojo())));
        assertEquals(JsonType.ARRAY, JsonType.of(Optional.of(Arrays.asList(1, 2))));
        assertEquals(JsonType.BOOLEAN, JsonType.of(Optional.of(true)));
        assertEquals(JsonType.NUMBER, JsonType.of(Optional.of(OptionalInt.of(1))));
        assertEquals(JsonType.NUMBER, JsonType.of(OptionalLong.of(1L)));
        assertEquals(JsonType.NUMBER, JsonType.of(OptionalDouble.of(1.5)));
        assertEquals(JsonType.NULL, JsonType.of(OptionalInt.empty()));
        assertEquals(JsonType.NULL, JsonType.of(OptionalLong.empty()));
        assertEquals(JsonType.NULL, JsonType.of(OptionalDouble.empty()));
        assertEquals(JsonType.UNKNOWN, JsonType.of(Optional.of(new MapValue())));
        assertEquals(JsonType.STRING, JsonType.of(Optional.of(new ScalarValue())));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(Optional.class));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(OptionalInt.class));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(OptionalLong.class));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(OptionalDouble.class));
    }

    @Test
    void logicalNullPredicateMatchesShapeClassification() {
        Object[] values = {null, Optional.empty(), Optional.of(Optional.empty()),
                OptionalInt.empty(), OptionalLong.empty(), OptionalDouble.empty(),
                OptionalInt.of(0), OptionalLong.of(0), OptionalDouble.of(0),
                Optional.of(Optional.of("x")), new Object(), new PlainPojo(),
                new ScalarValue(), new NumberValue(), new BooleanValue(), new MapValue(), new ListValue(),
                new JsonObject(), new JsonArray(), new int[0], new Object[0],
                Map.of(), List.of(), java.util.Set.of(), "x", 1, false, 'a', JsonType.NULL};
        for (Object value : values) {
            assertEquals(JsonType.of(value).isNull(), JsonType.isNull(value));
        }
    }

    @Test
    void resolvesDeeplyNestedOptionalShapesWithoutRecursion() {
        Object value = OptionalDouble.of(1.5);
        Object empty = Optional.empty();
        Object atomic = new MapValue();
        for (int i = 0; i < 10_000; i++) {
            value = Optional.of(value);
            empty = Optional.of(empty);
            atomic = Optional.of(atomic);
        }
        assertEquals(JsonType.NUMBER, JsonType.of(value));
        assertEquals(JsonType.NULL, JsonType.of(empty));
        assertEquals(JsonType.UNKNOWN, JsonType.of(atomic));
    }

    @Test
    void classifiesNodeKindsValuesAndSchemaTypes() {
        assertEquals(JsonType.OBJECT, NodeKind.OBJECT_MAP.jsonType());
        assertEquals(JsonType.ARRAY, NodeKind.ARRAY_LIST.jsonType());
        assertEquals(JsonType.STRING, NodeKind.VALUE_STRING.jsonType());
        assertEquals(JsonType.NUMBER, NodeKind.VALUE_NUMBER.jsonType());
        assertEquals(JsonType.BOOLEAN, NodeKind.VALUE_BOOLEAN.jsonType());
        assertEquals(JsonType.NULL, NodeKind.VALUE_NULL.jsonType());
        assertEquals(JsonType.UNKNOWN, NodeKind.UNKNOWN.jsonType());

        assertEquals(JsonType.OBJECT, JsonType.of(new PlainPojo()));
        assertEquals(JsonType.ARRAY, JsonType.of(Arrays.asList(1, 2)));
        assertEquals(JsonType.STRING, JsonType.of("text"));
        assertEquals(JsonType.NUMBER, JsonType.of(12));
        assertEquals(JsonType.BOOLEAN, JsonType.of(true));
        assertEquals(JsonType.NULL, JsonType.of(null));

        assertEquals(JsonType.OBJECT, JsonType.rawOf(PlainPojo.class));
        assertEquals(JsonType.ARRAY, JsonType.rawOf(String[].class));
        assertEquals(JsonType.STRING, JsonType.rawOf(URI.class));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(PolymorphicType.class));
        assertEquals(JsonType.UNKNOWN, JsonType.rawOf(Object.class));

        assertEquals(JsonType.OBJECT, JsonType.ofSchema("object"));
        assertEquals(JsonType.ARRAY, JsonType.ofSchema("array"));
        assertEquals(JsonType.STRING, JsonType.ofSchema("string"));
        assertEquals(JsonType.NUMBER, JsonType.ofSchema("number"));
        assertEquals(JsonType.INTEGER, JsonType.ofSchema("integer"));
        assertEquals(JsonType.BOOLEAN, JsonType.ofSchema("boolean"));
        assertEquals(JsonType.NULL, JsonType.ofSchema("null"));
        assertThrows(Exception.class, () -> JsonType.ofSchema("wat"));

        assertTrue(JsonType.OBJECT.isObject());
        assertTrue(JsonType.ARRAY.isArray());
        assertTrue(JsonType.STRING.isValue());
        assertTrue(JsonType.STRING.isString());
        assertTrue(JsonType.NUMBER.isNumber());
        assertTrue(JsonType.INTEGER.isNumber());
        assertTrue(JsonType.BOOLEAN.isBoolean());
        assertTrue(JsonType.NULL.isNull());
        assertTrue(JsonType.UNKNOWN.isUnknown());
        assertFalse(JsonType.OBJECT.isValue());
    }
}
