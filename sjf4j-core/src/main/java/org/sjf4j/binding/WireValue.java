package org.sjf4j.binding;

import java.nio.charset.StandardCharsets;

import org.sjf4j.util.Asserts;

/**
 * An opaque value holding pre-serialized data for streaming output.
 *
 * <p>For example, it can hold a JSON value as text or UTF-8 encoded bytes,
 * allowing a generator to write that value without parsing it into an OBNT node.
 * This class does not parse or validate the contents.</p>
 *
 * <p>Byte arrays are retained and returned directly to avoid copying; callers
 * must not modify them while the value is in use.</p>
 */
public final class WireValue {

    private final String text;
    private final byte[] bytes;

    /** Creates a wire value from serialized text, such as JSON. */
    public WireValue(String text) {
        this.text = Asserts.notNull(text, "text");
        this.bytes = null;
    }

    /** Creates a wire value from UTF-8 encoded bytes, such as a JSON document. */
    public WireValue(byte[] bytes) {
        this.text = null;
        this.bytes = Asserts.notNull(bytes, "bytes");
    }

    /** Returns the text representation, decoding UTF-8 bytes when necessary. */
    @Override
    public String toString() {
        return text != null ? text : new String(bytes, StandardCharsets.UTF_8);
    }

    /** Returns the UTF-8 encoded representation, encoding text when necessary. */
    public byte[] toBytes() {
        return bytes != null ? bytes : text.getBytes(StandardCharsets.UTF_8);
    }
}
