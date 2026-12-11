package org.sjf4j.backend.gson.binding;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/** StreamingParser backed directly by a Gson {@link JsonReader}. */
public final class GsonParser extends StreamingParser {

    private final JsonReader reader;

    /**
     * Creates a reader around a Gson JSON cursor.
     * @param reader the Gson reader
     */
    public GsonParser(JsonReader reader) {
        super(Backend.GSON);
        this.reader = Asserts.notNull(reader, "reader");
    }

    /** The owned native reader used by generated bindings. */
    public JsonReader nativeParser() { return reader; }

    @Override
    public void end() throws IOException {
        if (reader.peek() != JsonToken.END_DOCUMENT) {
            throw new IOException("expected end of document");
        }
    }

    @Override
    public JsonType peek() throws IOException {
        return valueType(reader.peek());
    }

    @Override
    public boolean beginObject() throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.BEGIN_OBJECT) {
            reader.beginObject();
            return true;
        }
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return false;
        }
        throw new BindingException("expected object or null, but was " + token);
    }

    @Override
    public boolean beginArray() throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.BEGIN_ARRAY) {
            reader.beginArray();
            return true;
        }
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return false;
        }
        throw new BindingException("expected array or null, but was " + token);
    }

    @Override
    public boolean readIfNull() throws IOException {
        JsonToken token = reader.peek();
        if (token != JsonToken.NULL) {
            requireValue(token, "value");
            return false;
        }
        reader.nextNull();
        return true;
    }

    @Override
    public boolean nextElement() throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.END_ARRAY) {
            reader.endArray();
            return false;
        }
        requireValue(token, "array element");
        return true;
    }

    @Override
    public String nextName() throws IOException {
        if (!reader.hasNext()) {
            reader.endObject();
            return null;
        }
        return reader.nextName();
    }

    @Override
    public String readString() throws IOException {
        return readIfNull() ? null : reader.nextString();
    }

    @Override
    public Number readNumber() throws IOException {
        return readIfNull() ? null : Numbers.parseNumber(reader.nextString());
    }

    @Override
    public Number readNumberExact() throws IOException {
        return readIfNull() ? null : Numbers.parseNumberExact(reader.nextString());
    }

    @Override
    public long readLongValue() throws IOException {
        return reader.nextLong();
    }

    @Override
    public int readIntValue() throws IOException {
        return reader.nextInt();
    }

    @Override
    public short readShortValue() throws IOException {
        return Numbers.toShort(reader.nextInt());
    }

    @Override
    public byte readByteValue() throws IOException {
        return Numbers.toByte(reader.nextInt());
    }

    @Override
    public double readDoubleValue() throws IOException {
        return reader.nextDouble();
    }

    @Override
    public float readFloatValue() throws IOException {
        return Numbers.toFloat(reader.nextDouble());
    }

    @Override
    public boolean readBooleanValue() throws IOException {
        return reader.nextBoolean();
    }

    @Override
    public BigInteger readBigInteger() throws IOException {
        return readIfNull() ? null : new BigInteger(reader.nextString());
    }

    @Override
    public BigDecimal readBigDecimal() throws IOException {
        return readIfNull() ? null : new BigDecimal(reader.nextString());
    }

    @Override
    public void skip() throws IOException {
        requireValue(reader.peek(), "value");
        reader.skipValue();
    }

    @Override
    public Object readRaw(NodeConfig config) throws IOException {
        return GsonNativeReadSupport.readRaw(reader, config.exactNumbers);
    }

    @Override
    public Map<String, Object> readRawObject(NodeConfig config) throws IOException {
        return GsonNativeReadSupport.readRawObject(reader, config.exactNumbers);
    }

    @Override
    public List<Object> readRawArray(NodeConfig config) throws IOException {
        return GsonNativeReadSupport.readRawArray(reader, config.exactNumbers);
    }

    @Override
    public void close() {
        // Gson has no pooled parser resources; the caller owns the input.
    }

    private static void requireValue(JsonToken token, String name) throws IOException {
        if (token == JsonToken.END_DOCUMENT || token == JsonToken.END_OBJECT
                || token == JsonToken.END_ARRAY || token == JsonToken.NAME) {
            throw new IOException("expected " + name + ", but was " + token);
        }
    }

    private static JsonType valueType(JsonToken token) throws IOException {
        switch (token) {
            case BEGIN_OBJECT:
                return JsonType.OBJECT;
            case BEGIN_ARRAY:
                return JsonType.ARRAY;
            case STRING:
                return JsonType.STRING;
            case NUMBER:
                return JsonType.NUMBER;
            case BOOLEAN:
                return JsonType.BOOLEAN;
            case NULL:
                return JsonType.NULL;
            default:
                throw new IOException("expected value, but was " + token);
        }
    }
}
