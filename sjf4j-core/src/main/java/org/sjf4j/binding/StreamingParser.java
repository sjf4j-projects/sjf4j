package org.sjf4j.binding;
import org.sjf4j.JsonType;
import org.sjf4j.NodeConfig;
import org.sjf4j.annotation.binding.Backend;
import org.sjf4j.exception.BindingException;
import org.sjf4j.meta.PropertyInfo;
import org.sjf4j.value.FastUuid;
import org.sjf4j.value.FastOffsetDateTime;
import org.sjf4j.value.FastInstant;
import org.sjf4j.value.FastLocalDateTime;
import org.sjf4j.value.FastLocalTime;
import org.sjf4j.value.FastOffsetTime;
import org.sjf4j.value.FastLocalDate;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;

/**
 * Streaming parser for JSON-semantic structured data.
 *
 * <p>The parser operates on a logical stream of object, array, and value
 * tokens. Backend implementations may use different physical parser states
 * internally as long as they preserve the semantics defined by this
 * interface.</p>
 *
 * <p>Logical value cursor: the root, a selected object member, or an array
 * element is pending until a value-consuming operation completes. A scalar
 * read or skip consumes exactly one value; a successful container entry
 * consumes its start, and traversal consumes its end. Physical lookahead is
 * private to the backend. No caller may infer physical cursor position from
 * a logical operation.</p>
 *
 * <p>Member-name traversal and value consumption are deliberately
 * separated. For example:</p>
 *
 * <pre>{@code
 * if (!parser.beginObject()) return null;
 *
 * int index;
 * while ((index = parser.nextNameMatch(matcher)) != NameMatcher.OBJECT_END) {
 *
 *     switch (index) {
 *         case 0:
 *             bean.id = parser.readIntValue();
 *             break;
 *         case 1:
 *             bean.name = parser.readString();
 *             break;
 *         default:
 *             parser.skipNode();
 *     }
 * }
 * }</pre>
 *
 * <p>{@link #nextName()} and {@link #nextNameMatch(NameMatcher)} consume
 * a member name but do not consume its value. The corresponding value
 * remains pending until consumed by a {@code readXxx()} method,
 * {@link #skipNode()}, or another value-consuming operation.</p>
 */
public abstract class StreamingParser implements Closeable {

    final Backend backend;

    private String currentName;

    public StreamingParser(Backend backend) {
        this.backend = backend;
    }

    /**
     * Logical token types exposed by the streaming parser.
     *
     * <p>These tokens describe the SJF4J reader state rather than the
     * physical token state of a backend parser.</p>
     */
    public enum Token {
        EOF,
        UNKNOWN,

        OBJECT_START,
        OBJECT_END,
        NAME,

        ARRAY_START,
        ARRAY_END,

        STRING,
        NUMBER,
        BOOLEAN,
        NULL;

        /**
         * Returns the JSON-semantic type represented by this token.
         *
         * <p>Tokens that do not themselves represent a JSON value, such as
         * {@link #NAME}, {@link #OBJECT_END}, and {@link #ARRAY_END}, map to
         * {@link JsonType#UNKNOWN}.</p>
         */
        public JsonType jsonType() {
            switch (this) {
                case OBJECT_START:
                    return JsonType.OBJECT;
                case ARRAY_START:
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
                    return JsonType.UNKNOWN;
            }
        }
    }

    protected NameMatcher createNameMatcher(PropertyInfo[] settableProperties) {
        return new NameMatcher(settableProperties);
    }

    /** Prepares a matcher for creator parameters and declared properties. */
    protected NameMatcher createNameMatcher(String[] names) {
        return new NameMatcher(names);
    }

    /**
     * Prepares this reader to consume one document.
     *
     * <p>The root value is not consumed.</p>
     */
    public void start() throws IOException {
    }

    /**
     * Completes the current document after its root value has been consumed.
     *
     * <p>The default implementation verifies that the logical input has
     * reached the end of the document.</p>
     */
    public abstract void end() throws IOException;


