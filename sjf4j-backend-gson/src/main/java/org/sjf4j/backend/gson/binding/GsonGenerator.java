package org.sjf4j.backend.gson.binding;

import com.google.gson.stream.JsonWriter;
import org.sjf4j.annotation.Backend;
import org.sjf4j.binding.StreamingGenerator;
import org.sjf4j.binding.WireValue;
import org.sjf4j.util.Asserts;

import java.io.IOException;

/** A streaming generator backed directly by a Gson {@link JsonWriter}. */
public final class GsonGenerator extends StreamingGenerator {

    private final JsonWriter writer;

    /**
     * Creates a writer around a Gson JSON output cursor.
     * @param writer the Gson writer
     */
    public GsonGenerator(JsonWriter writer) {
        super(Backend.GSON);
        this.writer = Asserts.notNull(writer, "writer");
    }

    @Override
    public void beginObject() throws IOException {
        writer.beginObject();
    }

    @Override
    public void endObject() throws IOException {
        writer.endObject();
    }

    @Override
    public void beginArray() throws IOException {
        writer.beginArray();
    }

    @Override
    public void endArray() throws IOException {
        writer.endArray();
    }

    @Override
    public void writeName(String name) throws IOException {
        writer.name(name);
    }

    @Override
    public void writeWireValue(WireValue value) throws IOException {
        writer.jsonValue(Asserts.notNull(value, "value").toString());
    }

    @Override
    public void writeNull() throws IOException {
        writer.nullValue();
    }

    @Override
    public void writeStringValue(String value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeLongValue(long value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeIntValue(int value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeShortValue(short value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeByteValue(byte value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeDoubleValue(double value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeFloatValue(float value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeBooleanValue(boolean value) throws IOException {
        writer.value(value);
    }

    @Override
    public void writeCharValue(char value) throws IOException {
        writer.value(Character.toString(value));
    }

    @Override
    public void writeNumberValue(Number value) throws IOException {
        writer.value(value);
    }

    @Override
    public void flush() throws IOException {
        writer.flush();
    }

    @Override
    public void close() throws IOException {
        flush();
    }
}
