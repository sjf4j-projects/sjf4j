package org.sjf4j.backend.jsonp.binding;

import jakarta.json.Json;
import jakarta.json.stream.JsonGenerator;
import jakarta.json.stream.JsonParser;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.WireValue;
import org.sjf4j.util.Asserts;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;

/** A streaming generator backed directly by a JSON-P {@link JsonGenerator}. */
public final class JsonpGenerator extends StreamingGenerator {

    private final JsonGenerator generator;

    /**
     * Creates a writer around a JSON-P generator.
     * @param generator the JSON-P generator
     */
    public JsonpGenerator(JsonGenerator generator) {
        super(Backend.JSONP);
        this.generator = Asserts.notNull(generator, "generator");
    }

    /**
     * Native JSON-P writer for compiled binding hot paths.
     * @return the native generator
     */
    public JsonGenerator nativeGenerator() { return generator; }

    @Override
    public void beginObject() throws IOException {
        generator.writeStartObject();
    }

    @Override
    public void endObject() throws IOException {
        generator.writeEnd();
    }

    @Override
    public void beginArray() throws IOException {
        generator.writeStartArray();
    }

    @Override
    public void endArray() throws IOException {
        generator.writeEnd();
    }

    @Override
    public void writeName(String name) throws IOException {
        generator.writeKey(Asserts.notNull(name, "name"));
    }

    @Override
    public void writeWireValue(WireValue value) throws IOException {
        // JSON-P has no raw-value operation, so copy the parsed value through its generator.
        String json = Asserts.notNull(value, "value").toString();
        try (JsonParser parser = Json.createParser(new StringReader(json))) {
            while (parser.hasNext()) {
                switch (parser.next()) {
                    case START_OBJECT:
                        generator.writeStartObject();
                        break;
                    case END_OBJECT:
                    case END_ARRAY:
                        generator.writeEnd();
                        break;
                    case START_ARRAY:
                        generator.writeStartArray();
                        break;
                    case KEY_NAME:
                        generator.writeKey(parser.getString());
                        break;
                    case VALUE_STRING:
                        generator.write(parser.getString());
                        break;
                    case VALUE_NUMBER:
                        generator.write(parser.getBigDecimal());
                        break;
                    case VALUE_TRUE:
                        generator.write(true);
                        break;
                    case VALUE_FALSE:
                        generator.write(false);
                        break;
                    case VALUE_NULL:
                        generator.writeNull();
                        break;
                    default:
                        throw new IOException("unsupported JSON-P parser event");
                }
            }
        }
    }

    @Override
    public void writeNull() throws IOException {
        generator.writeNull();
    }

    @Override
    public void writeStringValue(String value) throws IOException {
        generator.write(Asserts.notNull(value, "value"));
    }

    @Override
    public void writeLongValue(long value) throws IOException {
        generator.write(value);
    }

    @Override
    public void writeIntValue(int value) throws IOException {
        generator.write(value);
    }

    @Override
    public void writeShortValue(short value) throws IOException {
        generator.write((int) value);
    }

    @Override
    public void writeByteValue(byte value) throws IOException {
        generator.write((int) value);
    }

    @Override
    public void writeDoubleValue(double value) throws IOException {
        generator.write(value);
    }

    @Override
    public void writeFloatValue(float value) throws IOException {
        generator.write((double) value);
    }

    @Override
    public void writeBooleanValue(boolean value) throws IOException {
        generator.write(value);
    }

    @Override
    public void writeCharValue(char value) throws IOException {
        generator.write(String.valueOf(value));
    }

    @Override
    public void writeNumberValue(Number value) throws IOException {
        writeNativeNumber(generator, Asserts.notNull(value, "value"));
    }

    /**
     * Shared Number dispatch on the native writer, including nullable compiled roots.
     * @param generator the native writer
     * @param value the number to write, or null
     * @throws IOException if writing fails
     */
    public static void writeNativeNumber(JsonGenerator generator, Number value) throws IOException {
        if (value == null) { generator.writeNull(); return; }
        if (value instanceof Integer) generator.write(value.intValue());
        else if (value instanceof Long) generator.write(value.longValue());
        else if (value instanceof Short || value instanceof Byte) generator.write(value.intValue());
        else if (value instanceof Float || value instanceof Double) generator.write(value.doubleValue());
        else if (value instanceof BigInteger) generator.write((BigInteger) value);
        else if (value instanceof BigDecimal) generator.write((BigDecimal) value);
        else generator.write(new BigDecimal(value.toString()));
    }

    @Override
    public void writeBigIntegerValue(BigInteger value) throws IOException {
        generator.write(Asserts.notNull(value, "value"));
    }

    @Override
    public void writeBigDecimalValue(BigDecimal value) throws IOException {
        generator.write(Asserts.notNull(value, "value"));
    }

    @Override
    public void flush() throws IOException {
        generator.flush();
    }

    @Override
    public void close() throws IOException {
        try {
            flush();
        } finally {
            generator.close();
        }
    }
}
