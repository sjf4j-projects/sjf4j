package org.sjf4j.testbench.binding.runtime;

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
                assertEquals(StreamingParser.Token.OBJECT_START, parser.peekToken());
                assertFalse(parser.nextIfNull());
                assertTrue(parser.beginObject());
                assertEquals("items", parser.nextName());
                assertTrue(parser.beginArray());
                assertTrue(parser.nextElement());
                assertFalse(parser.beginObject());
                assertTrue(parser.nextElement());
                assertFalse(parser.nextIfNull());
                assertTrue(parser.beginObject());
                assertEquals("a", parser.nextName());
                assertEquals(1, parser.readIntValue());
                assertEquals("skip", parser.nextName());
                parser.skipNode();
                assertNull(parser.nextName());
                assertTrue(parser.nextElement());
                assertTrue(parser.beginArray());
                assertFalse(parser.nextElement());
                assertTrue(parser.nextElement());
                assertEquals(StreamingParser.Token.NUMBER, parser.peekToken());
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
}
