package org.sjf4j.backend.gson.binding;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import org.sjf4j.exception.BindingException;
import org.sjf4j.util.Numbers;
import org.sjf4j.value.*;
import java.io.IOException;
import java.time.*;
import java.util.*;

/** Scalar and raw operations on an owned Gson cursor, shared with the portable adapter. */
public final class GsonNativeReadSupport {
    private GsonNativeReadSupport() {}

    public static boolean readIfNull(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return true;
        }
        requireValue(token);
        return false;
    }

    private static void requireValue(JsonToken token) throws IOException {
        if (token == JsonToken.END_DOCUMENT || token == JsonToken.END_OBJECT
                || token == JsonToken.END_ARRAY || token == JsonToken.NAME) {
            throw new IOException("expected value, but was " + token);
        }
    }

    public static String readString(JsonReader reader) throws IOException {
        // Native nextString validates all other token boundaries itself.
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        return reader.nextString();
    }

    public static char readCharValue(JsonReader reader) throws IOException {
        String value = readString(reader);
        if (value == null || value.length() != 1) {
            throw new BindingException("cannot read char: expected single-character string");
        }
        return value.charAt(0);
    }

    public static Character readChar(JsonReader reader) throws IOException {
        return readIfNull(reader) ? null : readCharValue(reader);
    }

    public static void skip(JsonReader reader) throws IOException {
        requireValue(reader.peek());
        reader.skipValue();
    }

    public static <E extends Enum<E>> E readEnum(JsonReader reader, Class<E> type) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) { reader.nextNull(); return null; }
        if (token == JsonToken.STRING) return Enum.valueOf(type, reader.nextString());
        if (token == JsonToken.NUMBER) {
            int ordinal = reader.nextInt();
            E[] values = type.getEnumConstants();
            if (ordinal >= 0 && ordinal < values.length) return values[ordinal];
        }
        throw new BindingException("cannot read enum '" + type.getName() + "' from token '" + token + "'");
    }

    public static UUID readUuid(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastUuid.parseUUID(value);
    }

    public static LocalDate readLocalDate(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastLocalDate.parse(value);
    }

    public static LocalTime readLocalTime(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastLocalTime.parse(value);
    }

    public static LocalDateTime readLocalDateTime(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastLocalDateTime.parse(value);
    }

    public static Instant readInstant(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastInstant.parse(value);
    }

    public static OffsetDateTime readOffsetDateTime(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastOffsetDateTime.parse(value);
    }

    public static OffsetTime readOffsetTime(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : FastOffsetTime.parse(value);
    }

    public static ZonedDateTime readZonedDateTime(JsonReader reader) throws IOException {
        String value = readString(reader);
        return value == null ? null : ZonedDateTime.parse(value);
    }

    public static Object readRaw(JsonReader reader, boolean exactNumbers) throws IOException {
        JsonToken token = reader.peek();
        switch (token) {
            case BEGIN_OBJECT:
                return _readRawObject(reader, exactNumbers);
            case BEGIN_ARRAY:
                return _readRawArray(reader, exactNumbers);
            case STRING:
                return reader.nextString();
            case NUMBER:
                return exactNumbers ? Numbers.parseNumberExact(reader.nextString())
                        : Numbers.parseNumber(reader.nextString());
            case BOOLEAN:
                return reader.nextBoolean();
            case NULL:
                reader.nextNull();
                return null;
            default:
                throw new BindingException("unexpected token '" + token + "'");
        }
    }

    public static Map<String, Object> readRawObject(JsonReader reader, boolean exactNumbers) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (token != JsonToken.BEGIN_OBJECT) {
            throw new BindingException("expected raw object or null, but was '" + token + "'");
        }
        return _readRawObject(reader, exactNumbers);
    }

    public static List<Object> readRawArray(JsonReader reader, boolean exactNumbers) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) {
            reader.nextNull();
            return null;
        }
        if (token != JsonToken.BEGIN_ARRAY) {
            throw new BindingException("expected raw array or null, but was '" + token + "'");
        }
        return _readRawArray(reader, exactNumbers);
    }


    private static Map<String, Object> _readRawObject(JsonReader reader, boolean exactNumbers) throws IOException {
        Map<String, Object> value = new LinkedHashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            value.put(reader.nextName(), readRaw(reader, exactNumbers));
        }
        reader.endObject();
        return value;
    }

    private static List<Object> _readRawArray(JsonReader reader, boolean exactNumbers) throws IOException {
        List<Object> value = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) {
            value.add(readRaw(reader, exactNumbers));
        }
        reader.endArray();
        return value;
    }

}
