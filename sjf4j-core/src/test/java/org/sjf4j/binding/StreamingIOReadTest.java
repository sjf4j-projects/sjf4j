package org.sjf4j.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.NodeConfig;
import org.sjf4j.InternalAccess;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.TypeReference;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.binding.simple.SimpleJsonParser;
import org.sjf4j.binding.simple.SimpleJsonGenerator;
import org.sjf4j.exception.BindingException;
import org.sjf4j.value.ValueRegistry;
import org.sjf4j.meta.TypeRegistry;
import org.sjf4j.meta.TypeInfo;
import org.sjf4j.value.ValueCodec;

import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StreamingIOReadTest {
    public static class ContainerHolder {
        public JsonObject object;
        public JsonArray array;
    }

    @Test
    void readsWireValueFromSimpleParser() throws Exception {
        try (SimpleJsonParser parser = new SimpleJsonParser("{\"value\":[1,2]}")) {
            assertEquals("{\"value\":[1,2]}", parser.readWireValue().toString());
            parser.endDocument();
        }
    }

    @Test
    void adoptsRawStorageForPlainJsonNodesAndPreservesNestedRawNodes() throws Exception {
        try (SimpleJsonParser parser = new SimpleJsonParser("{\"items\":[1,{\"ok\":true}]}")) {
            JsonObject object = (JsonObject) StreamingIO.readNode(parser, JsonObject.class, NodeConfig.DEFAULT);
            assertInstanceOf(LinkedHashMap.class, InternalAccess.dynamicMembers(object));
            assertInstanceOf(ArrayList.class, object.getNode("items"));
            object.put("added", 2);
            assertEquals(2, InternalAccess.dynamicMembers(object).get("added"));
        }

        try (SimpleJsonParser parser = new SimpleJsonParser("[1,{\"items\":[2]}]")) {
            JsonArray array = (JsonArray) StreamingIO.readNode(parser, JsonArray.class, NodeConfig.DEFAULT);
            assertInstanceOf(ArrayList.class, InternalAccess.dynamicElements(array));
            assertInstanceOf(LinkedHashMap.class, array.getNode(1));
            array.add(3);
            assertEquals(3, InternalAccess.dynamicElements(array).size());
        }
    }

    @Test
    void readsJsonContainersInPojoPropertiesWithoutExtraWrapping() throws Exception {
        try (SimpleJsonParser parser = new SimpleJsonParser("{\"object\":{\"key\":1},\"array\":[1,2]}")) {
            ContainerHolder holder = (ContainerHolder) StreamingIO.readNode(parser, ContainerHolder.class, NodeConfig.DEFAULT);
            assertEquals(1, holder.object.getInt("key"));
            assertEquals(2, holder.array.size());
            assertInstanceOf(LinkedHashMap.class, InternalAccess.dynamicMembers(holder.object));
            assertInstanceOf(ArrayList.class, InternalAccess.dynamicElements(holder.array));
        }
    }

    @Test
    void handlesNullAndWrongShapeForPlainJsonContainers() throws Exception {
        try (SimpleJsonParser parser = new SimpleJsonParser("null")) {
            assertNull(StreamingIO.readJsonObject(parser, NodeConfig.DEFAULT));
        }
        try (SimpleJsonParser parser = new SimpleJsonParser("null")) {
            assertNull(StreamingIO.readJsonArray(parser, NodeConfig.DEFAULT));
        }
        try (SimpleJsonParser parser = new SimpleJsonParser("[]")) {
            assertThrows(BindingException.class, () -> StreamingIO.readJsonObject(parser, NodeConfig.DEFAULT));
        }
        try (SimpleJsonParser parser = new SimpleJsonParser("{}")) {
            assertThrows(BindingException.class, () -> StreamingIO.readJsonArray(parser, NodeConfig.DEFAULT));
        }
    }

    @Test
    void readsUntypedNestedObjectAndArray() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"items\":[1,true]}"));
            try {
                Map<?, ?> value = (Map<?, ?>) StreamingIO.readNode(parser, Object.class, NodeConfig.DEFAULT);
                assertEquals(List.of(1, true), value.get("items"));
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsNestedGenericMapAndListUsingInterfaceFastPaths() throws Exception {
        TypeReference<Map<String, List<Integer>>> target =
                new TypeReference<Map<String, List<Integer>>>() {};
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"first\":[1,2],\"second\":[]}"));
            try {
                Map<?, ?> value = assertInstanceOf(Map.class,
                        StreamingIO.readNode(parser, target.getType(), NodeConfig.DEFAULT));
                assertEquals(List.of(1, 2), assertInstanceOf(List.class, value.get("first")));
                assertEquals(List.of(), assertInstanceOf(List.class, value.get("second")));
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsPrimitiveArrayIntoExactLength() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("[3,4]"));
            try {
                int[] value = (int[]) StreamingIO.readNode(parser, int[].class, NodeConfig.DEFAULT);
                assertEquals(2, value.length);
                assertEquals(4, value[1]);
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsEnumOrdinalsAndCharset() throws Exception {
        {
            SimpleJsonParser number = new SimpleJsonParser(new StringReader("1"));
            SimpleJsonParser charset = new SimpleJsonParser(new StringReader("\"UTF-8\""));
            try {
                assertEquals(SampleEnum.SECOND, StreamingIO.readNode(number, SampleEnum.class, NodeConfig.DEFAULT));
                assertEquals(Charset.forName("UTF-8"), StreamingIO.readNode(charset, Charset.class, NodeConfig.DEFAULT));
            } finally {
                charset.close();
                number.close();
            }
        }
    }

    @Test
    void readsCharsetAfterWritingRuntimeCharsetSubtype() throws Exception {
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, new StringWriter());
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("\"UTF-8\""));
            try {
                StreamingIO.writeNode(generator, StandardCharsets.UTF_8, NodeConfig.DEFAULT);
                assertEquals(StandardCharsets.UTF_8, StreamingIO.readNode(parser, Charset.class, NodeConfig.DEFAULT));
            } finally {
                parser.close();
                generator.close();
            }
        }
    }

    @Test
    void rejectsInvalidEnumOrdinalsAndAbstractObjectTargets() throws Exception {
        {
            SimpleJsonParser negative = new SimpleJsonParser(new StringReader("-1"));
            SimpleJsonParser outOfRange = new SimpleJsonParser(new StringReader("2"));
            SimpleJsonParser quoted = new SimpleJsonParser(new StringReader("\"1\""));
            SimpleJsonParser abstractRoot = new SimpleJsonParser(new StringReader("{}"));
            SimpleJsonParser abstractField = new SimpleJsonParser(new StringReader("{\"value\":{}}"));
            try {
                assertThrows(BindingException.class, () -> StreamingIO.readNode(negative, SampleEnum.class, NodeConfig.DEFAULT));
                assertThrows(BindingException.class, () -> StreamingIO.readNode(outOfRange, SampleEnum.class, NodeConfig.DEFAULT));
                assertThrows(BindingException.class, () -> StreamingIO.readNode(quoted, SampleEnum.class, NodeConfig.DEFAULT));
                assertThrows(BindingException.class, () -> StreamingIO.readNode(abstractRoot, AbstractValue.class, NodeConfig.DEFAULT));
                assertThrows(BindingException.class, () -> StreamingIO.readNode(abstractField, AbstractHolder.class, NodeConfig.DEFAULT));
            } finally {
                abstractField.close();
                abstractRoot.close();
                quoted.close();
                outOfRange.close();
                negative.close();
            }
        }
    }

    @Test
    void parentCodecDoesNotClassifyConcreteReadTarget() throws Exception {
        ValueRegistry.register(new ValueCodec.SimpleValueCodec<>(CodecParent.class, String.class,
                value -> value.value, CodecParent::new),  null, false);
        assertNotNull(TypeRegistry.registerTypeInfo(CodecChild.class).valueSet);

        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("\"parent\""));
            try {
                assertThrows(BindingException.class, () -> StreamingIO.readNode(parser, CodecChild.class, NodeConfig.DEFAULT));
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void distinguishesUnresolvedAbsentAndResolvedReadMetadata() throws Exception {
        // null: unresolved, resolves the POJO only after the built-in paths.
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"name\":\"Ada\"}"));
            try {
                NameHolder value = (NameHolder) StreamingIO.readNode(
                        parser, NameHolder.class, NameHolder.class, null, NodeConfig.DEFAULT);
                assertEquals("Ada", value.name);
            } finally {
                parser.close();
            }
        }

        // NONE: already resolved; standard Java types need no registry lookup.
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":1}"));
            try {
                Map<?, ?> result = (Map<?, ?>) StreamingIO.readNode(
                        parser, Map.class, Map.class, TypeInfo.NONE, NodeConfig.DEFAULT);
                assertEquals(1, result.get("a"));
            } finally {
                parser.close();
            }
        }

        // Concrete metadata: dispatches directly to POJO reading.
        TypeInfo info = TypeRegistry.registerTypeInfo(NameHolder.class);
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"name\":\"Bob\"}"));
            try {
                NameHolder value = (NameHolder) StreamingIO.readNode(
                        parser, NameHolder.class, NameHolder.class, info, NodeConfig.DEFAULT);
                assertEquals("Bob", value.name);
            } finally {
                parser.close();
            }
        }

        // NONE for a non-standard type must not silently resolve metadata.
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"name\":\"Eve\"}"));
            try {
                assertThrows(BindingException.class, () -> StreamingIO.readNode(
                        parser, NameHolder.class, NameHolder.class, TypeInfo.NONE, NodeConfig.DEFAULT));
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsWireValueAsRootAndPojoProperty() throws Exception {
        SimpleJsonBinder binder = new SimpleJsonBinder();

        String wire = "{ \"large\":12345678901234567890, \"items\":[true,null] }";
        WireValue root = (WireValue) binder.readNode(wire, WireValue.class);
        assertEquals(wire, root.toString());

        WireHolder holder = (WireHolder) binder.readNode(
                "{\"name\":\"document\",\"extension\":{ \"x\":[1,2] }}", WireHolder.class);
        assertEquals("{ \"x\":[1,2] }", holder.extension.toString());

        for (String json : new String[]{"42", "\"text\"", "[1,true,null]"}) {
            WireValue value = (WireValue) binder.readNode(json, WireValue.class);
            assertEquals(json, value.toString());
        }

        WireValue jsonNull = (WireValue) binder.readNode("null", WireValue.class);
        assertEquals("null", jsonNull.toString());

        WireHolder nullProperty = (WireHolder) binder.readNode(
                "{\"extension\":null}", WireHolder.class);
        assertEquals("null", nullProperty.extension.toString());
    }

    @Test
    void roundTripsPojoWithWireValueProperty() {
        SimpleJsonBinder binder = new SimpleJsonBinder();
        String input = "{\"name\":\"document\",\"extension\":{ \"x\":[1,2] }}";

        WireHolder first = (WireHolder) binder.readNode(input, WireHolder.class);
        String output = binder.writeNodeAsString(first);
        assertEquals("{\"name\":\"document\",\"extension\":{ \"x\":[1,2] }}", output);

        WireHolder second = (WireHolder) binder.readNode(output, WireHolder.class);
        assertEquals(first.name, second.name);
        assertEquals(first.extension.toString(), second.extension.toString());
    }

    static class WireHolder {
        public String name;
        public WireValue extension;
    }

    static class NameHolder {
        public String name;
    }

    enum SampleEnum { FIRST, SECOND }

    abstract static class AbstractValue { }

    static class AbstractHolder {
        public AbstractValue value;
    }

    static class CodecParent {
        final String value;

        CodecParent(String value) {
            this.value = value;
        }
    }

    static class CodecChild extends CodecParent {
        CodecChild() {
            super("child");
        }
    }

}
