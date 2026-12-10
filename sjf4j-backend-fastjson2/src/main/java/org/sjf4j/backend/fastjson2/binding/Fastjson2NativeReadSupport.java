package org.sjf4j.backend.fastjson2.binding;

import com.alibaba.fastjson2.JSONReader;
import org.sjf4j.exception.BindingException;

import java.io.IOException;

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

    private static boolean isValueStart(char ch) {
        return ch == '{' || ch == '[' || ch == '"' || ch == 't' || ch == 'f'
                || ch == 'n' || ch == '-' || (ch >= '0' && ch <= '9');
    }
}
