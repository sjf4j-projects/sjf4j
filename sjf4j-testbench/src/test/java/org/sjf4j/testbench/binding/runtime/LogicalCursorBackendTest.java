package org.sjf4j.testbench.binding.runtime;

import org.sjf4j.JsonType;

import org.junit.jupiter.api.Test;
import org.sjf4j.backend.fastjson2.binding.Fastjson2Binder;
import org.sjf4j.backend.gson.binding.GsonBinder;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.backend.jackson3.binding.Jackson3Binder;
import org.sjf4j.backend.jsonp.binding.JsonpBinder;
import org.sjf4j.backend.snake.binding.SnakeBinder;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.simple.SimpleJsonBinder;
import org.sjf4j.exception.BindingException;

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
                parser.start();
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
                parser.end();
            }
        }
    }

    @Test
    void nullableAndEmptyContainers() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("null")) {
                parser.start();
                assertFalse(parser.beginArray());
                parser.end();
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.start();
                assertTrue(parser.beginObject());
                assertNull(parser.nextName());
                parser.end();
            }
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.start();
                assertTrue(parser.beginArray());
                assertFalse(parser.nextElement());
                parser.end();
            }
        }
    }

    @Test
    void wrongContainerTypeIsRejected() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.start();
                assertThrows(BindingException.class, parser::beginObject);
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.start();
                assertThrows(BindingException.class, parser::beginArray);
            }
        }
    }

    @Test
    void valueOperationsRejectEndOfDocument() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("null")) {
                parser.start();
                assertEquals(JsonType.NULL, parser.peek());
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::peek);
            }
            try (StreamingParser parser = binder.createParser("null")) {
                parser.start();
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::readIfNull);
            }
            try (StreamingParser parser = binder.createParser("null")) {
                parser.start();
                assertTrue(parser.readIfNull());
                assertThrows(Exception.class, parser::skip);
            }
        }
    }

    @Test
    void valueOperationsRejectContainerEnd() throws Exception {
        for (Binder<?, ?> binder : backends()) {
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.start();
                assertTrue(parser.beginArray());
                assertThrows(Exception.class, parser::peek);
            }
            try (StreamingParser parser = binder.createParser("[]")) {
                parser.start();
                assertTrue(parser.beginArray());
                assertThrows(Exception.class, parser::readIfNull);
            }
            try (StreamingParser parser = binder.createParser("{}")) {
                parser.start();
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
                    parser.start();
                    assertTrue(parser.beginArray());
                    while (parser.nextElement()) {
                        parser.readIntValue();
                    }
                    parser.end();
                }
            }, binder.getClass().getSimpleName());
        }
    }

}
