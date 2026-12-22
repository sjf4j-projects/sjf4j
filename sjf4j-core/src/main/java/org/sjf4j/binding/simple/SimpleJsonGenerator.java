package org.sjf4j.binding.simple;

import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.Binder;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.WireValue;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.io.Writer;

/**
 * Minimal JSON writer for the built-in binder.
 */
public final class SimpleJsonGenerator extends StreamingGenerator {

    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final Writer writer;

    /**
     * Creates a writer for the supplied character output.
     * @param binder the associated binder
     * @param output the character output
     */
    public SimpleJsonGenerator(Binder<?, ?> binder, Writer output) {
        super(Backend.SIMPLE);
        this.writer = Asserts.notNull(output, "output");
    }

    /**
     * Begins an object value.
     */
    @Override
    public void beginObject() throws IOException {
        writer.write('{');
    }

    /**
     * Ends the current object.
     */
    @Override
    public void endObject() throws IOException {
        writer.write('}');
    }

    /**
     * Begins an array value.
     */
    @Override
    public void beginArray() throws IOException {
        writer.write('[');
    }

    /**
     * Ends the current array.
     */
    @Override
    public void endArray() throws IOException {
        writer.write(']');
    }

    /**
     * Writes an object member name.
     */
    @Override
    public void writeName(String name) throws IOException {
        if (name == null) throw new BindingException("name must not be null");
        _writeQuoted(name);
        writer.write(':');
    }

    @Override
    public void writeWireValue(WireValue value) throws IOException {
        writer.write(Asserts.notNull(value, "value").toString());
    }

    @Override
    public void writeStringValue(String value) throws IOException {
        _writeQuoted(value);
    }

    @Override
    public void writeLongValue(long value) throws IOException {
        writer.write(Long.toString(value));
    }

    @Override
    public void writeIntValue(int value) throws IOException {
        writer.write(Integer.toString(value));
    }

    @Override
    public void writeShortValue(short value) throws IOException {
        writer.write(Short.toString(value));
    }

    @Override
    public void writeByteValue(byte value) throws IOException {
        writer.write(Byte.toString(value));
    }

    @Override
    public void writeDoubleValue(double value) throws IOException {
        if (!Double.isFinite(value)) throw new BindingException("cannot write non-finite JSON number");
        writer.write(Double.toString(value));
    }

    @Override
    public void writeFloatValue(float value) throws IOException {
        if (!Float.isFinite(value)) throw new BindingException("cannot write non-finite JSON number");
        writer.write(Float.toString(value));
    }

    @Override
    public void writeBooleanValue(boolean value) throws IOException {
        writer.write(Boolean.toString(value));
    }

    @Override
    public void writeCharValue(char value) throws IOException {
        _writeQuoted(Character.toString(value));
    }

    @Override
    public void writeNumberValue(Number value) throws IOException {
        if (value == null) throw new BindingException("number value must not be null");
        if ((value instanceof Double && !Double.isFinite((Double) value))
                || (value instanceof Float && !Float.isFinite((Float) value))) {
            throw new BindingException("cannot write non-finite JSON number");
        }
        writer.write(value.toString());
    }

    /**
     * Writes a null value.
     */
    @Override
    public void writeNull() throws IOException {
        writer.write("null");
    }

    @Override
    public void writeObjectSeparator() throws IOException {
        writer.write(',');
    }

    @Override
    public void writeArraySeparator() throws IOException {
        writer.write(',');
    }

    /**
     * Flushes pending output.
     */
    @Override
    public void flush() throws IOException {
        writer.flush();
    }


    /*
     * --------------------------------------------------------------
     * Private Helpers
     * --------------------------------------------------------------
     */

    private void _writeQuoted(String s) throws IOException {
        _validateString(s);
        writer.write('"');
        final int len = s.length();
        int start = 0;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\\"");
                    start = i + 1;
                    break;
                case '\\':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\\\");
                    start = i + 1;
                    break;
                case '\b':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\b");
                    start = i + 1;
                    break;
                case '\f':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\f");
                    start = i + 1;
                    break;
                case '\n':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\n");
                    start = i + 1;
                    break;
                case '\r':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\r");
                    start = i + 1;
                    break;
                case '\t':
                    _writeQuotedSpan(s, start, i);
                    writer.write("\\t");
                    start = i + 1;
                    break;
                default:
                    if (c < 0x20) {
                        _writeQuotedSpan(s, start, i);
                        _writeControlCharacter(c);
                        start = i + 1;
                    }
            }
        }
        _writeQuotedSpan(s, start, len);
        writer.write('"');
    }

    private void _writeControlCharacter(char c) throws IOException {
        writer.write('\\');
        writer.write('u');
        writer.write(HEX[(c >>> 12) & 15]);
        writer.write(HEX[(c >>> 8) & 15]);
        writer.write(HEX[(c >>> 4) & 15]);
        writer.write(HEX[c & 15]);
    }

    private void _writeQuotedSpan(String s, int start, int end) throws IOException {
        if (start < end) writer.write(s, start, end - start);
    }

    private static void _validateString(String s) throws IOException {
        if (s == null) throw new BindingException("string value must not be null");
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 == len || !Character.isLowSurrogate(s.charAt(++i))) {
                    throw new BindingException("string contains an unpaired UTF-16 surrogate");
                }
            } else if (Character.isLowSurrogate(c)) {
                throw new BindingException("string contains an unpaired UTF-16 surrogate");
            }
        }
    }


    /**
     * Flushes pending JSON output without closing the caller-owned writer.
     */
    @Override
    public void close() throws IOException {
        flush();
    }
}
