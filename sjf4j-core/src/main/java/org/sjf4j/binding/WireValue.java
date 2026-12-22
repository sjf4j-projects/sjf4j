package org.sjf4j.binding;

import java.nio.charset.StandardCharsets;

import org.sjf4j.util.Asserts;

/**
 * An opaque representation of one JSON value for streaming read/write operations.
 * The contents must be one complete, valid JSON value; this class does not validate it.
 *
 * <p>The value is backed by either JSON text or UTF-8 encoded bytes. Byte arrays
 * are retained and returned directly to avoid copying; callers must not modify
 * them while the value is in use.</p>
 */
public final class WireValue {

    private final String text;
    private final byte[] bytes;

    /** Creates a wire value from JSON text. */
    public WireValue(String text) {
        this.text = Asserts.notNull(text, "text");
        this.bytes = null;
    }

    /** Creates a wire value from UTF-8 encoded JSON bytes. */
    public WireValue(byte[] bytes) {
        this.text = null;
        this.bytes = Asserts.notNull(bytes, "bytes");
    }

    /** Returns the JSON text, decoding UTF-8 bytes when necessary. */
    @Override
    public String toString() {
        return text != null ? text : new String(bytes, StandardCharsets.UTF_8);
    }

    /** Returns the UTF-8 encoded JSON, encoding text when necessary. */
    public byte[] toBytes() {
        return bytes != null ? bytes : text.getBytes(StandardCharsets.UTF_8);
    }
}
