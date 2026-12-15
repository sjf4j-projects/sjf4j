package org.sjf4j.testbench.binding.runtime;

import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;

import org.junit.jupiter.api.Test;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.fastjson2.binding.Fastjson2NameMatcher;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson2.binding.Jackson2NameMatcher;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3NameMatcher;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.exception.BindingException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LogicalCursorBackendTest {

    private static Binder<?, ?>[] backends() {
        return new Binder<?, ?>[]{
                new Jackson2Binder(), new Jackson3Binder(), new Fastjson2Binder(),
                new GsonBinder(), new JsonpBinder(), new SimpleJsonBinder(), new SnakeBinder()
        };
    }

    @Test
    void nestedTraversalAndLookahead() throws Exception {
        String input = "{\"items\":[null,{\"a\":1,\"skip\":[2,3]},[],4],\"last\":true}";
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser(input)) {
                parser.beginDocument();
                assertEquals(JsonType.OBJECT, parser.peek());
                assertFalse(parser.readIfNull());
                assertTrue(parser.beginObject());
                assertEquals("items", parser.nextName());
                assertTrue(parser.beginArray());
                assertTrue(parser.nextElement());
                assertFalse(parser.beginObject());
                assertTrue(parser.nextElement());
                assertFalse(parser.readIfNull());
                assertTrue(parser.beginObject());
                assertEquals("a", parser.nextName());
                assertEquals(1, parser.readIntValue());
                assertEquals("skip", parser.nextName());
                parser.skip();
                assertNull(parser.nextName());
                assertTrue(parser.nextElement());
                assertTrue(parser.beginArray());
                assertFalse(parser.nextElement());
                assertTrue(parser.nextElement());
                assertEquals(JsonType.NUMBER, parser.peek());
                assertEquals(4, parser.readIntValue());
                assertFalse(parser.nextElement());
                assertEquals("last", parser.nextName());
                assertTrue(parser.readBooleanValue());
                assertNull(parser.nextName());
                parser.endDocument();
            }
        }
    }

    @Test
    void nullableAndEmptyContainers() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("null")) {
                parser.beginDocument();
                assertFalse(parser.beginArray());
                parser.endDocument();
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.beginDocument();
                assertTrue(parser.beginObject());
                assertNull(parser.nextName());
                parser.endDocument();
            }
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.beginDocument();
                assertTrue(parser.beginArray());
                assertFalse(parser.nextElement());
                parser.endDocument();
            }
        }
    }

    @Test
    void wrongContainerTypeIsRejected() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.beginDocument();
                assertThrows(BindingException.class, parser::beginObject);
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.beginDocument();
                assertThrows(BindingException.class, parser::beginArray);
            }
        }
    }

    @Test
    void valueOperationsRejectEndOfDocument() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("null")) {
                parser.beginDocument();
                assertEquals(JsonType.NULL, parser.peek());
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::peek);
            }
            try (StreamingParser parser = binder.createParser("null")) {
                parser.beginDocument();
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::readIfNull);
            }
            try (StreamingParser parser = binder.createParser("null")) {
                parser.beginDocument();
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::skip);
            }
        }
    }

    @Test
    void valueOperationsRejectContainerEnd() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.beginDocument();
                assertTrue(parser.beginArray());
                assertThrows(Exception.class, parser::peek);
            }
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.beginDocument();
                assertTrue(parser.beginArray());
                assertThrows(Exception.class, parser::readIfNull);
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.beginDocument();
                assertTrue(parser.beginObject());
                assertThrows(Exception.class, parser::peek);
            }
        }
    }

    @Test
    void truncatedArrayDoesNotReportNormalEnd() {
        for (Binder<?, ?> binder : backends()) {
            assertThrows(Exception.class, () -> {
                try (StreamingParser parser = binder.createParser("[1")) {
                    parser.beginDocument();
                    assertTrue(parser.beginArray());
                    while (parser.nextElement()) {
                        parser.readIntValue();
                    }
                    parser.endDocument();
                }
            }, binder.getClass().getSimpleName());
        }
    }


    private static NameMatcher matcher(Binder<?, ?> binder) {
        String[] names = {"items", "last"};
        String[][] aliases = {{"entries"}, {}};
        if (binder instanceof Jackson2Binder) return new Jackson2NameMatcher(names, aliases);
        if (binder instanceof Jackson3Binder) return new Jackson3NameMatcher(names, aliases);
        if (binder instanceof Fastjson2Binder) return new Fastjson2NameMatcher(names, aliases);
        return new NameMatcher(names, aliases);
    }

    @Test
    void mixedNameMatchingAndRawReadsAcrossInputKinds() throws Exception {
        String input = "{\"entries\":[{\"n\":1},null],\"ignored\":{\"nested\":[true]},"
                + "\"plain\":[],\"last\":7}";
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        for (Binder<?, ?> binder : backends()) {
            NameMatcher names = matcher(binder);
            try (StreamingParser parser = binder.createParser(input)) {
                checkMixedCursor(parser, names);
            }
            try (StreamingParser parser = binder.createParser(bytes)) {
                checkMixedCursor(parser, names);
            }
            try (StreamingParser parser = binder.createParser(new StringReader(input))) {
                checkMixedCursor(parser, names);
            }
            try (StreamingParser parser = binder.createParser(new ByteArrayInputStream(bytes))) {
                checkMixedCursor(parser, names);
            }
        }
    }

    private static void checkMixedCursor(StreamingParser parser, NameMatcher names) throws Exception {
        parser.beginDocument();
        assertTrue(parser.beginObject());
        assertEquals(0, parser.nextNameMatch(names, 1));
        assertEquals(JsonType.ARRAY, parser.peek());
        assertEquals(JsonType.ARRAY, parser.peek());
        assertFalse(parser.readIfNull());
        assertTrue(parser.beginArray());
        assertTrue(parser.nextElement());
        assertEquals(JsonType.OBJECT, parser.peek());
        Map<String, Object> raw = parser.readRawObject(NodeConfig.DEFAULT);
        assertInstanceOf(LinkedHashMap.class, raw);
        assertEquals(1, raw.get("n"));
        assertTrue(parser.nextElement());
        assertTrue(parser.readIfNull());
        assertFalse(parser.nextElement());
        assertEquals(NameMatcher.UNKNOWN, parser.nextNameMatch(names, 1));
        assertEquals("ignored", parser.currentName());
        assertEquals(JsonType.OBJECT, parser.peek());
        parser.skip();
        assertEquals("plain", parser.nextName());
        List<Object> empty = parser.readRawArray(NodeConfig.DEFAULT);
        assertInstanceOf(ArrayList.class, empty);
        assertTrue(empty.isEmpty());
        assertEquals(1, parser.nextNameMatch(names, 1));
        assertEquals(7, parser.readIntValue());
        assertEquals(NameMatcher.OBJECT_END, parser.nextNameMatch(names, 0));
        parser.endDocument();
    }

    @Test
    void mixedGeneratorOperationsAcrossOutputKinds() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            StringWriter chars = new StringWriter();
            try (StreamingGenerator generator = binder.createGenerator(chars)) {
                writeMixedDocument(generator);
            }
            try (StreamingParser parser = binder.createParser(chars.toString())) {
                checkMixedDocument(parser);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (StreamingGenerator generator = binder.createGenerator(bytes)) {
                writeMixedDocument(generator);
            }
            try (StreamingParser parser = binder.createParser(bytes.toByteArray())) {
                checkMixedDocument(parser);
            }
        }
    }

    private static void writeMixedDocument(StreamingGenerator generator) throws Exception {
        generator.beginDocument();
        generator.beginObject();
        generator.writeName("items");
        generator.beginArray();
        generator.writeRaw(Map.of("n", 1), NodeConfig.DEFAULT);
        generator.writeArraySeparator();
        generator.writeNull();
        generator.endArray();
        generator.writeName(generator.createCompiledName("last"), true);
        generator.writeIntValue(7);
        generator.endObject();
        generator.endDocument();
    }

    private static void checkMixedDocument(StreamingParser parser) throws Exception {
        parser.beginDocument();
        assertTrue(parser.beginObject());
        assertEquals("items", parser.nextName());
        assertTrue(parser.beginArray());
        assertTrue(parser.nextElement());
        assertEquals(Map.of("n", 1), parser.readRawObject(NodeConfig.DEFAULT));
        assertTrue(parser.nextElement());
        assertTrue(parser.readIfNull());
        assertFalse(parser.nextElement());
        assertEquals("last", parser.nextName());
        assertEquals(7, parser.readIntValue());
        assertNull(parser.nextName());
        parser.endDocument();
    }
}
