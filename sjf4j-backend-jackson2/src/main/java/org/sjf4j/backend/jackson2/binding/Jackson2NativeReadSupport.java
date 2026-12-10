package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;

/**
 * Minimal scalar validation for native compiled Jackson 2 reads.
 *
 * <p>The cursor is already positioned at a value by native field matching or
 * array traversal, or on a matched FIELD_NAME for the fused scalar helpers.
 * All reads preserve the logical Jackson 2 scalar contract.</p>
 */
public final class Jackson2NativeReadSupport {

    private Jackson2NativeReadSupport() {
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
            return parser.getText();
        }
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        throw new IOException("expected string or null, but was " + token);
    }

    /** Reads a pending string using Jackson's fused field-value advance. */
    public static String nextString(JsonParser parser) throws IOException {
        String value = parser.nextTextValue();
        return value != null ? value : readString(parser);
    }

    /** Reads a pending primitive int, preserving floating-point conversion and errors. */
    public static int nextIntValue(JsonParser parser) throws IOException {
        int value = parser.nextIntValue(0);
        return value != 0 || parser.currentToken() == JsonToken.VALUE_NUMBER_INT
                ? value : parser.getIntValue();
    }

    /** Reads a pending nullable int. */
    public static Integer nextInt(JsonParser parser) throws IOException {
        int value = parser.nextIntValue(0);
        if (value != 0) return value;
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NUMBER_INT) return 0;
        if (token == JsonToken.VALUE_NULL) return null;
        return parser.getIntValue();
    }

    /** Reads a pending primitive long, preserving floating-point conversion and errors. */
    public static long nextLongValue(JsonParser parser) throws IOException {
        long value = parser.nextLongValue(0L);
        return value != 0L || parser.currentToken() == JsonToken.VALUE_NUMBER_INT
                ? value : parser.getLongValue();
    }

    /** Reads a pending nullable long. */
    public static Long nextLong(JsonParser parser) throws IOException {
        long value = parser.nextLongValue(0L);
        if (value != 0L) return value;
        JsonToken token = parser.currentToken();
        if (token == JsonToken.VALUE_NUMBER_INT) return 0L;
        if (token == JsonToken.VALUE_NULL) return null;
        return parser.getLongValue();
    }

    /** Reads a pending primitive boolean. */
    public static boolean nextBooleanValue(JsonParser parser) throws IOException {
        Boolean value = parser.nextBooleanValue();
        return value != null ? value : parser.getBooleanValue();
    }

    /** Reads a pending nullable boolean. */
    public static Boolean nextBoolean(JsonParser parser) throws IOException {
        Boolean value = parser.nextBooleanValue();
        if (value != null || parser.currentToken() == JsonToken.VALUE_NULL) return value;
        return parser.getBooleanValue();
    }
}