    /**
     * Returns the next logical token without consuming it.
     *
     * <p>This method exposes the logical state of this reader, not
     * necessarily the current physical token of the underlying parser.</p>
     *
     * <p>It is primarily intended for dynamic or runtime dispatch.
     * Generated binding code should normally prefer specialized operations
     * such as {@link #readIntValue()}, {@link #readString()}, and
     * {@link #nextNameMatch(NameMatcher)} so that backend-specific fast
     * paths remain available.</p>
     */
    public abstract Token peekToken() throws IOException;


    /**
     * Consumes a {@code null} value when it is next.
     *
     * <p>If the next logical value is not {@code null}, this method returns
     * {@code false} without consuming input.</p>
     *
     * @return {@code true} if {@code null} was consumed
     */
    public abstract boolean nextIfNull() throws IOException;

    /**
     * Enters a pending object, or consumes a pending JSON null.
     *
     * @return true for an entered object, false for a consumed null
     * @throws BindingException if the pending value is neither object nor null
     */
    public boolean beginObject() throws IOException {
        if (nextIfObjectStart()) return true;
        if (nextIfNull()) return false;
        throw new BindingException("expected object or null, but was " + peekToken());
    }

    /**
     * Enters a pending array, or consumes a pending JSON null.
     *
     * @return true for an entered array, false for a consumed null
     * @throws BindingException if the pending value is neither array nor null
     */
    public boolean beginArray() throws IOException {
        if (nextIfArrayStart()) return true;
        if (nextIfNull()) return false;
        throw new BindingException("expected array or null, but was " + peekToken());
    }

    /**
     * Selects the next element of an entered array, leaving its value pending.
     * When the array ends, consumes its end and returns false. A selected
     * element, including null, must be consumed before selecting another.
     */
    public boolean nextElement() throws IOException {
        return !nextIfArrayEnd();
    }

    /**
     * Consumes an object start when it is next.
     *
     * <p>If the next logical token is not an object start, this method
     * returns {@code false} without consuming input.</p>
     *
     * @return {@code true} if an object start was consumed
     */
    public abstract boolean nextIfObjectStart() throws IOException;

    /**
     * Consumes the end of the current object when it is next.
     *
     * <p>If another member follows, this method returns {@code false}
     * without consuming the member name.</p>
     *
     * @return {@code true} if the object end was consumed
     */
    public abstract boolean nextIfObjectEnd() throws IOException;

    /**
     * Consumes an array start when it is next.
     *
     * <p>If the next logical token is not an array start, this method
     * returns {@code false} without consuming input.</p>
     *
     * @return {@code true} if an array start was consumed
     */
    public abstract boolean nextIfArrayStart() throws IOException;

    /**
     * Consumes the end of the current array when it is next.
     *
     * <p>If another array element follows, this method returns {@code false}
     * without consuming that element.</p>
     *
     * @return {@code true} if the array end was consumed
     */
    public abstract boolean nextIfArrayEnd() throws IOException;


    /**
     * Consumes the start of an object.
     *
     * @throws IOException if the next logical token is not an object start
     */
    public abstract void readObjectStart() throws IOException;

    /**
     * Consumes the end of the current object.
     *
     * @throws IOException if the next logical token is not an object end
     */
    public abstract void readObjectEnd() throws IOException;

    /**
     * Consumes the start of an array.
     *
     * @throws IOException if the next logical token is not an array start
     */
    public abstract void readArrayStart() throws IOException;

    /**
     * Consumes the end of the current array.
     *
     * @throws IOException if the next logical token is not an array end
     */
    public abstract void readArrayEnd() throws IOException;


    /**
     * Consumes and returns the next member name.
     *
     * <p>If the current object has ended, the object end is consumed and
     * {@code null} is returned.</p>
     *
     * <p>When a member name is returned, its corresponding value remains
     * pending and must subsequently be consumed.</p>
     *
     * @return the next member name, or {@code null} when the current object ends
     */
    public abstract String nextName() throws IOException;

