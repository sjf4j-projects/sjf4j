package org.sjf4j.backend.fastjson2.binding;

import com.alibaba.fastjson2.JSONReader;
import org.sjf4j.JsonType;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.NameMatcher;
import org.sjf4j.binding.StreamingParser;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.UUID;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** StreamingParser backed directly by a Fastjson2 {@link JSONReader}. */
public final class Fastjson2Parser extends StreamingParser {

    private final JSONReader reader;
    private final Object source;
    private JsonType peeked;

    /**
     * Creates a reader around a Fastjson2 JSON cursor.
     * @param reader the Fastjson2 reader
     */
    public Fastjson2Parser(JSONReader reader) {
        this(reader, false);
    }

    /**
     * Creates a parser with an explicit numeric precision policy.
     *
     * @param reader the Fastjson2 reader
     * @param exactNumbers whether numbers should preserve their exact representation
     */
    public Fastjson2Parser(JSONReader reader, boolean exactNumbers) {
        this(reader, exactNumbers, null);
    }

    Fastjson2Parser(JSONReader reader, boolean exactNumbers, Object source) {
        super(Backend.FASTJSON2, exactNumbers);
        this.reader = Asserts.notNull(reader, "reader");
        this.source = source;
    }

    /**
     * Provides the native parser for compiled field-name and scalar-value
     * fast paths. Access invalidates the wrapper's cached token so generated
     * native reads cannot leave a stale peek.
     * @return the underlying Fastjson2 reader
     */
    public JSONReader nativeParser() {
        // Generated native paths bypass wrapper reads, so invalidate a cached peek.
        peeked = null;
        return reader;
    }

    @Override
    public NameMatcher createNameMatcher(String[] names, String[][] aliases) {
        return new Fastjson2NameMatcher(names, aliases);
    }

    /**
     * Reads the next value as the raw SJF4J object graph.
     *
     * <p>Objects are represented by insertion-ordered LinkedHashMap values
     * and arrays by ArrayList values. Nested containers are parsed by SJF4J.</p>
     */
    @Override
    public WireValue readWireValue() throws IOException {
        if (!(source instanceof String) && !(source instanceof byte[])) {
            throw new BindingException("WireValue reading requires an in-memory String or byte[] Fastjson2 source");
        }

        peek();
        int start = reader.getOffset() - 1;
        if (start < 0) {
            throw new IOException("Fastjson2 did not report a usable WireValue start offset");
        }

        try {
            reader.skipValue();
        } finally {
            peeked = null;
        }

        int length = source instanceof String ? ((String) source).length() : ((byte[]) source).length;
        boolean endOfInput = reader.isEnd();
        int cursor = endOfInput ? length : reader.getOffset() - 1;
        if (cursor < start || cursor > length) {
            throw new IOException("Fastjson2 did not report a usable WireValue end offset");
        }

        int end = cursor;
        while (end > start && isJsonWhitespace(sourceChar(end - 1))) end--;
        if (!endOfInput && end > start) {
            char last = sourceChar(end - 1);
            if (last == ',' || last == ']' || last == '}') end--;
        }
        while (end > start && isJsonWhitespace(sourceChar(end - 1))) end--;
        if (end <= start) {
            throw new IOException("Fastjson2 returned an empty WireValue slice");
        }

        if (source instanceof String) {
            return new WireValue(((String) source).substring(start, end));
        }
        return new WireValue(Arrays.copyOfRange((byte[]) source, start, end));
    }

    private char sourceChar(int index) {
        return source instanceof String
                ? ((String) source).charAt(index)
                : (char) (((byte[]) source)[index] & 0xFF);
    }

    private static boolean isJsonWhitespace(char ch) {
        return ch == ' ' || ch == '\\n' || ch == '\\r' || ch == '\\t';
    }

    @Override
    public Object readRaw() throws IOException {
        try {
            return Fastjson2NativeReadSupport.readRaw(reader);
        } finally {
            peeked = null;
        }
    }

    @Override
    public Map<String, Object> readRawObject() throws IOException {
        try {
            return Fastjson2NativeReadSupport.readRawObject(reader);
        } finally {
            peeked = null;
        }
    }

    @Override
    public List<Object> readRawArray() throws IOException {
        try {
            return Fastjson2NativeReadSupport.readRawArray(reader);
        } finally {
            peeked = null;
        }
    }

    @Override
    public JsonType peek() throws IOException {
        if (peeked == null) {
            if (reader.isEnd()) throw new IOException("expected value, but was EOF");
            peeked = valueType(reader.current());
        }
        return peeked;
    }

    @Override
    public void endDocument() throws IOException {
        if (!reader.isEnd()) {
            throw new IOException("expected end of document");
        }
    }

    @Override
    public String nextName() {
        if (nextIfObjectEnd()) {
            return null;
        }
        peeked = null;
        return reader.readFieldName();
    }

    @Override
    public String currentName() {
        return reader.getFieldName();
    }

    @Override
    public int nextNameMatch(NameMatcher matcher) {
        return nextNameMatch(matcher, -1);
    }

