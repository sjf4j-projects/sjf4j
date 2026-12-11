package org.sjf4j.testbench.schema;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.Nodes;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.node.NodeValue;
import org.sjf4j.annotation.node.NodeObject;
import org.sjf4j.annotation.node.RawToValue;
import org.sjf4j.annotation.node.ValueToRaw;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;
import org.sjf4j.schema.JsonSchema;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A logical NodeValue is atomic even when its raw encoding is a container. */
public class CompiledValidatorValueBindingTest {
    private static final String SCHEMA =
            "{\"type\":\"object\",\"maxProperties\":1,\"required\":[\"name\"],"
            + "\"properties\":{\"name\":{\"type\":\"string\",\"minLength\":2}}}";

    @NodeValue
    public static final class MapValue {
        private final Map<String, Object> raw;

        public MapValue(Map<String, Object> raw) {
            this.raw = raw;
        }

        @RawToValue
        public static MapValue fromRaw(Map<String, Object> raw) {
            return new MapValue(raw);
        }

        @ValueToRaw
        public Map<String, Object> toRaw() {
            return raw;
        }
    }

    @NodeValue
    public static final class ListValue {
        @ValueToRaw
        public List<Object> toRaw() { return List.of("abc"); }

        @RawToValue
        public static ListValue fromRaw(List<Object> raw) { return new ListValue(); }
    }

    @NodeValue
    public static final class StringValue {
        private final String raw;
        private int encodes;
        public StringValue(String raw) { this.raw = raw; }
        @ValueToRaw public String toRaw() { encodes++; return raw; }
        @RawToValue public static StringValue fromRaw(String raw) { return new StringValue(raw); }
    }

    @NodeObject
    public static class Holder {
        private Object items;
        public Holder() {}
        public Holder(Object items) { this.items = items; }
        public Object getItems() { return items; }
    }

    @CompiledValidator(fallback = false)
    public interface Validator {
        @ValidJsonSchema(SCHEMA)
        boolean object(Object value);

        @ValidJsonSchema(SCHEMA)
        boolean wrapped(MapValue value);

        @ValidJsonSchema("{\"required\":[\"name\"]}")
        boolean untypedRequired(Object value);

        @ValidJsonSchema("{\"type\":\"array\",\"minItems\":1}")
        boolean array(Object value);

        @ValidJsonSchema("{\"type\":\"string\"}")
        boolean string(Object value);

