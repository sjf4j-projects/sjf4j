package org.sjf4j.backend.jsonp.binding;

import jakarta.json.stream.JsonParser;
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

/**
 * StreamingParser backed directly by a JSON-P {@link JsonParser}.
 *
 * <p>Requires Jakarta JSON Processing API 2.1 or later. A supplied parser
 * retains its current event when {@code currentEvent()} is supported. When
 * that method is unsupported, the parser must not have been advanced before
 * construction, since its previous position cannot be recovered.</p>
 */
public final class JsonpParser extends StreamingParser {

    private final JsonParser parser;
    private JsonParser.Event current;

    /**
     * Creates a reader around a JSON-P event parser.
     * @param parser the JSON-P parser
     */
    public JsonpParser(JsonParser parser) {
        this(parser, false);
    }

    /**
     * Creates a parser with an explicit numeric precision policy.
     *
     * @param parser the JSON-P parser
     * @param exactNumbers whether numbers should preserve their exact representation
     */
    public JsonpParser(JsonParser parser, boolean exactNumbers) {
        super(Backend.JSONP, exactNumbers);
        this.parser = Asserts.notNull(parser, "parser");
        try {
            current = parser.currentEvent();
        } catch (UnsupportedOperationException ignored) {
            advance();
            return;
        }
        if (current == null) {
            advance();
        }
    }

    @Override
    public void endDocument() throws IOException {
        if (current != null) {
            throw new IOException("expected end of document");
        }
    }
    @Override
    public JsonType peek() throws IOException {
        return valueType(current);
    }

    @Override
    public boolean beginObject() {
        return beginContainer(JsonParser.Event.START_OBJECT);
    }

    @Override
    public boolean beginArray() {
        return beginContainer(JsonParser.Event.START_ARRAY);
    }

    private boolean beginContainer(JsonParser.Event expected) {
        if (current == expected) {
            advance();
            return true;
        }
        if (current == JsonParser.Event.VALUE_NULL) {
            advance();
            return false;
        }
        throw new BindingException("expected " + (expected == JsonParser.Event.START_OBJECT ? "OBJECT" : "ARRAY")
                + " or null, but was " + (current == null ? "EOF" : current));
    }

    @Override
    public boolean readIfNull() throws IOException {
        if (nextIf(JsonParser.Event.VALUE_NULL)) return true;
        requireValue("value");
        return false;
    }

    @Override
    public boolean nextElement() throws IOException {
        if (nextIf(JsonParser.Event.END_ARRAY)) return false;
        requireValue("array element");
        return true;
    }

    @Override
    public String nextName() throws IOException {
        if (current == JsonParser.Event.END_OBJECT) {
            advance();
            return null;
        }
        require(JsonParser.Event.KEY_NAME, "name");
        String name = parser.getString();
        advance();
        return name;
    }

    @Override
    public String readString() throws IOException {
        if (readIfNull()) {
            return null;
        }
        require(JsonParser.Event.VALUE_STRING, "string or null");
        String value = parser.getString();
        advance();
        return value;
    }

    @Override
    public Number readNumber() throws IOException {
        return _readNumber(false);
    }

    @Override
    public Number readNumberExact() throws IOException {
        return _readNumber(true);
    }

    private Number _readNumber(boolean exactNumbers) throws IOException {
        if (readIfNull()) {
            return null;
        }
        require(JsonParser.Event.VALUE_NUMBER, "number or null");
        String text = parser.getString();
        Number value = exactNumbers ? Numbers.parseNumberExact(text) : Numbers.parseNumber(text);
        advance();
        return value;
    }

    @Override
    public long readLongValue() throws IOException {
        BigDecimal value = number();
        advance();
        return Numbers.toLong(value);
    }

    @Override
    public int readIntValue() throws IOException {
        int value = parser.getInt();
        advance();
        return value;
    }

    @Override
    public short readShortValue() throws IOException {
        int value = parser.getInt();
        advance();
        return Numbers.toShort(value);
    }

    @Override
    public byte readByteValue() throws IOException {
        int value = parser.getInt();
        advance();
        return Numbers.toByte(value);
    }

    @Override
    public double readDoubleValue() throws IOException {
        BigDecimal value = number();
        advance();
        return Numbers.toDouble(value);
    }

    @Override
    public float readFloatValue() throws IOException {
        BigDecimal value = number();
        advance();
        return Numbers.toFloat(value);
    }

    @Override
    public boolean readBooleanValue() throws IOException {
        if (current != JsonParser.Event.VALUE_TRUE && current != JsonParser.Event.VALUE_FALSE) {
            throw expected("boolean");
        }
        boolean value = current == JsonParser.Event.VALUE_TRUE;
        advance();
        return value;
    }