    @Override
    public int nextNameMatch(NameMatcher matcher, int expectedIndex) {
        if (nextIfObjectEnd()) {
            return NameMatcher.OBJECT_END;
        }

        Fastjson2NameMatcher fastMatcher = (Fastjson2NameMatcher) matcher;
        if (fastMatcher.matchesExpectedRaw(reader, expectedIndex)) {
            peeked = null;
            return expectedIndex;
        }
        return nextNameMatchFallback(fastMatcher, expectedIndex);
    }

    /**
     * Out-of-order and unknown-name handling stays outside the ordered hot
     * method, keeping its expected-name branch small enough for JIT inlining.
     */
    private int nextNameMatchFallback(Fastjson2NameMatcher fastMatcher,
                                      int expectedIndex) {
        if (expectedIndex >= 0) {
            int rawIndex = fastMatcher.matchOtherRaw(reader, expectedIndex);
            if (rawIndex >= 0) {
                peeked = null;
                return rawIndex;
            }
        }

        int index = fastMatcher.matchName(reader);
        peeked = null;
        return index;
    }

    @Override
    public String readString() {
        peeked = null;
        return reader.readString();
    }

    @Override
    public UUID readUuid() {
        peeked = null;
        return reader.readUUID();
    }

    @Override
    public LocalDate readLocalDate() {
        peeked = null;
        return reader.readLocalDate();
    }

    @Override
    public LocalTime readLocalTime() {
        peeked = null;
        return reader.readLocalTime();
    }

    @Override
    public LocalDateTime readLocalDateTime() {
        peeked = null;
        // Fastjson2 readLocalDateTime() does not consume JSON null itself.
        return reader.nextIfNull() ? null : reader.readLocalDateTime();
    }

    @Override
    public Instant readInstant() {
        peeked = null;
        return reader.readInstant();
    }

    @Override
    public OffsetDateTime readOffsetDateTime() {
        peeked = null;
        return reader.nextIfNull() ? null : reader.readOffsetDateTime();
    }

    @Override
    public ZonedDateTime readZonedDateTime() {
        peeked = null;
        return reader.readZonedDateTime();
    }

    @Override
    public Number readNumber() {
        peeked = null;
        return reader.readNumber();
    }

    /** Uses the native numeric policy fixed by Fastjson2Binder at reader creation. */
    @Override
    public Number readNumberExact() {
        return readNumber();
    }

    @Override
    public long readLongValue() {
        peeked = null;
        return reader.readInt64Value();
    }

    @Override
    public int readIntValue() {
        peeked = null;
        return reader.readInt32Value();
    }

    @Override
    public short readShortValue() {
        peeked = null;
        return reader.readInt16Value();
    }

    @Override
    public byte readByteValue() {
        peeked = null;
        return reader.readInt8Value();
    }

    @Override
    public double readDoubleValue() {
        peeked = null;
        return reader.readDoubleValue();
    }

    @Override
    public float readFloatValue() {
        peeked = null;
        return reader.readFloatValue();
    }

    @Override
    public boolean readBooleanValue() {
        peeked = null;
        return reader.readBoolValue();
    }

    @Override
    public BigInteger readBigInteger() {
        peeked = null;
        return reader.readBigInteger();
    }

    @Override
    public BigDecimal readBigDecimal() {
        peeked = null;
        return reader.readBigDecimal();
    }

    @Override
    public boolean readIfNull() {
        if (!Fastjson2NativeReadSupport.readIfNull(reader)) return false;
        peeked = null;
        return true;
    }

    @Override
    public boolean beginObject() {
        peeked = null;
        if (reader.nextIfObjectStart()) return true;
        if (reader.nextIfNull()) return false;
        throw _expected("OBJECT or null");
    }

    @Override
    public boolean beginArray() {
        peeked = null;
        if (reader.nextIfArrayStart()) return true;
        if (reader.nextIfNull()) return false;
        throw _expected("ARRAY or null");
    }

    private boolean nextIfObjectEnd() {
        if (!reader.nextIfObjectEnd()) return false;
        peeked = null;
        return true;
    }

    @Override
    public boolean nextElement() throws IOException {
        if (reader.nextIfArrayEnd()) {
            peeked = null;
            return false;
        }
        Fastjson2NativeReadSupport.requireArrayElement(reader);
        return true;
    }

    @Override
    public void skip() throws IOException {
        Fastjson2NativeReadSupport.skip(reader);
        peeked = null;
    }

    @Override
    public void close() {
        reader.close();
    }

    private static JsonType valueType(char ch) throws IOException {
        switch (ch) {
            case '{':
                return JsonType.OBJECT;
            case '[':
                return JsonType.ARRAY;
            case '"':
                return JsonType.STRING;
            case 't':
            case 'f':
                return JsonType.BOOLEAN;
            case 'n':
                return JsonType.NULL;
            case '-':
            case '0':
            case '1':
            case '2':
            case '3':
            case '4':
            case '5':
            case '6':
            case '7':
            case '8':
            case '9':
                return JsonType.NUMBER;
            default:
                throw new IOException("expected value, but was " + ch);
        }
    }

    private BindingException _expected(String token) {
        return new BindingException("expected token '" + token + "', but got " + reader.current());
    }
}
