package org.sjf4j.binding;

import org.junit.jupiter.api.Test;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.binding.Backend;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StreamingParserDefaultMethodTest {
    @Test
    void readerDefaultsHandleBoxedAndNullableValues() throws Exception {
        RecordingReader values = new RecordingReader(false, JsonType.STRING);
        assertEquals("text", values.readString());
        assertEquals(1L, values.readLong());
        assertEquals(2, values.readInt());
        assertEquals((short) 3, values.readShort());
        assertEquals((byte) 4, values.readByte());
        assertEquals(5.5d, values.readDouble());
        assertEquals(6.5f, values.readFloat());
        assertEquals(true, values.readBoolean());

        RecordingReader nulls = new RecordingReader(true, JsonType.STRING);
        assertNull(nulls.readString());
        assertNull(nulls.readLong());
        assertNull(nulls.readInt());
        assertNull(nulls.readShort());
        assertNull(nulls.readByte());
        assertNull(nulls.readDouble());
        assertNull(nulls.readFloat());
        assertNull(nulls.readBoolean());
    }

    @Test
    void readerDocumentDefaultsUseExpectedSemantics() throws Exception {
        RecordingReader reader = new RecordingReader(false, JsonType.STRING);
        reader.start();
        assertEquals(JsonType.STRING, reader.peek());
        reader.end();
    }

    private static final class RecordingReader extends StreamingParser {
        private final boolean nullValue;
        private final JsonType type;

        private RecordingReader(boolean nullValue, JsonType type) {
            super(Backend.AUTO);
            this.nullValue = nullValue;
            this.type = type;
        }

        @Override
        public void end() throws IOException {}
        public JsonType peek() { return type; }
        public boolean readIfNull() { return nullValue; }
        public boolean beginObject() { return false; }
        public boolean beginArray() { return false; }
        public boolean nextElement() { return false; }
        public String nextName() { return "name"; }
        @Override
        public String readString() { return nullValue ? null : "text"; }
        @Override
        public Number readNumber() { return nullValue ? null : 1; }
        @Override
        public Number readNumberExact() { return readNumber(); }
        @Override
        public long readLongValue() { return 1L; }
        public int readIntValue() { return 2; }
        public short readShortValue() { return 3; }
        public byte readByteValue() { return 4; }
        public double readDoubleValue() { return 5.5d; }
        public float readFloatValue() { return 6.5f; }
        public boolean readBooleanValue() { return true; }
        public char readCharValue() { return 'x'; }
        public BigInteger readBigInteger() { return BigInteger.ZERO; }
        public BigDecimal readBigDecimal() { return BigDecimal.ZERO; }
        public void skip() {}

        @Override
        public Object readRaw(org.sjf4j.NodeConfig config) throws IOException { return null; }
        public void close() {}
    }
}