    /**
     * Advances to the next member name and matches it against prepared
     * member metadata.
     *
     * <p>If another member is present, its name is consumed and its
     * corresponding value remains pending. The value must subsequently be
     * consumed by a {@code readXxx()} method, {@link #skipNode()}, or another
     * value-consuming operation.</p>
     *
     * <p>If the enclosing object ends instead, the object end is consumed and
     * {@link NameMatcher#OBJECT_END} is returned.</p>
     *
     * <p>This is the preferred object-traversal operation for generated binding
     * code. Backends with native member-name matching should override this
     * method and match directly against the underlying input without
     * materializing the member name as a {@link String} whenever possible.</p>
     *
     * @param matcher prepared member-name matcher
     * @return a non-negative member index,
     *         {@link NameMatcher#UNKNOWN}, or
     *         {@link NameMatcher#OBJECT_END}
     */
    public int nextNameMatch(NameMatcher matcher) throws IOException {
        String name = nextName();
        currentName = name;
        return name == null ? NameMatcher.OBJECT_END : matcher.fallback(name);
    }

    /**
     * Consumes and matches the next member name, with an expected member
     * index hint.
     *
     * <p>The hint allows implementations to optimize the common case where
     * members occur in a predictable order. It does not affect matching
     * semantics and callers must not depend on the hint being honored.</p>
     *
     * <p>The corresponding member value remains pending exactly as with
     * {@link #nextNameMatch(NameMatcher)}.</p>
     *
     * @param matcher prepared member-name matcher
     * @param expectedIndex expected member index
     * @return a non-negative member index, {@link NameMatcher#UNKNOWN}, or
     *         {@link NameMatcher#OBJECT_END} when the object ends
     */
    public int nextNameMatch(NameMatcher matcher, int expectedIndex) throws IOException {
        return nextNameMatch(matcher);
    }

    /**
     * Returns the current member name while its value is pending.
     *
     * <p>Native matchers may retrieve the name directly from their parser,
     * avoiding String materialization for matched properties.</p>
     */
    public String currentName() throws IOException {
        return currentName;
    }

    /**
     * Reads and consumes the current logical value as a {@link String}.
     *
     * <p>Returns {@code null} when the current logical value is JSON
     * {@code null}.</p>
     *
     * @return string value, or {@code null}
     */
    public abstract String readString() throws IOException;


    /**
     * Reads and consumes the current logical numeric value using the
     * backend's natural {@link Number} representation.
     *
     * <p>Returns {@code null} when the current logical value is JSON
     * {@code null}.</p>
     *
     * @return numeric value, or {@code null}
     */
    public abstract Number readNumber() throws IOException;

    /**
     * Reads a generic number without decimal rounding. Integral literals keep
     * integral representations and decimal/exponent literals use BigDecimal.
     * Backends with a native reader-wide numeric policy (Fastjson2) require
     * the reader to have been created with exactNumbers enabled.
     */
    public abstract Number readNumberExact() throws IOException;


    /**
     * Reads and consumes the current logical value as a primitive
     * {@code long}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract long readLongValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code int}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract int readIntValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code short}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract short readShortValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code byte}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract byte readByteValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code double}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract double readDoubleValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code float}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract float readFloatValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code boolean}.
     *
     * <p>JSON {@code null} is not accepted.</p>
     */
    public abstract boolean readBooleanValue() throws IOException;

    /**
     * Reads and consumes the current logical value as a primitive
     * {@code char}.
     *
     * <p>JSON {@code null} is not accepted. The accepted string
     * representation follows SJF4J binding semantics.</p>
     */
    public char readCharValue() throws IOException {
        String value = readString();
        if (value == null) {
            throw new BindingException("cannot read null as char");
        }
        if (value.length() != 1) {
            throw new BindingException("cannot read char: expected single-character string, but length was " + value.length());
        }
        return value.charAt(0);
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Long}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Long readLong() throws IOException {
        return nextIfNull() ? null : readLongValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Integer}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Integer readInt() throws IOException {
        return nextIfNull() ? null : readIntValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Short}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Short readShort() throws IOException {
        return nextIfNull() ? null : readShortValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Byte}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Byte readByte() throws IOException {
        return nextIfNull() ? null : readByteValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Double}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Double readDouble() throws IOException {
        return nextIfNull() ? null : readDoubleValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Float}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Float readFloat() throws IOException {
        return nextIfNull() ? null : readFloatValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Boolean}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Boolean readBoolean() throws IOException {
        return nextIfNull() ? null : readBooleanValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Character}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Character readChar() throws IOException {
        return nextIfNull() ? null : readCharValue();
    }


