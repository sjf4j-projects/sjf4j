package org.sjf4j.binding;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;

/**
 * An encoded JSON value intended for streaming read/write operations.
 *
 * <p>A wire value is not an OBNT node. It is opaque to structural node
 * operations and must be handled by a streaming backend.</p>
 *
 * <p>Exactly one representation is retained: either Java text, or encoded
 * bytes together with the charset used to interpret those bytes. Byte input
 * is defensively copied and defaults to UTF-8.</p>
 */
public final class WireValue {

    private final String text;
    private final byte[] bytes;
    private final Charset charset;

    /** Creates a wire value from JSON text. */
    public WireValue(String text) {
        this.text = Objects.requireNonNull(text, "text");
        this.bytes = null;
        this.charset = null;
    }

    /** Creates a wire value from UTF-8 encoded JSON bytes. */
    public WireValue(byte[] bytes) {
        this(bytes, StandardCharsets.UTF_8);
    }

    /** Creates a wire value from encoded JSON bytes and their charset. */
    public WireValue(byte[] bytes, Charset charset) {
        this.text = null;
        this.bytes = Objects.requireNonNull(bytes, "bytes").clone();
        this.charset = Objects.requireNonNull(charset, "charset");
    }

    /** Returns whether this value is backed by Java text. */
    public boolean isText() {
        return text != null;
    }

    /** Returns whether this value is backed by encoded bytes. */
    public boolean isBytes() {
        return bytes != null;
    }

    /**
     * Returns the JSON text.
     *
     * @throws IllegalStateException if this value is byte-backed
     */
    public String text() {
        if (text == null) throw new IllegalStateException("wire value is byte-backed");
        return text;
    }

    /**
     * Returns a defensive copy of the encoded JSON bytes.
     *
     * @throws IllegalStateException if this value is text-backed
     */
    public byte[] bytes() {
        if (bytes == null) throw new IllegalStateException("wire value is text-backed");
        return bytes.clone();
    }

    /**
     * Returns the charset associated with the encoded bytes.
     *
     * @throws IllegalStateException if this value is text-backed
     */
    public Charset charset() {
        if (charset == null) throw new IllegalStateException("wire value is text-backed");
        return charset;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof WireValue)) return false;
        WireValue that = (WireValue) other;
        return Objects.equals(text, that.text)
                && Arrays.equals(bytes, that.bytes)
                && Objects.equals(charset, that.charset);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(text, charset);
        return 31 * result + Arrays.hashCode(bytes);
    }
}
