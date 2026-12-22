package org.sjf4j.binding.simple;

import org.sjf4j.JsonType;

import org.junit.jupiter.api.Test;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.BindingException;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SimpleJsonParserTest {

    @Test
    void readsWireValuesWithoutMaterializingRawNodes() throws Exception {
        String wire = "{ \n  \"large\":9223372036854775808123, \"decimal\":1234567890.1234567890123456789,"
                + " \"exponent\":1.23456789e+100, \"negativeZero\":-0,"
                + " \"text\":\"雪\\uD83D\\uDE00\" , \"nested\":[true,null] }";
        String json = "{ \"before\":0, \"extension\":   " + wire + "  , \"after\":1 }";

        for (boolean readerInput : new boolean[]{false, true}) {
            SimpleJsonParser parser = readerInput
                    ? new SimpleJsonParser(new StringReader(json))
                    : new SimpleJsonParser(json);
            try {
                assertTrue(parser.beginObject());
                assertEquals("before", parser.nextName());
                assertEquals(0, parser.readIntValue());
                assertEquals("extension", parser.nextName());
                WireValue value = parser.readWireValue();
                assertEquals(wire, value.toString());
                assertEquals("after", parser.nextName());
                assertEquals(1, parser.readIntValue());
                assertNull(parser.nextName());
                parser.endDocument();
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsWireValuesAcrossInputBufferRefills() throws Exception {
        StringBuilder repeated = new StringBuilder(20_000);
        for (int i = 0; i < 20_000; i++) repeated.append('x');
        String largeText = repeated.toString();
        String wire = "[\"prefix\",\"" + largeText
                + "\",{ \"nested\":[-0,1.23000000000000000001e-120,true,null]}]";
        String json = "{\"wire\": " + wire + ",\"tail\":false}";

        for (boolean readerInput : new boolean[]{false, true}) {
            SimpleJsonParser parser = readerInput
                    ? new SimpleJsonParser(new StringReader(json))
                    : new SimpleJsonParser(json);
            try {
                assertTrue(parser.beginObject());
                assertEquals("wire", parser.nextName());
                assertEquals(wire, parser.readWireValue().toString());
                assertEquals("tail", parser.nextName());
                assertFalse(parser.readBooleanValue());
                assertNull(parser.nextName());
                parser.endDocument();
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsWireValuesFromArrayElementsAndContinuesTraversal() throws Exception {
        String wire = "{ \"items\" : [1, 2, {\"ok\":true}] }";
        try (SimpleJsonParser parser = new SimpleJsonParser("[0, " + wire + ", 2]")) {
            assertTrue(parser.beginArray());
            assertEquals(0, parser.readIntValue());
            assertTrue(parser.nextElement());
            assertEquals(wire, parser.readWireValue().toString());
            assertTrue(parser.nextElement());
            assertEquals(2, parser.readIntValue());
            assertFalse(parser.nextElement());
            parser.endDocument();
        }
    }

    @Test
    void readsAndWritesWireValuesWithoutChangingTheirRepresentation() throws Exception {
        String wire = "{ \"number\":123456789012345678901, \"decimal\":1.2300e+4,"
                + " \"text\":\"雪\\uD83D\\uDE00\", \"array\":[-0,true,null] }";
        String input = "{\"payload\": " + wire + "}";

        WireValue value;
        try (SimpleJsonParser parser = new SimpleJsonParser(input)) {
            assertTrue(parser.beginObject());
            assertEquals("payload", parser.nextName());
            value = parser.readWireValue();
            assertEquals(wire, value.toString());
            assertNull(parser.nextName());
            parser.endDocument();
        }

        StringWriter rootOutput = new StringWriter();
        try (SimpleJsonGenerator generator = new SimpleJsonGenerator(null, rootOutput)) {
            generator.writeWireValue(value);
            generator.endDocument();
        }
        assertEquals(wire, rootOutput.toString());

        StringWriter nestedOutput = new StringWriter();
        try (SimpleJsonGenerator generator = new SimpleJsonGenerator(null, nestedOutput)) {
            generator.beginObject();
            generator.writeName("payload");
            generator.writeWireValue(value);
            generator.endObject();
            generator.endDocument();
        }
        assertEquals("{\"payload\":" + wire + "}", nestedOutput.toString());
    }

    @Test
    void readsRootScalarWireValuesExactly() throws Exception {
        for (String json : new String[]{"null", "-0", "1.2300e+12", "\"escaped\\ntext\"",
                "\"\\u96ea\\uD83D\\uDE00\""}) {
            try (SimpleJsonParser parser = new SimpleJsonParser(json)) {
                assertEquals(json, parser.readWireValue().toString());
                parser.endDocument();
            }
        }
    }

    @Test
    void readsUnescapedAndEscapedStringsAcrossInputBuffers() throws Exception {
        StringBuilder repeated = new StringBuilder();
        for (int i = 0; i < 8200; i++) repeated.append('x');
        String large = repeated.toString();
        String json = "[\"plain\",\"\",\"line\\nend\",\"" + large + "\",\"" + large + "\\tend\"]";
        for (boolean direct : new boolean[]{false, true}) {
            SimpleJsonParser parser = direct
                    ? new SimpleJsonParser(json)
                    : new SimpleJsonParser(new StringReader(json));
            try {
                assertTrue(parser.beginArray());
                assertEquals("plain", parser.readString());
                assertEquals("", parser.readString());
                assertEquals("line\nend", parser.readString());
                assertEquals(large, parser.readString());
                assertEquals(large + "\tend", parser.readString());
                assertFalse(parser.nextElement());
                parser.endDocument();
            } finally {
                parser.close();
            }
        }

        assertThrows(BindingException.class,
                () -> new SimpleJsonParser(new StringReader("\"bad\ntext\"")).readString());
        assertThrows(BindingException.class,
                () -> new SimpleJsonParser(new StringReader("\"unterminated")).readString());
    }

    @Test
    void genericNumbersReuseDecodedIntegersAndPreserveOtherNumberKinds() throws Exception {
        SimpleJsonParser parser = new SimpleJsonParser(new StringReader(
                "[0,-0,2147483647,2147483648,-2147483648,-2147483649,"
                + "9223372036854775807,-9223372036854775808,"
                + "9223372036854775808,1.25e2,1.20e-3]"));
        try {
            assertTrue(parser.beginArray());
            assertEquals(Integer.valueOf(0), parser.readNumber());
            assertEquals(Integer.valueOf(0), parser.readNumber());
            assertEquals(Integer.valueOf(Integer.MAX_VALUE), parser.readNumber());
            assertEquals(Long.valueOf(2147483648L), parser.readNumber());
            assertEquals(Integer.valueOf(Integer.MIN_VALUE), parser.readNumber());
            assertEquals(Long.valueOf(-2147483649L), parser.readNumber());
            assertEquals(Long.valueOf(Long.MAX_VALUE), parser.readNumber());
            assertEquals(Long.valueOf(Long.MIN_VALUE), parser.readNumber());
            assertEquals(new BigInteger("9223372036854775808"), parser.readNumber());
            assertEquals(Double.valueOf(125d), parser.readNumber());
            assertEquals(Double.valueOf(0.0012d), parser.readNumber());
            assertFalse(parser.nextElement());
            parser.endDocument();
        } finally {
            parser.close();
        }
    }

    @Test
    void genericNumberLengthLimitFailsDuringScanButExplicitBigNumbersRemainSupported() throws Exception {
        StringBuilder number = new StringBuilder("1");
        while (number.length() < 100) number.append('2');
        String atLimit = number.toString();
        try (SimpleJsonParser parser = new SimpleJsonParser(atLimit)) {
            assertEquals(new BigInteger(atLimit), parser.readNumber());
            parser.endDocument();
        }

        number.append('3');
        String aboveLimit = number.toString();
        try (SimpleJsonParser parser = new SimpleJsonParser(aboveLimit)) {
            BindingException error = assertThrows(BindingException.class, parser::readNumber);
            assertTrue(error.getMessage().contains("100 characters"));
        }

        for (int i = 0; i < 10_000; i++) number.append('4');
        String longNumber = number.toString();
        int[] consumed = {0};
        Reader oneCharReader = new Reader() {
            @Override
            public int read(char[] cbuf, int off, int len) {
                if (consumed[0] == longNumber.length()) return -1;
                cbuf[off] = longNumber.charAt(consumed[0]++);
                return 1;
            }

            @Override
            public void close() {}
        };
        try (SimpleJsonParser parser = new SimpleJsonParser(oneCharReader)) {
            assertThrows(BindingException.class, parser::readNumber);
            assertTrue(consumed[0] <= 101, "generic reader should stop scanning at the length limit");
        }

        try (SimpleJsonParser parser = new SimpleJsonParser(aboveLimit)) {
            assertEquals(new BigInteger(aboveLimit), parser.readBigInteger());
            parser.endDocument();
        }
        try (SimpleJsonParser parser = new SimpleJsonParser(aboveLimit + ".5")) {
            assertEquals(new BigDecimal(aboveLimit + ".5"), parser.readBigDecimal());
            parser.endDocument();
        }
    }

    @Test
    void readsPrimitiveValues() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("[1,2,3,4,5.5,6.5,true]"));
            try {
                assertTrue(parser.beginArray());
                assertEquals(1L, parser.readLongValue());
                assertEquals(2, parser.readIntValue());
                assertEquals((short) 3, parser.readShortValue());
                assertEquals((byte) 4, parser.readByteValue());
                assertEquals(5.5d, parser.readDoubleValue());
                assertEquals(6.5f, parser.readFloatValue());
                assertEquals(true, parser.readBooleanValue());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsSmallStringInputAndCloses() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser("[1,true]");
            try {
                assertTrue(parser.beginArray());
                assertEquals(1, parser.readIntValue());
                assertTrue(parser.readBooleanValue());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void closePreventsReadsFromStringAndReaderInputs() throws Exception {
        SimpleJsonParser stringReader = new SimpleJsonParser("null");
        stringReader.close();
        assertThrows(IOException.class, stringReader::beginDocument);
        assertThrows(IOException.class, stringReader::peek);

        SimpleJsonParser readerInput = new SimpleJsonParser(new StringReader("null"));
        readerInput.close();
        assertThrows(IOException.class, readerInput::peek);
    }

    @Test
    void closeClearsBufferedInputAndEofState() throws Exception {
        SimpleJsonParser parser = new SimpleJsonParser("[1]");
        assertTrue(parser.beginArray());
        parser.close();
        assertThrows(IOException.class, parser::readIntValue);

        SimpleJsonParser eofReader = new SimpleJsonParser("null");
        eofReader.readIfNull();
        eofReader.endDocument();
        eofReader.close();
        assertThrows(IOException.class, eofReader::peek);

        SimpleJsonParser readerEof = new SimpleJsonParser(new StringReader("null"));
        readerEof.readIfNull();
        readerEof.endDocument();
        readerEof.close();
        assertThrows(IOException.class, readerEof::peek);
    }

    @Test
    void readsCharValuesAndRejectsMultiUnitStrings() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader(
                "[\"x\",\"\\\\\",\"\\u0041\",\"\\uD83D\\uDE00\",\"multiple\",2]"));
            try {
                assertTrue(parser.beginArray());
                assertEquals('x', parser.readCharValue());
                assertEquals('\\', parser.readCharValue());
                assertEquals('A', parser.readCharValue());
                assertThrows(BindingException.class, parser::readCharValue);
                assertThrows(BindingException.class, parser::readCharValue);
                assertEquals(2, parser.readIntValue());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void rejectsEmptyAndMalformedCharStringsAtValuePath() throws Exception {
        assertThrows(BindingException.class,
                () -> new SimpleJsonParser(new StringReader("\"\"")).readCharValue());

        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":[{\"b\":\"x\\uD83D\"}]}"));
            try {
                assertTrue(parser.beginObject());
                parser.nextName();
                assertTrue(parser.beginArray());
                assertTrue(parser.beginObject());
                parser.nextName();
                BindingException error = assertThrows(BindingException.class, parser::readCharValue);
                assertEquals("$.a[0].b", error.getPathSegment().rootedPathExpr());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsNullableBoxedScalars() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("[null,null,null,null,null,null,null]"));
            try {
                assertTrue(parser.beginArray());
                assertNull(parser.readLong());
                assertNull(parser.readInt());
                assertNull(parser.readShort());
                assertNull(parser.readByte());
                assertNull(parser.readDouble());
                assertNull(parser.readFloat());
                assertNull(parser.readBoolean());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void classifiesRootTokensAndReadsAllJsonEscapes() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader(
                " { \"name\":\"\\\"\\\\\\/\\b\\f\\n\\r\\t\\u0041\\uD83D\\uDE00\", \"n\":123, \"b\": true, \"nil\": null } "));
            try {
                assertEquals(JsonType.OBJECT, parser.peek());
                assertTrue(parser.beginObject());
                assertEquals("name", parser.nextName());
                assertEquals("\"\\/\b\f\n\r\tA😀", parser.readString());
                assertEquals("n", parser.nextName());
                assertEquals(123, parser.readNumber().intValue());
                assertEquals("b", parser.nextName());
                assertTrue(parser.readBooleanValue());
                assertEquals("nil", parser.nextName());
                parser.readIfNull();
                assertNull(parser.nextName());
                assertThrows(Exception.class, parser::peek);

            } finally {
                parser.close();
            }
        }
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader(""));
            try {
                assertThrows(Exception.class, parser::peek);

            } finally {
                parser.close();
            }
        }
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("x"));
            try {
                assertThrows(Exception.class, parser::peek);

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void readsNumericBoundariesAndBigNumbers() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader(
                "[-9223372036854775808,9223372036854775807,-2147483648,2147483647," +
                        "-32768,32767,-128,127,1.25e2,123456789012345678901234567890,1.20e-3]"));
            try {
                assertTrue(parser.beginArray());
                assertEquals(Long.MIN_VALUE, parser.readLongValue());
                assertEquals(Long.MAX_VALUE, parser.readLongValue());
                assertEquals(Integer.MIN_VALUE, parser.readIntValue());
                assertEquals(Integer.MAX_VALUE, parser.readIntValue());
                assertEquals(Short.MIN_VALUE, parser.readShortValue());
                assertEquals(Short.MAX_VALUE, parser.readShortValue());
                assertEquals(Byte.MIN_VALUE, parser.readByteValue());
                assertEquals(Byte.MAX_VALUE, parser.readByteValue());
                assertEquals(125d, parser.readDoubleValue());
                assertEquals(new BigInteger("123456789012345678901234567890"), parser.readBigInteger());
                assertEquals(new BigDecimal("1.20e-3"), parser.readBigDecimal());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void rejectsNumericOverflowAndInvalidGrammar() {
        String[] invalid = {"01", "-", "1.", "1e", "1e+", "-.1", "1x"};
        for (String value : invalid) {
            assertThrows(BindingException.class, () -> new SimpleJsonParser(new StringReader(value)).readNumber(), value);
        }
        assertThrows(BindingException.class, () -> new SimpleJsonParser(new StringReader("128")).readByteValue());
        assertThrows(BindingException.class,
                () -> new SimpleJsonParser(new StringReader("9223372036854775808")).readLongValue());
        assertThrows(BindingException.class, () -> new SimpleJsonParser(new StringReader("1.0")).readLongValue());
        assertThrows(BindingException.class, () -> new SimpleJsonParser(new StringReader("1e400")).readDoubleValue());
    }

    @Test
    void retainsEofAfterRootScalarAndEndDocument() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("42"));
            try {
                assertEquals(42, parser.readIntValue());
                assertThrows(Exception.class, parser::peek);
                assertThrows(Exception.class, parser::peek);
                parser.endDocument();
                assertThrows(Exception.class, parser::peek);
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void toleratesAZeroLengthReaderRead() throws Exception {
        Reader zeroThenData = new Reader() {
            private int reads;
            @Override
            public int read(char[] cbuf, int off, int len) {
                if (reads++ == 0) return 0;
                if (reads == 2) {
                    cbuf[off] = '1';
                    return 1;
                }
                return -1;
            }
            @Override
            public void close() { }
        };
        {
            SimpleJsonParser parser = new SimpleJsonParser(zeroThenData);
            try {
                assertEquals(1, parser.readIntValue());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void recoversBufferCapacityAndStateAfterNumericErrors() throws Exception {
        String hugeExponent = "1e" + "9".repeat(2048);
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("[" + hugeExponent + ",2]"));
            try {
                assertTrue(parser.beginArray());
                assertThrows(BindingException.class, parser::readDoubleValue);
                assertEquals(2, parser.readIntValue());
                assertFalse(parser.nextElement());

            } finally {
                parser.close();
            }
        }
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("1e"));
            try {
                assertThrows(BindingException.class, parser::readDoubleValue);
                assertThrows(BindingException.class, parser::readDoubleValue);

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void reportsNestedPathsForDirectAndSkippedErrors() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":[{\"b\":1e}]}"));
            try {
                assertTrue(parser.beginObject()); parser.nextName(); assertTrue(parser.beginArray()); assertTrue(parser.beginObject()); parser.nextName();
                BindingException error = assertThrows(BindingException.class, parser::readDoubleValue);
                assertEquals("$.a[0].b", error.getPathSegment().rootedPathExpr());

            } finally {
                parser.close();
            }
        }
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":[{\"b\":\"\\uD83D\"}]}"));
            try {
                BindingException error = assertThrows(BindingException.class, parser::skip);
                assertEquals("$.a[0].b", error.getPathSegment().rootedPathExpr());
                assertThrows(BindingException.class, parser::skip);

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void skippedNamesRetainDecodedNestedPathsAcrossBuffers() throws Exception {
        String longName = "n".repeat(8200);
        String json = "{\"unused\":0,\"a\\u0062\":{\"ignored\":true,\""
                + longName + "\":{\"last\":[1,1e]}}}";
        for (boolean direct : new boolean[]{false, true}) {
            SimpleJsonParser parser = direct
                    ? new SimpleJsonParser(json)
                    : new SimpleJsonParser(new StringReader(json));
            try {
                BindingException error = assertThrows(BindingException.class, parser::skip);
                assertEquals("$.ab." + longName + ".last[1]",
                        error.getPathSegment().rootedPathExpr());
            } finally {
                parser.close();
            }
        }
    }

    @Test
    void skippedNameStillRejectsInvalidEscapeAtContainingObject() throws Exception {
        SimpleJsonParser parser = new SimpleJsonParser("{\"a\":{\"bad\\q\":1}}");
        try {
            BindingException error = assertThrows(BindingException.class, parser::skip);
            assertEquals("$.a", error.getPathSegment().rootedPathExpr());
        } finally {
            parser.close();
        }
    }

    @Test
    void skipNextRejectsMalformedNumbersAtTheirNestedPath() {
        for (String value : new String[]{"01", "-", "1.", "1e", "1e+", "1x"}) {
            assertSkippedValueFailsAtB(value);
        }
    }

    @Test
    void skipNextRejectsMalformedStringsEscapesAndSurrogatesAtTheirNestedPath() {
        for (String value : new String[]{"\"unterminated", "\"\\q\"", "\"\\u12xz\"",
                "\"\\uD83D\"", "\"\\uDE00\""}) {
            assertSkippedValueFailsAtB(value);
        }
    }

    @Test
    void skipNextRejectsInvalidAndTruncatedLiteralsAtTheirNestedPath() {
        for (String value : new String[]{"tru", "fals", "nul", "truex", "falsex", "nullx"}) {
            assertSkippedValueFailsAtB(value);
        }
    }

    @Test
    void readWireValueRejectsMalformedJson() {
        String[] invalidValues = {
                "01", "-", "1.", "1e", "1e+", "1x",
                "\\"unterminated", "\\"\\\\q\\"", "\\"\\\\u12xz\\"",
                "\\"\\\\uD83D\\"", "\\"\\\\uDE00\\"",
                "tru", "fals", "nul", "truex", "falsex", "nullx",
                "[1,]", "{\\"a\\":1,}", "[1 2]", "{\\"a\\":1 \\"b\\":2}"
        };
        for (String value : invalidValues) {
            assertThrows(BindingException.class,
                    () -> new SimpleJsonParser(new StringReader(value)).readWireValue(), value);
            assertThrows(BindingException.class, () -> {
                try (SimpleJsonParser parser = new SimpleJsonParser(
                        new StringReader("{\\"a\\":[" + value + "]}"))) {
                    assertTrue(parser.beginObject());
                    assertEquals("a", parser.nextName());
                    assertTrue(parser.beginArray());
                    assertTrue(parser.nextElement());
                    parser.readWireValue();
                }
            }, value);
        }
    }

    private static void assertSkippedValueFailsAtB(String value) {
        try {
SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":[{\"b\":" + value + "}]}"));
try {
            BindingException error = assertThrows(BindingException.class, parser::skip, value);
            assertEquals("$.a[0].b", error.getPathSegment().rootedPathExpr(), value);

} finally { parser.close(); }
} catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void reportsContainerPathForNestedStructuralErrors() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("{\"a\":{x}}"));
            try {
                assertTrue(parser.beginObject());
                parser.nextName();
                assertTrue(parser.beginObject());
                BindingException error = assertThrows(BindingException.class, parser::peek);
                assertEquals("$.a", error.getPathSegment().rootedPathExpr());

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void enforcesStructuralDelimitersAndEscapes() throws Exception {
        for (String json : new String[]{"[1 2]", "{\"a\":1 \"b\":2}", "[1,]", "{\"a\":1,}"}) {
            {
                SimpleJsonParser parser = new SimpleJsonParser(new StringReader(json));
                try {
                    assertThrows(BindingException.class, parser::skip, json);

                } finally {
                    parser.close();
                }
            }
        }
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader("[\"\\uD83D\\uDE00\",null]"));
            try {
                assertTrue(parser.beginArray());
                assertEquals("😀", parser.readString());
                assertTrue(parser.readIfNull());
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
        assertThrows(BindingException.class,
                () -> new SimpleJsonParser(new StringReader("\"\\uDE00\"")).readString());
    }

    @Test
    void skipsEveryValueKind() throws Exception {
        {
            SimpleJsonParser parser = new SimpleJsonParser(new StringReader(
                "[\"x\",123,true,false,null,{\"a\":[1]},[2,3]]"));
            try {
                assertTrue(parser.beginArray());
                for (int i = 0; i < 7; i++) parser.skip();
                assertFalse(parser.nextElement());
                parser.endDocument();

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void propagatesReaderIoFailures() {
        Reader failing = new Reader() {
            @Override
            public int read(char[] cbuf, int off, int len) throws IOException {
                    throw new IOException("broken");
                }
            @Override
            public void close() { }
        };
        assertThrows(IOException.class, () -> new SimpleJsonParser(failing).peek());
    }

    @Test
    void propagatesReaderIoFailuresMidDocument() throws Exception {
        Reader failing = new Reader() {
            private boolean delivered;
            @Override
            public int read(char[] cbuf, int off, int len) throws IOException {
                if (delivered) throw new IOException("broken mid-document");
                delivered = true;
                cbuf[off] = '[';
                return 1;
            }
            @Override
            public void close() { }
        };
        {
            SimpleJsonParser parser = new SimpleJsonParser(failing);
            try {
                assertTrue(parser.beginArray());
                assertThrows(IOException.class, parser::peek);

            } finally {
                parser.close();
            }
        }
    }

    @Test
    void rawCollectionsPreserveValuesAcrossSizes() throws Exception {
        for (int size = 0; size <= 8; size++) {
            StringBuilder objectJson = new StringBuilder("{");
            StringBuilder arrayJson = new StringBuilder("[");
            for (int i = 0; i < size; i++) {
                if (i != 0) {
                    objectJson.append(',');
                    arrayJson.append(',');
                }
                objectJson.append('"').append("k").append(i).append("\":").append(i);
                arrayJson.append(i);
            }
            objectJson.append('}');
            arrayJson.append(']');

            try (SimpleJsonParser p = new SimpleJsonParser(new StringReader(objectJson.toString()))) {
                Map<String, Object> result = p.readRawObject();
                assertEquals(LinkedHashMap.class, result.getClass());
                assertEquals(size, result.size());
                for (int i = 0; i < size; i++) {
                    assertEquals("k" + i, new ArrayList<>(result.keySet()).get(i));
                    assertEquals(i, ((Number) result.get("k" + i)).intValue());
                }
                p.endDocument();
            }
            try (SimpleJsonParser p = new SimpleJsonParser(new StringReader(arrayJson.toString()))) {
                List<Object> result = p.readRawArray();
                assertEquals(ArrayList.class, result.getClass());
                assertEquals(size, result.size());
                for (int i = 0; i < size; i++) {
                    assertEquals(i, ((Number) result.get(i)).intValue());
                }
                p.endDocument();
            }
        }

        try (SimpleJsonParser p = new SimpleJsonParser(new StringReader("{\"a\":1,\"b\":2,\"c\":3,\"a\":4,\"d\":[null,{\"ok\":true}]}"))) {
            Map<String, Object> result = p.readRawObject();
            assertEquals(Arrays.asList("a", "b", "c", "d"),
                    new ArrayList<>(result.keySet()));
            assertEquals(4, ((Number) result.get("a")).intValue());
            assertEquals(2, ((List<?>) result.get("d")).size());
            p.endDocument();
        }
    }


}