    /**
     * Reads and consumes the current logical numeric value as a
     * {@link BigInteger}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public abstract BigInteger readBigInteger() throws IOException;

    /**
     * Reads and consumes the current logical numeric value as a
     * {@link BigDecimal}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public abstract BigDecimal readBigDecimal() throws IOException;




    /** Reads a canonical UUID, with a backend override when direct decoding is available. */
    public UUID readUuid() throws IOException {
        String value = readString();
        return value == null ? null : FastUuid.parseUUID(value);
    }

    /** Reads an ISO date; backends may override with direct decoding. */
    public LocalDate readLocalDate() throws IOException {
        String value = readString();
        return value == null ? null : FastLocalDate.parse(value);
    }

    /** Reads an ISO time; backends may override with direct decoding. */
    public LocalTime readLocalTime() throws IOException {
        String value = readString();
        return value == null ? null : FastLocalTime.parse(value);
    }

    /** Reads an ISO date-time; backends may override with direct decoding. */
    public LocalDateTime readLocalDateTime() throws IOException {
        String value = readString();
        return value == null ? null : FastLocalDateTime.parse(value);
    }

    /** Reads an ISO-8601 instant; supported backends may decode directly. */
    public Instant readInstant() throws IOException {
        String value = readString();
        return value == null ? null : FastInstant.parse(value);
    }

    /** Reads an ISO offset date-time. */
    public OffsetDateTime readOffsetDateTime() throws IOException {
        String value = readString();
        return value == null ? null : FastOffsetDateTime.parse(value);
    }

    /** Reads an ISO zoned date-time. */
    public ZonedDateTime readZonedDateTime() throws IOException {
        String value = readString();
        return value == null ? null : ZonedDateTime.parse(value);
    }

    /** Reads an ISO offset time. */
    public OffsetTime readOffsetTime() throws IOException {
        String value = readString();
        return value == null ? null : FastOffsetTime.parse(value);
    }



    /**
     * Consumes exactly one complete logical value.
     *
     * <p>The value may be a scalar, object, or array. When called after
     * {@link #nextName()} or {@link #nextNameMatch(NameMatcher)}, this
     * method consumes the pending value of that member.</p>
     */
    public abstract void skipNode() throws IOException;


    /**
     * Reads and consumes one complete value as its natural raw OBNT node.
     *
     * <p>This is primarily a dynamic fallback operation. Statically known
     * binding code should prefer the specialized typed methods whenever
     * possible. Backend implementations must create independently owned
     * mutable containers for raw object and array values; the binding layer
     * may adopt those containers without copying.</p>
     *
     * <p>For a backend with a native reader-wide numeric policy, the config
     * must agree with the reader's configured policy.</p>
     */
    public abstract Object readRaw(NodeConfig config) throws IOException;

    /**
     * Reads one complete raw JSON object, returning an owned mutable
     * {@link java.util.LinkedHashMap}, or null for JSON null.
     * Implementations must preserve this backing type for zero-copy JsonObject adoption.
     * Backends may override this to avoid generic raw-value dispatch.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> readRawObject(NodeConfig config) throws IOException {
        Object value = readRaw(config);
        if (value == null || value instanceof Map) {
            return (Map<String, Object>) value;
        }
        throw new BindingException("expected raw object or null");
    }

    /**
     * Reads one complete raw JSON array, returning an owned mutable
     * {@link java.util.ArrayList}, or null for JSON null.
     * Implementations must preserve this backing type for zero-copy JsonArray adoption.
     */
    @SuppressWarnings("unchecked")
    public List<Object> readRawArray(NodeConfig config) throws IOException {
        Object value = readRaw(config);
        if (value == null || value instanceof List) {
            return (List<Object>) value;
        }
        throw new BindingException("expected raw array or null");
    }

    /** Closes the backend parser without closing caller-owned input. */
    @Override
    public void close() throws IOException {
    }
}
