package org.sjf4j.backend.jackson3.binding;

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
import org.sjf4j.value.FastLocalDate;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.ReaderBasedJsonParser;
import tools.jackson.core.sym.PropertyNameMatcher;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Jackson 3 adapter for the consuming-value streaming protocol.
 *
 * <p>The normal object-binding path keeps Jackson's cursor on a property name
 * after {@link #nextNameMatch(NameMatcher)}. The following read operation
 * advances directly to its value, using Jackson's fused nextXxxValue methods
 * where available. No lookahead flag is needed on that hot path.</p>
 *
 * <p>{@code prefetched} is used only for a failed conditional probe,
 * {@link #peek()}, or a parser supplied with an existing current token.
 * Such a token has been fetched physically but remains unconsumed logically.</p>
 */
public final class Jackson3Parser extends StreamingParser {

    private final JsonParser parser;
    private final boolean readerBased;
    private boolean prefetched;

    /**
     * Creates a reader, preserving a parser already positioned on a token.
     * @param parser the Jackson 3 parser
     */
    public Jackson3Parser(JsonParser parser) {
        this(parser, false);
    }

    /**
     * Creates a parser with an explicit numeric precision policy.
     *
     * @param parser the Jackson 3 parser
     * @param exactNumbers whether numbers should preserve their exact representation
     */
    public Jackson3Parser(JsonParser parser, boolean exactNumbers) {
        super(Backend.JACKSON3, exactNumbers);
        this.parser = Asserts.notNull(parser, "parser");
        this.readerBased = parser instanceof ReaderBasedJsonParser;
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
        return new Jackson3NameMatcher(names, aliases);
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
            if (current != JsonToken.PROPERTY_NAME) {
                throw expected(JsonToken.PROPERTY_NAME.name(), current);
            }
            return parser.currentName();
        }

        String name = parser.nextName();
        if (name != null) {
            return name;
        }
        if (parser.currentToken() == JsonToken.END_OBJECT) {
            return null;
        }
        throw expected(JsonToken.PROPERTY_NAME.name(), parser.currentToken());
    }

    /**
     * Uses Jackson 3's native multi-name matcher. The matched property value
     * remains pending; the parser is still on PROPERTY_NAME on return.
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
        Jackson3NameMatcher jacksonMatcher = (Jackson3NameMatcher) matcher;
        int match;

        if (prefetched) {
            // A probe already advanced to the name/end; do not advance twice.
            prefetched = false;
            JsonToken current = parser.currentToken();
            if (current == JsonToken.END_OBJECT) {
                return NameMatcher.OBJECT_END;
            }
            if (current != JsonToken.PROPERTY_NAME) {
                throw expected(JsonToken.PROPERTY_NAME.name(), current);
            }
            match = parser.currentNameMatch(jacksonMatcher.matcher);
        } else if (readerBased && expectedIndex >= 0
                && expectedIndex < jacksonMatcher.serializedNames.length) {
            // ReaderBasedJsonParser inherits a String-based nextNameMatch().
            // A prepared expected name instead compares the input char buffer
            // directly; on mismatch the parser is already at the actual name.
            if (parser.nextName(jacksonMatcher.serializedNames[expectedIndex])) {
                return expectedIndex;
            }
            match = parser.currentNameMatch(jacksonMatcher.matcher);
        } else {
            // UTF8StreamJsonParser has its own byte-level matcher; keep it.
            match = parser.nextNameMatch(jacksonMatcher.matcher);
        }

        if (match >= 0) {
            return match;
        }
        if (match == PropertyNameMatcher.MATCH_END_OBJECT) {
            return NameMatcher.OBJECT_END;
        }
        if (match == PropertyNameMatcher.MATCH_UNKNOWN_NAME) {
            // Aliases, unrecognized members: resolve without consuming value.
            return matcher.fallback(parser.currentName());
        }
        // MATCH_ODD_TOKEN, or any other invalid matcher result.
        throw expected(JsonToken.PROPERTY_NAME.name(), parser.currentToken());
    }

    /* --------------------------------------------------------------
     * String / generic number
     * -------------------------------------------------------------- */

    @Override
    public LocalTime readLocalTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastLocalTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }
  
    @Override
    public LocalDateTime readLocalDateTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastLocalDateTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    @Override
    public Instant readInstant() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastInstant.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    @Override
    public OffsetDateTime readOffsetDateTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastOffsetDateTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    @Override
    public OffsetTime readOffsetTime() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) throw expected("string or null", token);
        return FastOffsetTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    @Override
    public LocalDate readLocalDate() throws IOException {
        JsonToken token = nextValue();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.VALUE_STRING) {
            throw expected("string or null", token);
        }
        return FastLocalDate.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    @Override
    public UUID readUuid() throws IOException {
        JsonToken token = prefetched ? parser.currentToken() : parser.nextToken();
        prefetched = false;
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token != JsonToken.VALUE_STRING) {
            throw expected("string or null", token);
        }
        return FastUuid.parseUUID(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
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
                return parser.getString();
            }
            throw expected("string or null", current);
        }

        String value = parser.nextStringValue();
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
        int length = parser.getStringLength();
        if (length != 1) {
            throw new BindingException("cannot read char: expected single-character string, but length was " + length);
        }
        return parser.getStringCharacters()[parser.getStringOffset()];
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

        tools.jackson.core.TokenStreamLocation startLocation = parser.currentTokenLocation();
        Object source = startLocation.contentReference().getRawContent();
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

        tools.jackson.core.TokenStreamLocation endLocation = parser.currentLocation();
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

    /**
     * Reads a value whose token has already been consumed from the native
     * parser. Raw object/array traversal calls this directly to avoid
     * round-tripping through the public consuming-value lookahead protocol.
     */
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
                return parser.getString();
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
        while ((name = parser.nextName()) != null) {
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
