package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;

/**
 * Minimal scalar validation for native compiled Jackson 2 reads.
 *
 * <p>The cursor is already positioned at a value by native field matching or
 * array traversal. These helpers do not advance it and preserve the strict
 * JSON string/null contract of the general streaming reader.</p>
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
}