        @ValidJsonSchema("{\"type\":\"object\",\"properties\":"
                + "{\"items\":{\"type\":\"array\",\"minItems\":1}}}")
        boolean nested(Holder value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"type\":\"array\",\"minItems\":1}}}")
        boolean nestedDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"type\":\"object\"}}}")
        boolean objectDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"anyOf\":[{\"type\":\"object\"},{\"type\":\"array\"}]}}}")
        boolean anyOfDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"if\":{\"type\":\"object\"},\"then\":false,\"else\":true}}}")
        boolean conditionalDynamic(Object value);

        @ValidJsonSchema("{\"patternProperties\":{\"^x\":{\"type\":\"object\"}},"
                + "\"additionalProperties\":{\"type\":\"array\"}}")
        boolean patternDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"const\":{\"name\":\"Alice\"}}}}")
        boolean literalDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"type\":\"null\"}}}")
        boolean nullDynamic(Object value);

        @ValidJsonSchema("{\"properties\":{\"items\":{\"type\":\"object\","
                + "\"properties\":{\"child\":{\"type\":\"number\"}},"
                + "\"not\":{\"type\":\"array\"}}}}")
        boolean nestedKind(Object value);

        @ValidJsonSchema("{\"type\":\"array\",\"items\":{\"allOf\":["
                + "{\"type\":\"string\",\"minLength\":2},{\"pattern\":\"^a\"}]}}")
        boolean stringItems(List<Object> value);

        @ValidJsonSchema("{\"prefixItems\":[true,{\"type\":\"string\",\"minLength\":2}],\"items\":false}")
        boolean prefix(Object[] value);

        @ValidJsonSchema("{\"contains\":{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"number\"}]}}")
        boolean contains(Object value);

        @ValidJsonSchema("{\"items\":{\"anyOf\":[{\"type\":\"object\"},{\"type\":\"array\"}]}}")
        boolean structuralItems(Object value);

        @ValidJsonSchema("{\"items\":{\"anyOf\":[{\"const\":null},{\"enum\":[{\"name\":\"Alice\"},\"abc\"]}]}}")
        boolean literalItems(Object value);

        @ValidJsonSchema("{\"items\":{\"type\":\"null\"}}")
        boolean nullItems(Object value);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Test
    void normalizesObjectAndDeclaredValueBindings() {
        Validator compiled = CompiledInstances.create(Validator.class);
        for (Map raw : new Map[]{
                Map.of("name", "Alice"),
                Map.of("name", "x"),
                Map.of("missing", 1),
                Map.of("name", "Alice", "extra", 1),
                new LinkedHashMap<String, Object>()
        }) {
            MapValue value = new MapValue(raw);
            boolean expected = JsonSchema.fromJson(SCHEMA).formulate().isValid(value);
            assertEquals(expected, compiled.object(value));
            assertEquals(expected, compiled.wrapped(value));
            // The Map encoding is a leaf representation, not traversable OBNT.
            assertEquals(false, expected);
        }
    }

    @Test
    void valueBindingsRemainLeavesEvenWithContainerRawEncodings() {
        Validator compiled = CompiledInstances.create(Validator.class);
        MapValue wrapped = new MapValue(Map.of("name", "Alice"));
        MapValue missing = new MapValue(Map.of("missing", 1));

        // Raw Map itself is traversable; a Map-valued @NodeValue is not.
        assertEquals(true, compiled.object(Map.of("name", "Alice")));
        assertEquals(false, compiled.object(wrapped));
        assertEquals(true, compiled.untypedRequired(wrapped));
        assertEquals(true, compiled.untypedRequired(missing));
        assertEquals(false, compiled.untypedRequired(Map.of("missing", 1)));

        assertEquals(JsonType.STRING, JsonType.of(new StringValue("abc")));
        assertEquals(true, compiled.string(new StringValue("abc")));
        assertEquals(false, compiled.string(new MapValue(Map.of("name", "Alice"))));

        ListValue listValue = new ListValue();
        assertEquals(true, compiled.array(List.of("abc")));
        assertEquals(false, compiled.array(listValue));
        assertEquals(JsonSchema.fromJson("{\"type\":\"array\",\"minItems\":1}")
                .formulate().isValid(listValue), compiled.array(listValue));
        Holder ordinary = new Holder(List.of("abc"));
        assertEquals(JsonType.OBJECT, JsonType.rawOf(Holder.class));
        assertEquals(true, Nodes.keySetInObject(ordinary).contains("items"));
        assertEquals(1, Nodes.sizeInArray(Nodes.getInObject(ordinary, "items")));
        assertEquals(true, JsonSchema.fromJson("{\"type\":\"object\",\"properties\":{\"items\":{\"type\":\"array\",\"minItems\":1}}}").formulate().isValid(ordinary));
        assertEquals(true, compiled.nested(ordinary));
        assertEquals(false, compiled.nested(new Holder(listValue)));

        // Dynamic object access must not traverse the raw container encoding
        // produced by a logical @NodeValue.
        assertEquals(true, compiled.nestedDynamic(Map.of("items", List.of("abc"))));
        assertEquals(false, compiled.nestedDynamic(Map.of("items", listValue)));
        assertEquals(false, compiled.nestedDynamic(new Holder(listValue)));
        assertEquals(true, compiled.objectDynamic(Map.of("items", Map.of("name", "Alice"))));
        assertEquals(false, compiled.objectDynamic(Map.of("items", wrapped)));
        assertEquals(false, compiled.objectDynamic(new Holder(wrapped)));
    }

    @Test
    void dynamicArrayItemsRetainResolvedKindsAndEncodeOncePerVisit() {
        Validator compiled = CompiledInstances.create(Validator.class);
        StringValue text = new StringValue("abc");
        assertEquals(true, compiled.stringItems(List.of(Optional.of(text))));
        assertEquals(1, text.encodes);
        assertEquals(false, compiled.stringItems(List.of(new StringValue("xbc"))));

        StringValue skipped = new StringValue("skip");
        StringValue active = new StringValue("abc");
        assertEquals(true, compiled.prefix(new Object[]{skipped, active}));
        assertEquals(0, skipped.encodes);
        assertEquals(1, active.encodes);
        assertEquals(false, compiled.prefix(new Object[]{skipped, active, "extra"}));
        assertEquals(0, skipped.encodes);

        StringValue candidate = new StringValue("abc");
        assertEquals(true, compiled.contains(List.of(Optional.of(candidate))));
        assertEquals(1, candidate.encodes);
        assertEquals(false, compiled.contains(List.of(new MapValue(Map.of()), new ListValue())));

        MapValue atomic = new MapValue(Map.of("name", "Alice"));
        assertEquals(true, compiled.structuralItems(List.of(Map.of("name", "Alice"), List.of(1))));
        assertEquals(false, compiled.structuralItems(List.of(atomic)));
        assertEquals(false, compiled.structuralItems(List.of(Optional.of(new ListValue()))));

        assertEquals(true, compiled.literalItems(List.of(Map.of("name", "Alice"), new StringValue("abc"))));
        assertEquals(false, compiled.literalItems(List.of(atomic)));
        assertEquals(true, compiled.literalItems(List.of(Optional.empty())));
        assertEquals(false, compiled.literalItems(List.of(new StringValue(null))));
        assertEquals(true, compiled.nullItems(List.of(Optional.empty())));
        assertEquals(false, compiled.nullItems(List.of(new StringValue(null))));
    }

    @Test
    void dynamicMembersRetainTheirResolvedKindsAcrossNestedChecks() {
        Validator compiled = CompiledInstances.create(Validator.class);
        MapValue atomic = new MapValue(Map.of("name", "Alice"));
        ListValue list = new ListValue();
        Map<String, Object> raw = Map.of("name", "Alice");

        assertEquals(true, compiled.anyOfDynamic(Map.of("items", raw)));
        assertEquals(false, compiled.anyOfDynamic(Map.of("items", atomic)));
        assertEquals(false, compiled.anyOfDynamic(Map.of("items", Optional.of(list))));
        assertEquals(false, compiled.conditionalDynamic(Map.of("items", raw)));
        assertEquals(true, compiled.conditionalDynamic(Map.of("items", atomic)));
        assertEquals(true, compiled.patternDynamic(Map.of("x", raw, "y", List.of(1))));
        assertEquals(false, compiled.patternDynamic(Map.of("x", atomic)));
        assertEquals(false, compiled.patternDynamic(Map.of("y", list)));
        assertEquals(true, compiled.literalDynamic(Map.of("items", raw)));
        assertEquals(false, compiled.literalDynamic(Map.of("items", atomic)));
        assertEquals(true, compiled.nullDynamic(Map.of()));
        assertEquals(true, compiled.nullDynamic(Map.of("items", Optional.empty())));
        assertEquals(false, compiled.nullDynamic(Map.of("items", atomic)));
        assertEquals(true, compiled.nestedKind(Map.of("items", Map.of("child", 1))));
        assertEquals(false, compiled.nestedKind(Map.of("items", Map.of("child", "bad"))));
        assertEquals(false, compiled.nestedKind(Map.of("items", atomic)));
    }
}
