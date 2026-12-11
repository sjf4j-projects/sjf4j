package org.sjf4j.backend.fastjson2.binding;

import com.alibaba.fastjson2.JSONReader;
import org.sjf4j.exception.BindingException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Value-boundary checks shared by the streaming parser and generated native reads. */
public final class Fastjson2NativeReadSupport {
    private Fastjson2NativeReadSupport() {}

    /** Consumes JSON null or checks that a value is pending. */
    public static boolean readIfNull(JSONReader reader) {
        if (reader.nextIfNull()) return true;
        if (!isValueStart(reader.current())) {
            throw new BindingException("expected value, but was " + (reader.isEnd() ? "EOF" : reader.current()));
        }
        return false;
    }

    /** Rejects invalid array element boundaries, including premature EOF. */
    public static void requireArrayElement(JSONReader reader) throws IOException {
        if (!isValueStart(reader.current())) {
            throw new IOException("expected array element, but was " + (reader.isEnd() ? "EOF" : reader.current()));
        }
    }

    /** Skips a pending value, rejecting an invalid boundary. */
    public static void skip(JSONReader reader) throws IOException {
        if (!isValueStart(reader.current())) {
            throw new IOException("expected value, but was " + (reader.isEnd() ? "EOF" : reader.current()));
        }
        reader.skipValue();
    }

    /** Reads a non-null single-character string with the portable char semantics. */
    public static char readCharValue(JSONReader reader) {
        String value = reader.readString();
        if (value == null || value.length() != 1) {
            throw new BindingException("cannot read char: expected single-character string");
        }
        return value.charAt(0);
    }

    /** Reads a nullable Character. */
    public static Character readChar(JSONReader reader) {
        return readIfNull(reader) ? null : readCharValue(reader);
    }

    /** OffsetTime has no native Fastjson2 scalar reader; decode its ISO string. */
    public static java.time.OffsetTime readOffsetTime(JSONReader reader) {
        return readIfNull(reader) ? null : org.sjf4j.value.FastOffsetTime.parse(reader.readString());
    }

    /** Reads an owned raw object without constructing a streaming wrapper. */
    public static Map<String, Object> readRawObject(JSONReader reader) throws IOException {
        if (reader.current() == '{') return readRawObjectBody(reader);
        if (reader.nextIfNull()) return null;
        throw new BindingException("expected token '{', but was '" + reader.current() + "'");
    }

    /** Reads an owned raw array without constructing a streaming wrapper. */
    public static List<Object> readRawArray(JSONReader reader) throws IOException {
        if (reader.current() == '[') return readRawArrayBody(reader);
        if (reader.nextIfNull()) return null;
        throw new BindingException("expected token '[', but was '" + reader.current() + "'");
    }

    /** Reads a complete raw OBNT value with the reader's configured number policy. */
    public static Object readRaw(JSONReader reader) throws IOException {
        char current = reader.current();
        switch (current) {
            case '{':
                return readRawObjectBody(reader);
            case '[':
                return readRawArrayBody(reader);
            case '"':
                return reader.readString();
            case 't':
            case 'f':
                return reader.readBoolValue();
            case 'n':
                reader.readNull();
                return null;
            default:
                if (current == '-' || current >= '0' && current <= '9') {
                    return reader.readNumber();
                }
                throw new BindingException("unexpected token '" + (reader.isEnd() ? "EOF" : current) + "'");
        }
    }

    // The caller has already checked the opening delimiter. Consume it
    // directly to avoid repeating the token-type branch at every level.
    private static Map<String, Object> readRawObjectBody(JSONReader reader) throws IOException {
        reader.next();
        Map<String, Object> value = new LinkedHashMap<>();
        while (!reader.nextIfObjectEnd()) {
            value.put(reader.readFieldName(), readRaw(reader));
        }
        return value;
    }

    private static List<Object> readRawArrayBody(JSONReader reader) throws IOException {
        reader.next();
        List<Object> value = new ArrayList<>();
        while (!reader.nextIfArrayEnd()) {
            value.add(readRaw(reader));
        }
        return value;
    }

    private static boolean isValueStart(char ch) {
        return ch == '{' || ch == '[' || ch == '"' || ch == 't' || ch == 'f'
                || ch == 'n' || ch == '-' || (ch >= '0' && ch <= '9');
    }
}
