package org.sjf4j.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.JsonType;
import org.sjf4j.NodeKind;
import org.sjf4j.annotation.node.NodeProperty;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.OptionalDouble;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OptionalValidationTest {
    private static SchemaPlan plan(String json) {
        return JsonSchema.fromJson(json).formulate();
    }

    @Test
    void instancePreservesOriginalAndReusesLeafWithoutStaleRawValue() {
        Object wrapped = Optional.of(OptionalInt.of(7));
        Instance leaf = Instance.infer(null);
        assertSame(leaf, Instance.infer(wrapped, leaf));
        assertSame(wrapped, leaf.node());
        assertEquals(7, leaf.raw());
        assertEquals(JsonType.NUMBER, leaf.jsonType());
        assertFalse(leaf.kind().isValueCodec());

        Object empty = Optional.of(OptionalLong.empty());
        assertSame(leaf, Instance.infer(empty, leaf));
        assertSame(empty, leaf.node());
        assertNull(leaf.raw());
        assertEquals(JsonType.NULL, leaf.jsonType());
        assertFalse(leaf.kind().isValueCodec());

        assertSame(leaf, Instance.infer("plain", leaf));
        assertEquals("plain", leaf.node());
        assertEquals("plain", leaf.raw());
        assertEquals(JsonType.STRING, leaf.jsonType());
        assertSame(leaf, Instance.infer('x', leaf));
        assertEquals(NodeKind.VALUE_STRING_CHARACTER, leaf.kind());
        assertSame(leaf, Instance.infer(Thread.State.NEW, leaf));
        assertEquals(NodeKind.VALUE_STRING_ENUM, leaf.kind());
        assertSame(leaf, Instance.infer(1, leaf));
        assertEquals(NodeKind.VALUE_NUMBER, leaf.kind());

        JsonObject object = JsonObject.of("x", 1);
        Object container = Optional.of(Optional.of(object));
        Instance instance = Instance.infer(container);
        assertSame(container, instance.node());
        assertSame(object, instance.raw());
        assertEquals(JsonType.OBJECT, instance.jsonType());
        assertFalse(instance.kind().isValueCodec());

        Bean bean = new Bean();
        Object wrappedBean = Optional.of(Optional.of(bean));
        Instance pojo = Instance.infer(wrappedBean, leaf);
        assertNotSame(leaf, pojo);
        assertSame(wrappedBean, pojo.node());
        assertSame(bean, pojo.raw());
        assertEquals(NodeKind.OBJECT_POJO, pojo.kind());
        assertSame(org.sjf4j.meta.TypeRegistry.registerTypeInfo(Bean.class), pojo.typeInfo());
    }

    @Test
    void scalarKeywordsInterpretOptionalContents() {
        SchemaPlan number = plan("{\"type\":\"integer\",\"minimum\":2,"
                + "\"exclusiveMaximum\":8,\"multipleOf\":2}");
        for (Object value : Arrays.asList(Optional.of(4), OptionalInt.of(4),
                OptionalLong.of(4), OptionalDouble.of(4), Optional.of(OptionalInt.of(4)))) {
            assertTrue(number.isValid(value));
        }
        assertFalse(number.isValid(OptionalDouble.of(4.5)));
        assertFalse(number.isValid(OptionalLong.of(8)));
        assertFalse(number.isValid(OptionalInt.of(3)));
        assertFalse(number.isValid(OptionalInt.empty()));
        assertFalse(plan("{\"minimum\":5}").isValid(OptionalInt.of(4)));

        SchemaPlan string = plan("{\"type\":\"string\",\"minLength\":2,\"maxLength\":4,"
                + "\"pattern\":\"^a\",\"enum\":[\"abc\",\"abcd\"],\"const\":\"abc\"}");
        assertTrue(string.isValid(Optional.of(Optional.of("abc"))));
        assertFalse(string.isValid(Optional.of("abcd")));
        assertFalse(plan("{\"pattern\":\"^a\"}").isValid(Optional.of("b")));
        assertTrue(plan("{\"type\":\"boolean\",\"const\":false}").isValid(Optional.of(false)));

        SchemaPlan nil = plan("{\"type\":\"null\",\"enum\":[null],\"const\":null}");
        for (Object value : Arrays.asList(null, Optional.empty(), OptionalInt.empty(),
                OptionalLong.empty(), OptionalDouble.empty(), Optional.of(Optional.empty()))) {
            assertTrue(nil.isValid(value));
        }
        assertFalse(nil.isValid(Optional.of(false)));
    }

    public static class Bean {
        public Optional<String> name = Optional.of("Ada");
        public OptionalInt age = OptionalInt.of(20);
        public Optional<Optional<String>> nil = Optional.of(Optional.empty());
        @NodeProperty(valueFormat = "epochMillis")
        public Instant timestamp = Instant.EPOCH;
    }

    public static class Jojo extends JsonObject {
        public OptionalInt age = OptionalInt.of(20);
    }

    @Test
    void wrappedObjectsPreservePresenceAndPropertyMetadata() {
        SchemaPlan schema = plan("{\"type\":\"object\",\"required\":[\"name\",\"nil\"],"
                + "\"properties\":{\"name\":{\"type\":\"string\"},"
                + "\"nil\":{\"type\":\"null\"},\"timestamp\":{\"type\":\"integer\"}},"
                + "\"patternProperties\":{\"^age$\":{\"minimum\":18}},"
                + "\"unevaluatedProperties\":false}");
        Bean bean = new Bean();
        Object wrapped = Optional.of(Optional.of(bean));
        assertTrue(schema.isValid(wrapped));
        assertTrue(schema.validate(wrapped).isValid());
        bean.age = OptionalInt.of(17);
        ValidationResult result = schema.validate(wrapped);
        assertFalse(result.isValid());
        assertEquals("/age", result.getErrors().get(0).getInstancePs().rootedPointerExpr());
        bean.age = OptionalInt.of(20);
        bean.name = Optional.empty();
        assertFalse(schema.isValid(wrapped));
        assertTrue(plan("{\"required\":[\"name\"]}").isValid(wrapped));

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("nil", Optional.empty());
        assertTrue(plan("{\"required\":[\"nil\"],\"minProperties\":1}").isValid(Optional.of(map)));
        assertFalse(plan("{\"required\":[\"missing\"]}").isValid(Optional.of(map)));
        assertFalse(plan("{\"dependentRequired\":{\"nil\":[\"missing\"]}}").isValid(Optional.of(map)));
        assertFalse(plan("{\"propertyNames\":{\"pattern\":\"^x\"}}").isValid(Optional.of(map)));
        assertFalse(plan("{\"unevaluatedProperties\":false}").isValid(Optional.of(map)));

        Jojo jojo = new Jojo();
        jojo.put("extra", Optional.of("text"));
        assertTrue(plan("{\"properties\":{\"age\":{\"type\":\"integer\"}},"
                + "\"unevaluatedProperties\":{\"type\":\"string\"}}").isValid(Optional.of(jojo)));
        jojo.put("extra", OptionalInt.of(3));
        assertFalse(plan("{\"properties\":{\"age\":true},"
                + "\"unevaluatedProperties\":{\"type\":\"string\"}}").isValid(Optional.of(jojo)));
    }

    @Test
    void arrayKeywordsUseJsonEqualityAndLogicalItems() {
        List<Object> values = Arrays.asList(OptionalInt.of(1), Optional.of("two"), Optional.empty());
        Object wrapped = Optional.of(Optional.of(values));
        SchemaPlan schema = plan("{\"type\":\"array\",\"minItems\":3,\"maxItems\":3,"
                + "\"prefixItems\":[{\"type\":\"integer\"},{\"type\":\"string\"}],"
                + "\"contains\":{\"type\":\"null\"},\"minContains\":1,\"maxContains\":1,"
                + "\"uniqueItems\":true,\"unevaluatedItems\":false}");
        assertTrue(schema.isValid(wrapped));
        assertTrue(schema.validate(wrapped).isValid());
        assertFalse(schema.isValid(Optional.of(Arrays.asList(OptionalInt.of(1), "two", 3))));
        assertFalse(plan("{\"items\":{\"type\":\"integer\"}}").isValid(wrapped));
        SchemaPlan unique = plan("{\"uniqueItems\":true}");
        assertFalse(unique.isValid(Optional.of(Arrays.asList(OptionalInt.of(1), 1L))));
        assertFalse(unique.isValid(Optional.of(Arrays.asList(Optional.empty(), null))));
        assertFalse(unique.isValid(Optional.of(Arrays.asList(
                Optional.of(JsonObject.of("x", OptionalLong.of(1))), JsonObject.of("x", 1)))));
        assertTrue(unique.isValid(Optional.of(JsonArray.of(OptionalInt.of(1), "1", Optional.empty()))));
    }

    @Test
    void optionalLayersDoNotConsumeSchemaDepthOrChangePaths() {
        SchemaPlan schema = plan("{\"type\":\"object\",\"properties\":{\"items\":"
                + "{\"type\":\"array\",\"items\":{\"type\":\"integer\"}}}}");
        ValidationOptions options = ValidationOptions.builder().maxEvaluationDepth(3).build();
        Map<String, Object> object = Collections.singletonMap("items",
                Optional.of(Optional.of(Arrays.asList(OptionalInt.of(1), OptionalLong.of(2)))));
        Object wrapped = Optional.of(Optional.of(object));
        assertTrue(schema.isValid(wrapped, options));
        assertFalse(schema.isValid(wrapped, ValidationOptions.builder().maxEvaluationDepth(2).build()));
        ValidationResult result = schema.validate(Optional.of(Collections.singletonMap("items",
                Optional.of(Arrays.asList(OptionalInt.of(1), Optional.of("bad"))))), options);
        assertFalse(result.isValid());
        assertEquals("/items/1", result.getLastError().getInstancePs().rootedPointerExpr());
    }

    @Test
    void wrappedCodecsRetainAtomicSemanticsAndEncodedAssertions() {
        SchemaValidationTest.StringValue scalar = new SchemaValidationTest.StringValue();
        Object wrapped = Optional.of(Optional.of(scalar));
        Instance instance = Instance.infer(wrapped);
        assertSame(wrapped, instance.node());
        assertTrue(instance.kind().isValueCodec());
        assertEquals(JsonType.STRING, instance.jsonType());
        assertEquals(NodeKind.VALUE_CODEC_STRING, instance.kind());
        assertEquals("value", instance.raw());
        assertTrue(plan("{\"type\":\"string\",\"const\":\"value\"}").isValid(wrapped));

        Object map = Optional.of(new SchemaValidationTest.MapValue());
        assertTrue(plan("{\"const\":{}}").isValid(map));
        assertFalse(plan("{\"type\":\"object\"}").isValid(map));
        assertTrue(plan("{\"properties\":{\"name\":false}}").isValid(map));
        Object list = Optional.of(new SchemaValidationTest.ListValue());
        assertTrue(plan("{\"const\":[] }").isValid(list));
        assertFalse(plan("{\"type\":\"array\"}").isValid(list));

        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
        assertTrue(plan("{\"type\":\"string\",\"format\":\"uuid\"}").isValid(Optional.of(uuid), true));
    }
}