    @Override
    public BigInteger readBigInteger() throws IOException {
        if (readIfNull()) {
            return null;
        }
        BigInteger value = Numbers.toBigInteger(number());
        advance();
        return value;
    }

    @Override
    public BigDecimal readBigDecimal() throws IOException {
        if (readIfNull()) {
            return null;
        }
        BigDecimal value = number();
        advance();
        return value;
    }

    @Override
    public void skip() throws IOException {
        if (current == null) {
            throw expected("value");
        }
        switch (current) {
            case VALUE_STRING:
            case VALUE_NUMBER:
            case VALUE_TRUE:
            case VALUE_FALSE:
            case VALUE_NULL:
                advance();
                return;
            case START_OBJECT:
            case START_ARRAY:
                skipComposite();
                return;
            default:
                throw expected("value");
        }
    }

    @Override
    public Object readRaw() throws IOException {
        if (current == null) {
            throw new BindingException("unexpected token 'EOF'");
        }
        switch (current) {
            case START_OBJECT:
                return _readRawObject();
            case START_ARRAY:
                return _readRawArray();
            case VALUE_STRING:
                return readString();
            case VALUE_NUMBER:
                return _readNumber(exactNumbers);
            case VALUE_TRUE:
            case VALUE_FALSE:
                return readBooleanValue();
            case VALUE_NULL:
                advance();
                return null;
            default:
                throw new BindingException("unexpected token '" + (current == null ? "EOF" : current) + "'");
        }
    }

    @Override
    public void close() {
        parser.close();
    }

    @Override
    public Map<String, Object> readRawObject() throws IOException {
        if (current == JsonParser.Event.VALUE_NULL) {
            advance();
            return null;
        }
        if (current != JsonParser.Event.START_OBJECT) {
            throw new BindingException("expected raw object or null");
        }
        return _readRawObject();
    }

    @Override
    public List<Object> readRawArray() throws IOException {
        if (current == JsonParser.Event.VALUE_NULL) {
            advance();
            return null;
        }
        if (current != JsonParser.Event.START_ARRAY) {
            throw new BindingException("expected raw array or null");
        }
        return _readRawArray();
    }

    private Map<String, Object> _readRawObject() throws IOException {
        advance();
        Map<String, Object> value = new LinkedHashMap<>();
        String name;
        while ((name = nextName()) != null) {
            value.put(name, readRaw());
        }
        return value;
    }

    private List<Object> _readRawArray() throws IOException {
        advance();
        List<Object> value = new ArrayList<>();
        while (nextElement()) {
            value.add(readRaw());
        }
        return value;
    }

    private BigDecimal number() throws IOException {
        require(JsonParser.Event.VALUE_NUMBER, "number");
        return parser.getBigDecimal();
    }

    private void skipComposite() throws IOException {
        int depth = 0;
        do {
            if (current == null) {
                throw expected("composite end");
            }
            if (current == JsonParser.Event.START_OBJECT || current == JsonParser.Event.START_ARRAY) {
                depth++;
            } else if (current == JsonParser.Event.END_OBJECT || current == JsonParser.Event.END_ARRAY) {
                depth--;
            }
            advance();
        } while (depth != 0);
    }

    private boolean nextIf(JsonParser.Event event) {
        if (current != event) {
            return false;
        }
        advance();
        return true;
    }

    private void require(JsonParser.Event event, String name) throws IOException {
        if (current != event) {
            throw expected(name);
        }
    }

    private IOException expected(String name) {
        return new IOException("expected " + name + ", but was " + (current == null ? "EOF" : current));
    }

    private void advance() {
        current = parser.hasNext() ? parser.next() : null;
    }

    private void requireValue(String name) throws IOException {
        if (current == null || current == JsonParser.Event.KEY_NAME
                || current == JsonParser.Event.END_OBJECT || current == JsonParser.Event.END_ARRAY) {
            throw expected(name);
        }
    }

    private static JsonType valueType(JsonParser.Event event) throws IOException {
        if (event == null) throw new IOException("expected value, but was EOF");
        switch (event) {
            case START_OBJECT: return JsonType.OBJECT;
            case START_ARRAY: return JsonType.ARRAY;
            case VALUE_STRING: return JsonType.STRING;
            case VALUE_NUMBER: return JsonType.NUMBER;
            case VALUE_TRUE:
            case VALUE_FALSE: return JsonType.BOOLEAN;
            case VALUE_NULL: return JsonType.NULL;
            default: throw new IOException("expected value, but was " + event);
        }
    }
}
