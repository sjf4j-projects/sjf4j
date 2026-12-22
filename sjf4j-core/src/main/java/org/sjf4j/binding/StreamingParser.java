package org.sjf4j.binding;

import org.sjf4j.JsonType;
import org.sjf4j.annotation.Backend;
import org.sjf4j.exception.BindingException;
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
 * Logical value cursor for JSON-semantic structured data.
 *
 * <p>After {@link #beginDocument()}, the root value is pending. A successful
 * {@link #beginObject()} or {@link #beginArray()} enters its container;
 * {@link #nextName()}, {@link #nextNameMatch(NameMatcher)} and
 * {@link #nextElement()} select a child or finish the container.
 * A selected child must be fully consumed before selecting another.
 * Scalar reads, raw-node reads and {@link #skip()} consume one complete
 * pending value. Traversing a container to its end consumes that container.
 *
 * <p>Physical cursor position, lookahead and buffering are backend
 * implementation details. Inspecting a pending value must not consume it.
 * No physical cursor state is exposed by this contract.
 *
 * <p>For example:
 * <pre>{@code
 * if (!parser.beginObject()) return null;
 * int index;
 * while ((index = parser.nextNameMatch(matcher)) != NameMatcher.OBJECT_END) {
 *     switch (index) {
 *         case 0:
 *             bean.id = parser.readIntValue();
 *             break;
 *         case 1:
 *             bean.name = parser.readString();
 *             break;
 *         default:
 *             parser.skip();
 *     }
 * }
 * }</pre>
 *
 * <p>Calls must follow the logical traversal order. Malformed input must
 * not be reported as a valid value or a normal container end. Operations
 * that require a pending value fail if no value is available. Callers may
 * catch parsing failures, but cursor recovery is not guaranteed.
 */
public abstract class StreamingParser implements Closeable {

    protected final Backend backend;
    protected final boolean exactNumbers;

    private String currentName;

    public StreamingParser(Backend backend) {
        this(backend, false);
    }

    protected StreamingParser(Backend backend, boolean exactNumbers) {
        this.backend = backend;
        this.exactNumbers = exactNumbers;
    }

    /**
     * Prepares a reusable matcher for property names and aliases.
     * The matcher is independent of this parser's input and may be reused
     * with other parsers of the same backend. Create it outside the hot loop.
     *
     * @param names primary member names
     * @param aliases optional index-aligned aliases, or null
     * @return a matcher compatible with this parser
     */
    public NameMatcher createNameMatcher(String[] names, String[][] aliases) {
        return new NameMatcher(names, aliases);
    }

    /** Prepares one document (one complete serialized root value), leaving its root value pending. */
    public void beginDocument() throws IOException {
    }

    /**
     * Completes the document after consuming its root value. The default is a
     * no-op; backends must override it when document completion still needs
     * to be verified or trailing input needs to be checked.
     */
    public void endDocument() throws IOException {
    }


    /**
     * Returns the JSON type of the pending value without consuming it.
     *
     * <p>Only the six JSON value types are valid results. A structural end
     * or absent value is not JSON null or a value of unknown type.
     *
     * @throws IOException if the input is invalid or no value is available
     * @throws BindingException if the pending value cannot be read
     */
    public abstract JsonType peek() throws IOException;

    /**
     * Consumes the pending value if it is JSON null.
     *
     * @return true if null was consumed; false if the non-null value remains pending
     * @throws IOException if the input is invalid or no value is available
     * @throws BindingException if the pending value cannot be read
     */
    public abstract boolean readIfNull() throws IOException;


    /**
     * Enters the pending object or consumes JSON null.
     *
     * @return true if the object was entered; false if null was consumed
     * @throws BindingException if the pending value is neither object nor null
     */
    public abstract boolean beginObject() throws IOException;

    /**
     * Enters the pending array or consumes JSON null.
     *
     * @return true if the array was entered; false if null was consumed
     * @throws BindingException if the pending value is neither array nor null
     */
    public abstract boolean beginArray() throws IOException;


    /**
     * Selects the next array element, leaving its value pending.
     *
     * @return true if an element exists (including JSON null);
     *         false if the array end was consumed
     */
    public abstract boolean nextElement() throws IOException;

    /**
     * Selects the next object member, leaving its value pending.
     *
     * @return the member name, or null if the object end was consumed
     */
    public abstract String nextName() throws IOException;

    /**
     * Advances to the next member name and matches it against prepared
     * member metadata.
     *
     * <p>If another member is present, its name is consumed and its
     * corresponding value remains pending. The value must subsequently be
     * consumed by a {@code readXxx()} method, {@link #skip()}, or another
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
     * Returns the member name selected by the last successful name match
     * while its value is still pending.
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
        return readIfNull() ? null : readLongValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Integer}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Integer readInt() throws IOException {
        return readIfNull() ? null : readIntValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Short}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Short readShort() throws IOException {
        return readIfNull() ? null : readShortValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Byte}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Byte readByte() throws IOException {
        return readIfNull() ? null : readByteValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Double}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Double readDouble() throws IOException {
        return readIfNull() ? null : readDoubleValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Float}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Float readFloat() throws IOException {
        return readIfNull() ? null : readFloatValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Boolean}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Boolean readBoolean() throws IOException {
        return readIfNull() ? null : readBooleanValue();
    }

    /**
     * Reads and consumes the current logical value as a boxed
     * {@link Character}.
     *
     * @return the value, or {@code null} for JSON {@code null}
     */
    public Character readChar() throws IOException {
        return readIfNull() ? null : readCharValue();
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
     * Consumes the complete pending value, including all descendants
     * of an object or array.
     */
    public abstract void skip() throws IOException;


    /**
     * Reads the complete pending value as an opaque pre-serialized wire value.
     *
     * <p>This operation is supported only by backends that can obtain the
     * serialized value natively. It never falls back to OBNT materialization
     * or token-to-generator conversion. Unsupported backends throw without
     * consuming the pending value.</p>
     *
     * @return the serialized value
     * @throws IOException if the input is invalid
     * @throws BindingException if this backend does not support native wire-value reading
     */
    public WireValue readWireValue() throws IOException {
        throw new BindingException("WireValue reading is not supported by backend " + backend);
    }

    /**
     * Reads and consumes one complete value as its natural raw OBNT node.
     *
     * <p>This is primarily a dynamic fallback operation. Statically known
     * binding code should prefer the specialized typed methods whenever
     * possible. Backend implementations must create independently owned
     * mutable containers for raw object and array values; the binding layer
     * may adopt those containers without copying.</p>
     *
     * <p>Numeric representation is fixed when the parser is created. Backends
     * with a native reader-wide numeric policy require that reader to be created
     * with the same policy.</p>
     */
    public abstract Object readRaw() throws IOException;

    /**
     * Reads one complete raw JSON object, returning an owned mutable
     * {@link java.util.LinkedHashMap}, or null for JSON null.
     * Implementations must preserve this backing type for zero-copy JsonObject adoption.
     * Backends may override this to avoid generic raw-value dispatch.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> readRawObject() throws IOException {
        Object value = readRaw();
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
    public List<Object> readRawArray() throws IOException {
        Object value = readRaw();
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
