package org.sjf4j.testbench.schema.streaming;

import org.junit.jupiter.api.Test;
import org.sjf4j.CompiledInstances;
import org.sjf4j.NodeConfig;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.backend.jackson2.binding.Jackson2Binder;
import org.sjf4j.annotation.Input;
import org.sjf4j.annotation.schema.CompiledValidator;
import org.sjf4j.annotation.schema.ValidJsonSchema;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class StreamingValidatorInputOverloadsTest {
    private static final String SCHEMA = """
            {
              "type": "object",
              "required": ["bar"],
              "properties": {
                "bar": { "type": "integer" }
              }
            }
            """;

    private static final class TrackingReader extends StringReader {
        private boolean closed;

        TrackingReader(String value) {
            super(value);
        }

        @Override
        public void close() {
            closed = true;
            super.close();
        }
    }

    private static final class TrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        TrackingInputStream(byte[] value) {
            super(value);
        }

        @Override
        public void close() throws java.io.IOException {
            closed = true;
            super.close();
        }
    }

    @CompiledValidator(fallback = false)
    public interface Checks {
        @ValidJsonSchema(SCHEMA)
        boolean isValid(StreamingParser parser, boolean strictFormat);

        boolean isValid(@Input byte[] input, boolean strictFormat);

        boolean isValid(InputStream input, boolean strictFormat);

        boolean isValid(Reader input, boolean strictFormat);

        boolean isValid(@Input String input, boolean strictFormat);

        @ValidJsonSchema(SCHEMA)
        void requireValid(StreamingParser parser, boolean strictFormat);

        void requireValid(@Input byte[] input, boolean strictFormat);

        void requireValid(InputStream input, boolean strictFormat);

        void requireValid(Reader input, boolean strictFormat);

        void requireValid(@Input String input, boolean strictFormat);
    }

    @CompiledValidator(fallback = false)
    public interface IndependentSchemas {
        @ValidJsonSchema("{\"type\":\"integer\"}")
        boolean isValid(StreamingParser parser);

        boolean isValid(@Input String json);

        @ValidJsonSchema("{\"type\":\"boolean\"}")
        boolean isValid(@Input byte[] json);

        boolean isValid(TextReader reader);
    }

    @ValidJsonSchema("{\"type\":\"string\"}")
    public static class SchemaReader extends StringReader {
        SchemaReader(String json) {
            super(json);
        }
    }

    public static final class TextReader extends SchemaReader {
        TextReader(String json) {
            super(json);
        }
    }

    @Test
    void schemaBoundOverloadsRemainIndependentOfTheParserOverload() {
        IndependentSchemas validator = CompiledInstances.create(IndependentSchemas.class);
        assertTrue(validator.isValid("1"));
        assertFalse(validator.isValid("\"text\""));
        assertTrue(validator.isValid("true".getBytes(StandardCharsets.UTF_8)));
        assertFalse(validator.isValid("1".getBytes(StandardCharsets.UTF_8)));
        assertTrue(validator.isValid(new TextReader("\"text\"")));
        assertFalse(validator.isValid(new TextReader("1")));
    }

    @Test
    void parserAndSerializedInputStreamsRemainCallerOwned() throws Exception {
        Checks validator = CompiledInstances.create(Checks.class);
        String json = "{\"bar\":1}";

        TrackingReader parserSource = new TrackingReader(json);
        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS).createParser(parserSource)) {
            int[] closeCalls = {0};
            StreamingParser tracked = (StreamingParser) Proxy.newProxyInstance(
                    StreamingParser.class.getClassLoader(),
                    new Class<?>[]{StreamingParser.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("close") && method.getParameterCount() == 0) {
                            closeCalls[0]++;
                        }
                        try {
                            return method.invoke(parser, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });

            assertTrue(validator.isValid(tracked, false));
            assertEquals(0, closeCalls[0], "the validator must not close a supplied parser");
            assertFalse(parserSource.closed, "the supplied parser must retain caller-owned input");
        }
        assertFalse(parserSource.closed, "closing the parser must not close caller-owned input");

        TrackingReader reader = new TrackingReader(json);
        assertTrue(validator.isValid((Reader) reader, false));
        assertFalse(reader.closed, "the validator must not close a caller-owned Reader");

        TrackingInputStream input = new TrackingInputStream(json.getBytes(StandardCharsets.UTF_8));
        assertTrue(validator.isValid((InputStream) input, false));
        assertFalse(input.closed, "the validator must not close a caller-owned InputStream");
    }

    @Test
    void allInputOverloadsUseTheSameStreamingValidationContract() throws Exception {
        Checks validator = CompiledInstances.create(Checks.class);
        long parserMethods = Arrays.stream(validator.getClass().getDeclaredMethods())
                .filter(method -> method.getName().equals("isValid") || method.getName().equals("requireValid"))
                .filter(method -> method.getParameterCount() > 0
                        && method.getParameterTypes()[0] == StreamingParser.class)
                .count();
        assertEquals(2, parserMethods);
        byte[] valid = "{\"bar\":1}".getBytes(StandardCharsets.UTF_8);
        byte[] invalid = "{\"bar\":1.5}".getBytes(StandardCharsets.UTF_8);

        assertTrue(validator.isValid(valid, false));
        assertTrue(validator.isValid(new ByteArrayInputStream(valid), false));
        assertTrue(validator.isValid(new StringReader(new String(valid, StandardCharsets.UTF_8)), false));
        assertTrue(validator.isValid(new String(valid, StandardCharsets.UTF_8), false));

        assertDoesNotThrow(() -> validator.requireValid(valid, false));
        assertDoesNotThrow(() -> validator.requireValid(new ByteArrayInputStream(valid), false));
        assertDoesNotThrow(() -> validator.requireValid(new StringReader(new String(valid, StandardCharsets.UTF_8)), false));
        assertDoesNotThrow(() -> validator.requireValid(new String(valid, StandardCharsets.UTF_8), false));

        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS).createParser(valid)) {
            assertTrue(validator.isValid(parser, false));
        }
        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS).createParser(valid)) {
            assertDoesNotThrow(() -> validator.requireValid(parser, false));
        }

        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS).createParser(invalid)) {
            assertFalse(validator.isValid(parser, false));
        }
        try (StreamingParser parser = new Jackson2Binder(NodeConfig.EXACT_NUMBERS).createParser(invalid)) {
            assertThrows(RuntimeException.class, () -> validator.requireValid(parser, false));
        }

        assertFalse(validator.isValid(invalid, false));
        assertFalse(validator.isValid(new ByteArrayInputStream(invalid), false));
        assertFalse(validator.isValid(new StringReader(new String(invalid, StandardCharsets.UTF_8)), false));
        assertFalse(validator.isValid(new String(invalid, StandardCharsets.UTF_8), false));

        assertThrows(RuntimeException.class, () -> validator.requireValid(invalid, false));
        assertThrows(RuntimeException.class, () -> validator.requireValid(new ByteArrayInputStream(invalid), false));
        assertThrows(RuntimeException.class, () -> validator.requireValid(new StringReader(new String(invalid, StandardCharsets.UTF_8)), false));
        assertThrows(RuntimeException.class, () -> validator.requireValid(new String(invalid, StandardCharsets.UTF_8), false));
    }
}
