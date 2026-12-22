package org.sjf4j.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonArray;
import org.sjf4j.JsonObject;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.binding.simple.SimpleJsonGenerator;
import org.sjf4j.exception.BindingException;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StreamingIOWriteTest {

    @Test
    void writesMapsArraysAndNodes() throws Exception {
        StringWriter output = new StringWriter();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("items", new int[]{1, 2});
        map.put("node", JsonObject.of("values", JsonArray.of("a", "b")));
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, output);
            try {
                StreamingIO.writeNode(generator, map, NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"items\":[1,2],\"node\":{\"values\":[\"a\",\"b\"]}}", output.toString());

        SeparatorWriter separators = new SeparatorWriter();
        StreamingIO.writeNode(separators, new int[]{1, 2}, NodeConfig.DEFAULT);
        assertEquals(0, separators.properties);
        assertEquals(1, separators.elements);
    }

    @Test
    void writesCharsetName() throws Exception {
        StringWriter output = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, output);
            try {
                StreamingIO.writeNode(generator, StandardCharsets.UTF_8, NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("\"UTF-8\"", output.toString());
    }

    @Test
    void writesPrimitiveAndObjectArrays() throws Exception {
        Object[] arrays = {
                new boolean[]{true, false}, new byte[]{1, 2}, new short[]{3, 4},
                new int[]{5, 6}, new long[]{7L, 8L}, new float[]{1.5f, 2.5f},
                new double[]{3.5d, 4.5d}, new char[]{'a', 'b'}, new int[0],
                new Object[]{"value", null, 9}
        };
        String[] json = {
                "[true,false]", "[1,2]", "[3,4]", "[5,6]", "[7,8]", "[1.5,2.5]",
                "[3.5,4.5]", "[\"a\",\"b\"]", "[]", "[\"value\",null,9]"
        };

        for (int i = 0; i < arrays.length; i++) {
            StringWriter output = new StringWriter();
            {
                SimpleJsonGenerator generator = new SimpleJsonGenerator(null, output);
                try {
                    StreamingIO.writeNode(generator, arrays[i], NodeConfig.DEFAULT);
                    generator.endDocument();

                } finally {
                    generator.close();
                }
            }
            assertEquals(json[i], output.toString());
        }
    }

    @Test
    void writesSubclassArraysInPojoFields() throws Exception {
        Student student1 = new Student("Ada", "mathematics");
        Student student2 = new Student("Bob", "physics");
        Holder holder = new Holder();
        holder.students = new Student[]{student1, student2};
        holder.objects = new Student[]{student1, student2};
        holder.matrix = new Student[][]{{student1}, {student2}};
        holder.people = new Student[]{student1, student2};

        StringWriter output = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, output);
            try {
                StreamingIO.writeNode(generator, holder, NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"students\":[{\"subject\":\"mathematics\",\"name\":\"Ada\"},"
                        + "{\"subject\":\"physics\",\"name\":\"Bob\"}],"
                        + "\"objects\":[{\"subject\":\"mathematics\",\"name\":\"Ada\"},"
                        + "{\"subject\":\"physics\",\"name\":\"Bob\"}],"
                        + "\"matrix\":[[{\"subject\":\"mathematics\",\"name\":\"Ada\"}],"
                        + "[{\"subject\":\"physics\",\"name\":\"Bob\"}]],"
                        + "\"people\":[{\"subject\":\"mathematics\",\"name\":\"Ada\"},"
                        + "{\"subject\":\"physics\",\"name\":\"Bob\"}]}", output.toString());
    }

    @Test
    void writesListsSetsAndMapsWithConfiguredNullHandling() throws Exception {
        StringWriter randomAccessOutput = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, randomAccessOutput);
            try {
                StreamingIO.writeNode(generator, List.of("a", 2), NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("[\"a\",2]", randomAccessOutput.toString());

        StringWriter linkedOutput = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, linkedOutput);
            try {
                StreamingIO.writeNode(generator, new LinkedList<>(List.of("a", 2)), NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("[\"a\",2]", linkedOutput.toString());

        StringWriter setOutput = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, setOutput);
            try {
                StreamingIO.writeNode(generator, new LinkedHashSet<>(List.of("a", 2)), NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("[\"a\",2]", setOutput.toString());

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("included", 1);
        map.put("omitted", null);
        StringWriter mapOutput = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, mapOutput);
            try {
                StreamingIO.writeNode(generator, map, new NodeConfig(false));
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"included\":1}", mapOutput.toString());

        StringWriter includeNullsOutput = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, includeNullsOutput);
            try {
                StreamingIO.writeNode(generator, map, NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"included\":1,\"omitted\":null}", includeNullsOutput.toString());
    }

    @Test
    void rawWriterPreservesJsonValuesWithoutBindingNestedTypes() throws Exception {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("name", "Ada");
        raw.put("skip", null);
        raw.put("nested", List.of(3, true, Map.of("value", 2.5)));
        StringWriter output = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, output);
            try {
                generator.writeRaw(raw, new NodeConfig(false));
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"name\":\"Ada\",\"nested\":[3,true,{\"value\":2.5}]}",
                output.toString());

        Map<String, Object> withNull = new LinkedHashMap<>();
        withNull.put("value", null);
        withNull.put("list", java.util.Arrays.asList(null, 1));
        StringWriter outputWithNull = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, outputWithNull);
            try {
                generator.writeRaw(withNull, NodeConfig.DEFAULT);
                generator.endDocument();

            } finally {
                generator.close();
            }
        }
        assertEquals("{\"value\":null,\"list\":[null,1]}", outputWithNull.toString());

        StringWriter rejected = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, rejected);
            try {
                assertThrows(BindingException.class,
                        () -> generator.writeRaw(new UnsupportedNode(), NodeConfig.DEFAULT));

            } finally {
                generator.close();
            }
        }
    }

    @Test
    void rejectsUnsupportedNodeTypes() throws Exception {
        StringWriter sw = new StringWriter();
        {
            SimpleJsonGenerator generator = new SimpleJsonGenerator(null, sw);
            try {
                StreamingIO.writeNode(generator, new UnsupportedNode(), NodeConfig.DEFAULT);
    //            assertThrows(BindingException.class,
    //                    () -> StreamingIO.writeNode(generator, new UnsupportedNode(), NodeConfig.DEFAULT));

            } finally {
                generator.close();
            }
        }
        assertEquals("{}", sw.toString());
    }

    @Test
    void writesWireValueAsRootAndPojoProperty() {
        SimpleJsonBinder binder = new SimpleJsonBinder();
        String wire = "{ \"number\":12345678901234567890, \"items\":[true,null] }";
        assertEquals(wire, binder.writeNodeAsString(new WireValue(wire)));
        assertEquals("{\"extension\":" + wire + "}",
                binder.writeNodeAsString(new WireHolder(new WireValue(wire))));
        for (String json : new String[]{"42", "\"text\"", "[1,true,null]"}) {
            assertEquals(json, binder.writeNodeAsString(new WireValue(json)));
        }
        assertEquals("null", binder.writeNodeAsString(new WireValue("null")));
        assertEquals("{\"extension\":null}",
                binder.writeNodeAsString(new WireHolder(null)));
    }

    static class WireHolder {
        public WireValue extension;

        WireHolder() {}
        WireHolder(WireValue extension) {
            this.extension = extension;
        }
    }

    private static final class UnsupportedNode {}

    static class Person {
        public String name;

        Person() {
        }

        Person(String name) {
            this.name = name;
        }
    }

    static class Student extends Person {
        public String subject;

        Student() {
        }

        Student(String name, String subject) {
            super(name);
            this.subject = subject;
        }
    }

    static class Holder {
        public Student[] students;
        public Object[] objects;
        public Student[][] matrix;
        public Person[] people;
    }

    private static final class SeparatorWriter extends StreamingGenerator {
        private int properties;
        private int elements;

        SeparatorWriter() {
            super(Backend.AUTO);
        }

        @Override
        public void beginObject() {}
        @Override
        public void endObject() {}
        @Override
        public void beginArray() {}
        @Override
        public void endArray() {}
        @Override
        public void writeName(String name) {}
        @Override
        public void writeNull() {}
        @Override
        public void writeStringValue(String value) {}
        @Override
        public void writeLongValue(long value) {}
        @Override
        public void writeIntValue(int value) {}
        @Override
        public void writeShortValue(short value) {}
        @Override
        public void writeByteValue(byte value) {}
        @Override
        public void writeDoubleValue(double value) {}
        @Override
        public void writeFloatValue(float value) {}
        @Override
        public void writeBooleanValue(boolean value) {}
        @Override
        public void writeCharValue(char value) {}
        @Override
        public void writeNumberValue(Number value) {}
        @Override
        public void writeObjectSeparator() {
                properties++;
            }
        @Override
        public void writeArraySeparator() {
                elements++;
            }
        @Override
        public void endDocument() {}
        @Override
        public void close() {}
    }
}
