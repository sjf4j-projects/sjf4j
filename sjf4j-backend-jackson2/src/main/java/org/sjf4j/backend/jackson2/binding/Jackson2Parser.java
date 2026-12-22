package org.sjf4j.backend.jackson2.binding;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Numbers;
import org.sjf4j.util.Asserts;
import org.sjf4j.value.FastUuid;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.LocalDateTime;
import org.sjf4j.value.FastOffsetDateTime;
import org.sjf4j.value.FastInstant;
import org.sjf4j.value.FastLocalDateTime;
import org.sjf4j.value.FastLocalTime;
import org.sjf4j.value.FastOffsetTime;
import java.time.OffsetTime;
import java.time.LocalTime;
import org.sjf4j.value.FastLocalDate;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Jackson 2 adapter for the consuming-value streaming protocol.
 *
 * <p>The normal object-binding path keeps Jackson's cursor on FIELD_NAME
 * after {@link #nextNameMatch(NameMatcher)}. The following read operation
 * advances directly to its value using Jackson's fused nextXxxValue methods
 * where available. No lookahead flag is needed on that hot path.</p>
 *
 * <p>{@code prefetched} is used only for a failed conditional probe,
 * {@link #peek()}, or a parser supplied with an existing current token.
 * Such a token has been fetched physically but remains unconsumed logically.</p>
 */
public final class Jackson2Parser extends StreamingParser {

    private final JsonParser parser;
    private boolean prefetched;

    /**
     * Creates a reader, preserving a parser already positioned on a token.
     * @param parser the Jackson 2 parser
     */
    public Jackson2Parser(JsonParser parser) {
        this(parser, false);
    }

    /**
     * Creates a parser with an explicit numeric precision policy.
     *
     * @param parser the Jackson 2 parser
     * @param exactNumbers whether numbers should preserve their exact representation
     */
    public Jackson2Parser(JsonParser parser, boolean exactNumbers) {
        super(Backend.JACKSON2, exactNumbers);
        this.parser = Asserts.notNull(parser, "parser");
        // A caller may supply a parser already positioned on the first token.
        this.prefetched = parser.currentToken() != null;
    }

    /**
     * Returns the native parser for a complete native read, with no pending
     * logical lookahead. Do not interleave native token traversal with logical reads.
     * @return the underlying Jackson parser
     */
    public JsonParser nativeParser() {
        if (prefetched) {
            throw new IllegalStateException("cannot access native parser with pending lookahead token");
        }
        return parser;
    }

    /* --------------------------------------------------------------
     * Document / inspection
     * -------------------------------------------------------------- */

    @Override
    public void endDocument() throws IOException {
        if (prefetched) {
            prefetched = false;
            JsonToken current = parser.currentToken();
            if (current != null) {
                throw expected("end of document", current);
            }
            return;
        }

        JsonToken current = parser.nextToken();
        if (current != null) {
            throw expected("end of document", current);
        }
    }

    @Override
    public JsonType peek() throws IOException {
        return valueType(pendingToken());
    }

    @Override
    public NameMatcher createNameMatcher(String[] names, String[][] aliases) {
        return new Jackson2NameMatcher(names, aliases);
    }

    /* --------------------------------------------------------------
     * Conditional consumption
     * -------------------------------------------------------------- */

    @Override
    public boolean beginObject() throws IOException {
        return beginContainer(JsonToken.START_OBJECT);
    }

    @Override
    public boolean beginArray() throws IOException {
        return beginContainer(JsonToken.START_ARRAY);
    }

    private boolean beginContainer(JsonToken expected) throws IOException {
        JsonToken current = prefetched ? parser.currentToken() : parser.nextToken();
        prefetched = false;
        if (current == expected) return true;
        if (current == JsonToken.VALUE_NULL) return false;
        throw new BindingException("expected " + (expected == JsonToken.START_OBJECT ? "OBJECT" : "ARRAY")
                + " or null, but was " + (current == null ? "EOF" : current));
    }

    @Override
    public boolean readIfNull() throws IOException {
        JsonToken current = pendingToken();
        if (current == JsonToken.VALUE_NULL) {
            prefetched = false;
            return true;
        }
        requireValue(current, "value");
        return false;
    }

    @Override
    public boolean nextElement() throws IOException {
        JsonToken current = pendingToken();
        if (current == JsonToken.END_ARRAY) {
            prefetched = false;
            return false;
        }
        requireValue(current, "array element");
        return true;
    }

    /* --------------------------------------------------------------
     * Property names
     * -------------------------------------------------------------- */

    @Override
    public String nextName() throws IOException {
        if (prefetched) {
            prefetched = false;
            JsonToken current = parser.currentToken();
            if (current == JsonToken.END_OBJECT) {
                return null;
            }
            if (current != JsonToken.FIELD_NAME) {
                throw expected(JsonToken.FIELD_NAME.name(), current);
            }
            return parser.currentName();
        }

        String name = parser.nextFieldName();
        if (name != null) {
            return name;
        }
        if (parser.currentToken() == JsonToken.END_OBJECT) {
            return null;
        }
        throw expected(JsonToken.FIELD_NAME.name(), parser.currentToken());
    }

    /**
     * Matches the next name. Jackson 2 can match an expected serialized name
     * without materializing a String; remaining names use the fallback table.
     * The parser stays at FIELD_NAME, so the value remains pending.
     */
    @Override
    public String currentName() throws IOException {
        return parser.currentName();
    }

    @Override
    public int nextNameMatch(NameMatcher matcher) throws IOException {
        return nextNameMatch(matcher, -1);
    }

    @Override
    public int nextNameMatch(NameMatcher matcher, int expectedIndex) throws IOException {
        Jackson2NameMatcher jacksonMatcher = (Jackson2NameMatcher) matcher;
        if (prefetched) {
            JsonToken current = parser.currentToken();
            prefetched = false;
            if (current == JsonToken.END_OBJECT) {
                return NameMatcher.OBJECT_END;
            }
            if (current != JsonToken.FIELD_NAME) {
                throw expected(JsonToken.FIELD_NAME.name(), current);
            }
            return matcher.fallback(parser.currentName());
        }

        if (expectedIndex >= 0 && expectedIndex < jacksonMatcher.serializedNames.length) {
            if (parser.nextFieldName(jacksonMatcher.serializedNames[expectedIndex])) {
                return expectedIndex;
            }
            // On mismatch, nextFieldName already advanced to the actual name/end.
            JsonToken current = parser.currentToken();
            if (current == JsonToken.FIELD_NAME) {
                return matcher.fallback(parser.currentName());
            }
            if (current == JsonToken.END_OBJECT) {
                return NameMatcher.OBJECT_END;
            }
            throw expected(JsonToken.FIELD_NAME.name(), current);
        }

        String name = parser.nextFieldName();
        if (name != null) {
            return matcher.fallback(name);
        }
        if (parser.currentToken() == JsonToken.END_OBJECT) {
            return NameMatcher.OBJECT_END;
        }
        throw expected(JsonToken.FIELD_NAME.name(), parser.currentToken());
    }

    /* --------------------------------------------------------------
     * String / generic number
     * -------------------------------------------------------------- */

    @Override
    public LocalTime readLocalTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastLocalTime.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }
  
    @Override
    public LocalDateTime readLocalDateTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastLocalDateTime.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public Instant readInstant() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastInstant.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public OffsetDateTime readOffsetDateTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastOffsetDateTime.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public OffsetTime readOffsetTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastOffsetTime.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public LocalDate readLocalDate() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) {
            throw expected("string or null", token);
        }
        return FastLocalDate.parse(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public UUID readUuid() throws IOException {
//        String str = readString();
//        return str == null ? null : FastUuid.parseUUID(str);
        JsonToken token = prefetched ? parser.currentToken() : parser.nextToken();
        prefetched = false;
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token != JsonToken.VALUE_STRING) {
            throw expected("string or null", token);
        }
        return FastUuid.parseUUID(parser.getTextCharacters(), parser.getTextOffset(), parser.getTextLength());
    }

    @Override
    public String readString() throws IOException {
        if (prefetched) {
            prefetched = false;
            JsonToken current = parser.currentToken();
            if (current == JsonToken.VALUE_NULL) {
                return null;
            }
            if (current == JsonToken.VALUE_STRING) {
                return parser.getText();
            }
            throw expected("string or null", current);
        }

        String value = parser.nextTextValue();
        if (value != null) {
            return value;
        }
        JsonToken current = parser.currentToken();
        if (current == JsonToken.VALUE_NULL) {
            return null;
        }
        throw expected("string or null", current);
    }

    @Override
    public Number readNumber() throws IOException {
        JsonToken current = nextValue();
        if (current == JsonToken.VALUE_NULL) {
            return null;
        }
        return parser.getNumberValue();
    }

    @Override
    public Number readNumberExact() throws IOException {
        JsonToken current = nextValue();
        if (current == JsonToken.VALUE_NULL) {
            return null;
        }
        return parser.getNumberValueExact();
    }

    /* --------------------------------------------------------------
     * Primitive values (non-null)
     * -------------------------------------------------------------- */

    @Override
    public long readLongValue() throws IOException {
        if (prefetched) {
            prefetched = false;
            return parser.getLongValue();
        }

        long value = parser.nextLongValue(0L);
        if (value != 0L || parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            return value;
        }
        // Includes floating-point values and invalid tokens: defer to parser.
        return parser.getLongValue();
    }

    @Override
    public int readIntValue() throws IOException {
        if (prefetched) {
            prefetched = false;
            return parser.getIntValue();
        }

        int value = parser.nextIntValue(0);
        if (value != 0 || parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            return value;
        }
        return parser.getIntValue();
    }

    @Override
    public short readShortValue() throws IOException {
        nextValue();
        return Numbers.toShort(parser.getNumberValue());
    }

    @Override
    public byte readByteValue() throws IOException {
        nextValue();
        // JSON -> Java signed byte. Do not allow Jackson's unsigned 128..255 path.
        return Numbers.toByte(parser.getNumberValue());
    }

    @Override
    public double readDoubleValue() throws IOException {
        nextValue();
        return parser.getDoubleValue();
    }

    @Override
    public float readFloatValue() throws IOException {
        nextValue();
        return parser.getFloatValue();
    }

    @Override
    public boolean readBooleanValue() throws IOException {
        if (prefetched) {
            prefetched = false;
            return parser.getBooleanValue();
        }

        Boolean value = parser.nextBooleanValue();
        return value != null ? value : parser.getBooleanValue();
    }

    /* --------------------------------------------------------------
     * Boxed primitive values (nullable)
     * -------------------------------------------------------------- */

    @Override
    public Long readLong() throws IOException {
        if (prefetched) {
            prefetched = false;
            if (parser.currentToken() == JsonToken.VALUE_NULL) {
                return null;
            }
            return parser.getLongValue();
        }

        long value = parser.nextLongValue(0L);
        if (value != 0L) {
            return value;
        }
        JsonToken current = parser.currentToken();
        if (current == JsonToken.VALUE_NUMBER_INT) {
            return 0L;
        }
        if (current == JsonToken.VALUE_NULL) {
            return null;
        }
        return parser.getLongValue();
    }

    @Override
    public Integer readInt() throws IOException {
        if (prefetched) {
            prefetched = false;
            if (parser.currentToken() == JsonToken.VALUE_NULL) {
                return null;
            }
            return parser.getIntValue();
        }

        int value = parser.nextIntValue(0);
        if (value != 0) {
            return value;
        }
        JsonToken current = parser.currentToken();
        if (current == JsonToken.VALUE_NUMBER_INT) {
            return 0;
        }
        if (current == JsonToken.VALUE_NULL) {
            return null;
        }
        return parser.getIntValue();
    }

    @Override
    public Short readShort() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null
                : Numbers.toShort(parser.getNumberValue());
    }

    @Override
    public Byte readByte() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null
                : Numbers.toByte(parser.getNumberValue());
    }

    @Override
    public Double readDouble() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null : parser.getDoubleValue();
    }

    @Override
    public Float readFloat() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null : parser.getFloatValue();
    }

    @Override
    public Boolean readBoolean() throws IOException {
        if (prefetched) {
            prefetched = false;
            if (parser.currentToken() == JsonToken.VALUE_NULL) {
                return null;
            }
            return parser.getBooleanValue();
        }

        Boolean value = parser.nextBooleanValue();
        if (value != null) {
            return value;
        }
        if (parser.currentToken() == JsonToken.VALUE_NULL) {
            return null;
        }
        return parser.getBooleanValue();
    }

    @Override
    public char readCharValue() throws IOException {
        if (nextValue() != JsonToken.VALUE_STRING) {
            throw new BindingException("expected string for char");
        }
        return currentChar();
    }

    @Override
    public Character readChar() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) {
            throw expected("string or null", token);
        }
        return currentChar();
    }

    private char currentChar() throws IOException {
        int length = parser.getTextLength();
        if (length != 1) {
            throw new BindingException("cannot read char: expected single-character string, but length was " + length);
        }
        return parser.getTextCharacters()[parser.getTextOffset()];
    }

    /* --------------------------------------------------------------
     * Arbitrary-precision numbers
     * -------------------------------------------------------------- */

    @Override
    public BigInteger readBigInteger() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null : parser.getBigIntegerValue();
    }

    @Override
    public BigDecimal readBigDecimal() throws IOException {
        JsonToken current = nextValue();
        return current == JsonToken.VALUE_NULL ? null : parser.getDecimalValue();
    }

    /* --------------------------------------------------------------
     * Skip / raw OBNT
     * -------------------------------------------------------------- */

    @Override
    public void skip() throws IOException {
        JsonToken current = nextValue();
        requireValue(current, "value");
        parser.skipChildren();
    }

    @Override
    public WireValue readWireValue() throws IOException {
        JsonToken pending = pendingToken();
        requireValue(pending, "wire value");

        com.fasterxml.jackson.core.JsonLocation startLocation = parser.getTokenLocation();
        Object source = startLocation.getSourceRef();
        long startByte = startLocation.getByteOffset();
        long startChar = startLocation.getCharOffset();
        boolean byteSource = source instanceof byte[] && startByte >= 0;
        boolean charSource = (source instanceof String || source instanceof char[])
                && startChar >= 0;
        if (!byteSource && !charSource) {
            throw new BindingException("WireValue reading requires an in-memory String or byte[] Jackson source");
        }

        JsonToken current = nextValue();
        if (current == JsonToken.START_OBJECT || current == JsonToken.START_ARRAY) {
            parser.skipChildren();
        }
        parser.finishToken();

        com.fasterxml.jackson.core.JsonLocation endLocation = parser.getCurrentLocation();
        if (byteSource) {
            long end = endLocation.getByteOffset();
            byte[] bytes = (byte[]) source;
            if (end < startByte || end > bytes.length) {
                throw new IOException("Jackson did not report usable byte offsets for WireValue");
            }
            return new WireValue(Arrays.copyOfRange(bytes, (int) startByte, (int) end));
        }

        long end = endLocation.getCharOffset();
        if (end < startChar) {
            throw new IOException("Jackson did not report usable character offsets for WireValue");
        }
        if (source instanceof String) {
            String text = (String) source;
            if (end > text.length()) throw new IOException("Jackson character offset exceeds source length");
            return new WireValue(text.substring((int) startChar, (int) end));
        }
        char[] chars = (char[]) source;
        if (end > chars.length) throw new IOException("Jackson character offset exceeds source length");
        return new WireValue(new String(chars, (int) startChar, (int) (end - startChar)));
    }

    @Override
    public Object readRaw() throws IOException {
        return _readRawCurrent(nextValue());
    }

    private Object _readRawCurrent(JsonToken current) throws IOException {
        if (current == null) {
            throw expected("raw node", null);
        }
        switch (current) {
            case START_OBJECT:
                return _readRawObject();
            case START_ARRAY:
                return _readRawArray();
            case VALUE_STRING:
                return parser.getText();
            case VALUE_NUMBER_INT:
            case VALUE_NUMBER_FLOAT:
                return exactNumbers ? parser.getNumberValueExact() : parser.getNumberValue();
            case VALUE_TRUE:
                return Boolean.TRUE;
            case VALUE_FALSE:
                return Boolean.FALSE;
            case VALUE_NULL:
                return null;
            default:
                throw expected("raw node", current);
        }
    }

    @Override
    public Map<String, Object> readRawObject() throws IOException {
        JsonToken current = nextValue();
        if (current == JsonToken.VALUE_NULL) return null;
        if (current != JsonToken.START_OBJECT) {
            throw new BindingException("expected raw object or null, but was " + current);
        }
        return _readRawObject();
    }

    @Override
    public List<Object> readRawArray() throws IOException {
        JsonToken current = nextValue();
        if (current == JsonToken.VALUE_NULL) return null;
        if (current != JsonToken.START_ARRAY) {
            throw new BindingException("expected raw array or null, but was " + current);
        }
        return _readRawArray();
    }

    private Map<String, Object> _readRawObject() throws IOException {
        Map<String, Object> value = new LinkedHashMap<>();
        String name;
        while ((name = parser.nextFieldName()) != null) {
            value.put(name, _readRawCurrent(parser.nextToken()));
        }
        return value;
    }

    private List<Object> _readRawArray() throws IOException {
        List<Object> value = new ArrayList<>();
        JsonToken token;
        while ((token = parser.nextToken()) != JsonToken.END_ARRAY) {
            value.add(_readRawCurrent(token));
        }
        return value;
    }

    /* --------------------------------------------------------------
     * Lifecycle / helpers
     * -------------------------------------------------------------- */

    @Override
    public void close() throws IOException {
        parser.close();
    }

    /** Consumes a prefetched token, or advances the parser exactly once. */
    private JsonToken nextValue() throws IOException {
        if (prefetched) {
            prefetched = false;
            return parser.currentToken();
        }
        return parser.nextToken();
    }

    /** Returns the pending token, advancing the physical cursor only once. */
    private JsonToken pendingToken() throws IOException {
        if (!prefetched) {
            parser.nextToken();
            prefetched = true;
        }
        return parser.currentToken();
    }

    private static void requireValue(JsonToken token, String name) throws IOException {
        if (token != null) {
            switch (token) {
                case START_OBJECT:
                case START_ARRAY:
                case VALUE_STRING:
                case VALUE_NUMBER_INT:
                case VALUE_NUMBER_FLOAT:
                case VALUE_TRUE:
                case VALUE_FALSE:
                case VALUE_NULL:
                    return;
                default:
                    break;
            }
        }
        throw expected(name, token);
    }

    private static IOException expected(String expected, JsonToken actual) {
        return new IOException("expected " + expected + ", but was " + (actual == null ? "EOF" : actual));
    }

    private static JsonType valueType(JsonToken token) throws IOException {
        if (token == null) throw expected("value", null);
        switch (token) {
            case START_OBJECT:
                return JsonType.OBJECT;
            case START_ARRAY:
                return JsonType.ARRAY;
            case VALUE_STRING:
                return JsonType.STRING;
            case VALUE_NUMBER_INT:
            case VALUE_NUMBER_FLOAT:
                return JsonType.NUMBER;
            case VALUE_TRUE:
            case VALUE_FALSE:
                return JsonType.BOOLEAN;
            case VALUE_NULL:
                return JsonType.NULL;
            default:
                throw expected("value", token);
        }
    }
}
