package org.sjf4j.backend.jackson3.binding;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

import org.sjf4j.exception.BindingException;
import org.sjf4j.value.FastUuid;
import org.sjf4j.value.FastLocalDate;
import org.sjf4j.value.FastLocalTime;
import org.sjf4j.value.FastLocalDateTime;
import org.sjf4j.value.FastOffsetDateTime;
import org.sjf4j.value.FastOffsetTime;
import org.sjf4j.value.FastInstant;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Minimal scalar validation for native compiled Jackson 3 reads.
 *
 * <p>The cursor is already positioned at a value by native field matching or
 * array traversal. These helpers do not advance it and preserve the strict
 * JSON string/null contract of the general streaming reader.</p>
 */
public final class Jackson3NativeReadSupport {

    private Jackson3NativeReadSupport() {
    }

    /**
     * Reads an already-selected JSON string or null without advancing.
     * @param parser the parser positioned on the value
     * @return the string value, or null for JSON null
     * @throws IOException if the current token is not a string or null, or reading fails
     */
    public static String readString(JsonParser parser) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_STRING) {
            return parser.getString();
        }
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        throw new IOException("expected string or null, but was " + token);
    }

    private static boolean hasString(JsonParser parser) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_STRING) return true;
        if (token == JsonToken.VALUE_NULL) return false;
        throw new IOException("expected string or null, but was " + token);
    }

    /**
     * Reads an already-selected UUID string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the UUID, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static UUID readUuid(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastUuid.parseUUID(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected LocalDate string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the date, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static LocalDate readLocalDate(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastLocalDate.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected LocalTime string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the time, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static LocalTime readLocalTime(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastLocalTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected LocalDateTime string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the date-time, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static LocalDateTime readLocalDateTime(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastLocalDateTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected OffsetDateTime string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the offset date-time, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static OffsetDateTime readOffsetDateTime(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastOffsetDateTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected OffsetTime string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the offset time, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static OffsetTime readOffsetTime(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastOffsetTime.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads an already-selected Instant string without materializing an intermediate String.
     * @param parser the parser positioned on the value
     * @return the instant, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static Instant readInstant(JsonParser parser) throws IOException {
        if (!hasString(parser)) return null;
        return FastInstant.parse(parser.getStringCharacters(), parser.getStringOffset(), parser.getStringLength());
    }

    /**
     * Reads the ISO zoned date-time with the same format as the portable codec.
     * @param parser the parser positioned on the value
     * @return the zoned date-time, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static ZonedDateTime readZonedDateTime(JsonParser parser) throws IOException {
        String value = readString(parser);
        return value == null ? null : ZonedDateTime.parse(value);
    }

    /**
     * Reads a single UTF-16 code unit.
     * @param parser the parser positioned on the value
     * @return the character
     * @throws IOException if the token is invalid or reading fails
     */
    public static char readCharValue(JsonParser parser) throws IOException {
        if (!hasString(parser)) throw new BindingException("cannot read null as char");
        int length = parser.getStringLength();
        if (length != 1) {
            throw new BindingException("cannot read char: expected single-character string, but length was " + length);
        }
        return parser.getStringCharacters()[parser.getStringOffset()];
    }

    /**
     * Reads a nullable Character.
     * @param parser the parser positioned on the value
     * @return the character, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static Character readChar(JsonParser parser) throws IOException {
        return parser.currentToken() == JsonToken.VALUE_NULL ? null : readCharValue(parser);
    }

    /**
     * Enum names, numeric ordinals and null follow the common Binding semantics.
     * @param <E> the enum type
     * @param parser the parser positioned on the value
     * @param type the enum class
     * @return the enum constant, or null for JSON null
     * @throws IOException if reading fails
     */
    public static <E extends Enum<E>> E readEnum(JsonParser parser, Class<E> type) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token == JsonToken.VALUE_STRING) return Enum.valueOf(type, parser.getString());
        if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
            int ordinal = parser.getIntValue();
            E[] values = type.getEnumConstants();
            if (ordinal >= 0 && ordinal < values.length) return values[ordinal];
            throw new BindingException("enum ordinal '" + ordinal + "' out of range for type '" + type.getName() + "'");
        }
        throw new BindingException("cannot read enum '" + type.getName() + "' from token '" + token + "'");
    }

    /**
     * Reads raw OBNT from the current native token with the selected numeric precision.
     * @param parser the parser positioned on the value
     * @param exactNumbers whether to preserve exact numeric precision
     * @return the raw value
     * @throws IOException if the token is invalid or reading fails
     */
    public static Object readRaw(JsonParser parser, boolean exactNumbers) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == null) throw new IOException("expected raw node, but was EOF");
        switch (token) {
            case START_OBJECT: return readRawObject(parser, exactNumbers);
            case START_ARRAY: return readRawArray(parser, exactNumbers);
            case VALUE_STRING: return parser.getString();
            case VALUE_NUMBER_INT:
            case VALUE_NUMBER_FLOAT: return exactNumbers ? parser.getNumberValueExact() : parser.getNumberValue();
            case VALUE_TRUE: return Boolean.TRUE;
            case VALUE_FALSE: return Boolean.FALSE;
            case VALUE_NULL: return null;
            default: throw new IOException("expected raw node, but was " + token);
        }
    }

    /**
     * Reads a raw object, leaving the native cursor on its closing token.
     * @param parser the parser positioned on the value
     * @param exactNumbers whether to preserve exact numeric precision
     * @return the object, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static Map<String, Object> readRawObject(JsonParser parser, boolean exactNumbers) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.START_OBJECT) throw new IOException("expected object or null, but was " + token);
        Map<String, Object> value = new LinkedHashMap<>();
        String name;
        while ((name = parser.nextName()) != null) {
            parser.nextToken();
            value.put(name, readRaw(parser, exactNumbers));
        }
        if (parser.currentToken() != JsonToken.END_OBJECT) throw new IOException("expected end of object");
        return value;
    }

    /**
     * Reads a raw array, leaving the native cursor on its closing token.
     * @param parser the parser positioned on the value
     * @param exactNumbers whether to preserve exact numeric precision
     * @return the array, or null for JSON null
     * @throws IOException if the token is invalid or reading fails
     */
    public static List<Object> readRawArray(JsonParser parser, boolean exactNumbers) throws IOException {
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NULL) return null;
        if (token != JsonToken.START_ARRAY) throw new IOException("expected array or null, but was " + token);
        List<Object> value = new ArrayList<>();
        while (parser.nextToken() != JsonToken.END_ARRAY) {
            value.add(readRaw(parser, exactNumbers));
        }
        return value;
    }
}
