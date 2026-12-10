package org.sjf4j.backend.jackson2.binding;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;

import java.io.IOException;

/**
 * Cold name resolution and scalar validation for native compiled Jackson 2 reads.
 *
 * <p>The scalar helper preserves the strict JSON string/null contract.
 * The name fallback preserves the cursor position of the native match loop.</p>
 */
public final class Jackson2NativeReadSupport {

    private Jackson2NativeReadSupport() {
    }

    /**
     * Resolves a field after the expected-name fast path misses.
     * A failed nextFieldName has already advanced; an exhausted expected
     * index has not. Leaves the cursor at the field name or object end.
     */
    public static int matchName(JsonParser parser, Jackson2NameMatcher matcher, int expectedIndex)
            throws IOException {
        if (expectedIndex >= matcher.size()) {
            parser.nextToken();
        }
        JsonToken token = parser.currentToken();
        if (token == JsonToken.END_OBJECT) return Jackson2NameMatcher.OBJECT_END;
        if (token != JsonToken.FIELD_NAME) {
            throw new IOException("Expected field name but was " + token);
        }
        return matcher.fallback(parser.currentName());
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
