package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonGenerator;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.CompiledName;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.WireValue;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Jackson 2 adapter for the SJF4J streaming writer protocol.
 *
 * <p>Jackson owns object/array separators. The separated name overloads therefore
 * have exactly the same behavior as their non-separated counterparts.</p>
 */
public final class Jackson2Generator extends StreamingGenerator {

    private final JsonGenerator generator;

    /**
     * Creates a writer around an existing Jackson generator.
     * @param generator the Jackson 2 generator
     */
    public Jackson2Generator(JsonGenerator generator) {
        super(Backend.JACKSON2);
        this.generator = Asserts.notNull(generator, "generator");
    }

    /**
     * Access to the native generator for complete native writes.
     * @return the native generator
     */
    public JsonGenerator nativeGenerator() {
        return generator;
    }

    /*
     * Structure
     */

    @Override
    public void beginObject() throws IOException {
        generator.writeStartObject();
    }

    @Override
    public void endObject() throws IOException {
        generator.writeEndObject();
    }

    @Override
    public void beginArray() throws IOException {
        generator.writeStartArray();
    }

    @Override
    public void endArray() throws IOException {
        generator.writeEndArray();
    }


    /*
     * Property Names
     */

    @Override
    public void writeName(String name) throws IOException {
        generator.writeFieldName(Asserts.notNull(name, "name"));
    }

    @Override
    public void writeName(String name, boolean separated) throws IOException {
        // Jackson's generator emits the necessary separator itself.
        writeName(name);
    }

    @Override
    public CompiledName createCompiledName(String name) {
        return new Jackson2CompiledName(name);
    }

    @Override
    public void writeName(CompiledName name) throws IOException {
        generator.writeFieldName(((Jackson2CompiledName) name).serializedName);
    }

    @Override
    public void writeName(CompiledName name, boolean separated) throws IOException {
        writeName(name);
    }


    /*
     * Wire value / Null / String
     */

    @Override
    public void writeWireValue(WireValue value) throws IOException {
        generator.writeRawValue(Asserts.notNull(value, "value").toString());
    }

    @Override
    public void writeNull() throws IOException {
        generator.writeNull();
    }

    @Override
    public void writeStringValue(String value) throws IOException {
        generator.writeString(Asserts.notNull(value, "value"));
    }


    /** Writes a nullable string through Jackson's native null-aware operation. */
    @Override
    public void writeString(String value) throws IOException {
        generator.writeString(value);
    }

    /**
     * Writes a prepared non-null string value.
     * @param value the prepared string
     * @throws IOException if writing fails
     */
    public void writeEncodedString(Jackson2CompiledString value) throws IOException {
        generator.writeString(value.serialized);
    }

    /** Writes a nullable character as a string or null. */
    @Override
    public void writeChar(Character value) throws IOException {
        generator.writeString(value == null ? null : value.toString());
    }


    /*
     * Primitive Values
     */

    @Override
    public void writeLongValue(long value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void writeIntValue(int value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void writeShortValue(short value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void writeByteValue(byte value) throws IOException {
        generator.writeNumber((short) value);
    }

    @Override
    public void writeDoubleValue(double value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void writeFloatValue(float value) throws IOException {
        generator.writeNumber(value);
    }

    @Override
    public void writeBooleanValue(boolean value) throws IOException {
        generator.writeBoolean(value);
    }

    @Override
    public void writeCharValue(char value) throws IOException {
        generator.writeString(Character.toString(value));
    }


    /*
     * Numbers
     */

    @Override
    public void writeNumberValue(Number value) throws IOException {
        Asserts.notNull(value, "value");
        if (value instanceof Integer) {
            generator.writeNumber(value.intValue());
        } else if (value instanceof Long) {
            generator.writeNumber(value.longValue());
        } else if (value instanceof Double) {
            generator.writeNumber(value.doubleValue());
        } else if (value instanceof Short || value instanceof Byte) {
            generator.writeNumber(value.shortValue());
        } else if (value instanceof Float) {
            generator.writeNumber(value.floatValue());
        } else if (value instanceof BigInteger) {
            generator.writeNumber((BigInteger) value);
        } else if (value instanceof BigDecimal) {
            generator.writeNumber((BigDecimal) value);
        } else {
            // Keep the existing support for custom Number subclasses.
            generator.writeNumber(value.toString());
        }
    }

    @Override
    public void writeBigIntegerValue(BigInteger value) throws IOException {
        generator.writeNumber(Asserts.notNull(value, "value"));
    }

    @Override
    public void writeBigDecimalValue(BigDecimal value) throws IOException {
        generator.writeNumber(Asserts.notNull(value, "value"));
    }


    /*
     * Lifecycle
     */

    @Override
    public void flush() throws IOException {
        generator.flush();
    }

    @Override
    public void close() throws IOException {
        generator.close();
    }
}
