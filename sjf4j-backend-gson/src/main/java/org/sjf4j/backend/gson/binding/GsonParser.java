package org.sjf4j.backend.gson.binding;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
        this(reader, false);
    }

    public GsonParser(JsonReader reader, boolean exactNumbers) {
        super(Backend.GSON, exactNumbers);
        this.reader = Asserts.notNull(reader, "reader");
    }

    @Override
    public void endDocument() throws IOException {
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
    public Object readRaw() throws IOException {
        return readRawValue();
    }

    @Override
    public Map<String, Object> readRawObject() throws IOException {
        return readRawObjectValue();
    }

    @Override
    public List<Object> readRawArray() throws IOException {
        return readRawArrayValue();
    }

    private Object readRawValue() throws IOException {
        JsonToken token = reader.peek();
        switch (token) {
            case BEGIN_OBJECT:
                return _readRawObject();
            case BEGIN_ARRAY:
                return _readRawArray();
            case STRING:
                return reader.nextString();
            case NUMBER:
                return exactNumbers() ? Numbers.parseNumberExact(reader.nextString())
                        : Numbers.parseNumber(reader.nextString());
            case BOOLEAN:
                return reader.nextBoolean();
            case NULL:
                reader.nextNull();
                return null;
            default:
                throw new BindingException("unexpected token '" + token + "'");
        }
    }

    private Map<String, Object> readRawObjectValue() throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (token != JsonToken.BEGIN_OBJECT) {
            throw new BindingException("expected raw object or null, but was '" + token + "'");
        }
        return _readRawObject();
    }

    private List<Object> readRawArrayValue() throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (token != JsonToken.BEGIN_ARRAY) {
            throw new BindingException("expected raw array or null, but was '" + token + "'");
        }
        return _readRawArray();
    }


    private Map<String, Object> _readRawObject() throws IOException {
        Map<String, Object> value = new LinkedHashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            value.put(reader.nextName(), readRawValue());
        }
        reader.endObject();
        return value;
    }

    private List<Object> _readRawArray() throws IOException {
        List<Object> value = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            value.add(readRawValue());
        }
        reader.endArray();
        return value;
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
